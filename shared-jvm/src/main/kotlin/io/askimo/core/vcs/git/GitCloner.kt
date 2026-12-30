/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsCloneBlock
import io.askimo.core.vcs.VcsCloneResult
import io.askimo.core.vcs.VcsCloneUrl
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.core.vcs.VcsWriteResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Clones a remote repository into a new folder, with no prompts: `GIT_TERMINAL_PROMPT=0` and SSH in batch mode make a
 * repository that needs a password fail at once with git's message, and private repositories clone through the user's
 * SSH keys or Git credential helper. Only [ALLOWED_PROTOCOLS] are used, and the address is never read as an option.
 * [isValidUrl] and [protocols] are the address check and the transports git may use; tests widen them to clone from a
 * local repository.
 */
class GitCloner internal constructor(
    private val runner: GitCommandRunner,
    private val dispatcher: CoroutineDispatcher,
    private val environment: (String) -> String? = System::getenv,
    private val isValidUrl: (String) -> Boolean = VcsCloneUrl::isValid,
    private val protocols: String = ALLOWED_PROTOCOLS,
    private val extraEnvironment: Map<String, String> = emptyMap(),
) {
    constructor() : this(GitCommandRunner(CHECK_TIMEOUT_MILLIS), Dispatchers.IO)

    private val log = logger<GitCloner>()

    /**
     * `git clone --progress -- <url> <folderName>` in [parentDir], which is created when it is missing. [onOutput] gets
     * git's lines, progress included, as they arrive. Cancelling the coroutine stops git. Git does not run when
     * [folderName] exists already. A clone that fails or is stopped leaves no folder behind. Git is stopped when it
     * sends nothing for [CLONE_IDLE_TIMEOUT_MILLIS].
     */
    suspend fun clone(url: String, parentDir: Path, folderName: String, onOutput: (VcsOutputLine) -> Unit = {}): VcsCloneResult {
        val address = url.trim()
        return when {
            !isValidUrl(address) -> VcsCloneResult.Blocked(VcsCloneBlock.INVALID_URL)
            !VcsCloneUrl.isValidFolderName(folderName) -> VcsCloneResult.Blocked(VcsCloneBlock.INVALID_FOLDER_NAME)
            else -> runInterruptible(dispatcher) { cloneInto(address, parentDir.toAbsolutePath().normalize(), folderName, onOutput) }
        }
    }

    private fun cloneInto(url: String, parentDir: Path, folderName: String, onOutput: (VcsOutputLine) -> Unit): VcsCloneResult {
        val target = parentDir.resolve(folderName)
        return when {
            runner.gitExecutable == null -> VcsCloneResult.Blocked(VcsCloneBlock.UNAVAILABLE)

            Files.exists(target, LinkOption.NOFOLLOW_LINKS) -> VcsCloneResult.Blocked(VcsCloneBlock.FOLDER_EXISTS)

            else -> try {
                Files.createDirectories(parentDir)
                val env = GitRepoWriter.remoteEnvironment(runner, parentDir, environment) + mapOf("GIT_ALLOW_PROTOCOL" to protocols) + extraEnvironment
                log.debug("[git-write] clone {} into {}", url.redactCredentials(), target)
                val outcome = runner.write(
                    parentDir,
                    listOf("clone", "--progress", "--", url, folderName),
                    CLONE_IDLE_TIMEOUT_MILLIS,
                    idle = true,
                    env = env,
                    onOutput = onOutput,
                )
                val result = GitRepoWriter.resultOf(outcome, null, CLONE_IDLE_TIMEOUT_MILLIS, idle = true)
                if (result !is VcsWriteResult.Done) deleteQuietly(target)
                when (result) {
                    is VcsWriteResult.Done -> VcsCloneResult.Done(target)
                    is VcsWriteResult.Failed -> VcsCloneResult.Failed(withHint(result.message.redactCredentials()), result.stopReason)
                    is VcsWriteResult.Blocked -> VcsCloneResult.Blocked(VcsCloneBlock.UNAVAILABLE)
                }
            } catch (e: IOException) {
                log.warn("[git-write] clone into {} could not start", target, e)
                VcsCloneResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Deletes what a clone that did not finish left in [target], which did not exist before it. */
    private fun deleteQuietly(target: Path) {
        val _ = runCatching { target.toFile().deleteRecursively() }
            .onFailure { log.warn("[git-write] could not delete the unfinished clone {}", target, it) }
    }

    companion object {
        /** The transports a clone may use. */
        const val ALLOWED_PROTOCOLS = "https:http:ssh:git"

        /**
         * What to try when git can neither ask for a password nor for a host's approval, because nobody can type: the
         * words of git's message that say so (which of them depends on the credential helper), and the line that follows.
         */
        private val FAILURE_HINTS = listOf(
            listOf("Host key verification failed") to "Connect to the host once in a terminal to trust it, or clone over https.",
            listOf("Permission denied (publickey") to "Add your SSH key to the ssh-agent (ssh-add), or clone over https.",
            listOf("terminal prompts disabled", "unable to get password", "Authentication failed") to "Sign in with a Git credential helper, or clone over ssh.",
        )

        /** [message] with the hint for the failure it reports, when there is one. */
        private fun withHint(message: String): String = FAILURE_HINTS.firstOrNull { (markers, _) -> markers.any { it in message } }
            ?.let { (_, hint) -> "$message\n$hint" }
            ?: message

        /** Git sends progress lines all along, so this only stops a clone that hangs, such as on a hook. */
        private const val CLONE_IDLE_TIMEOUT_MILLIS = 300_000L
        private const val CHECK_TIMEOUT_MILLIS = 5_000L
    }
}
