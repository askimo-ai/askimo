/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsCloneBlock
import io.askimo.core.vcs.VcsCloneResult
import io.askimo.core.vcs.VcsOutputLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.nio.file.Path

/** Why a clone did not give a repository. */
internal sealed interface GitCloneFailure {
    /** Git failed, or was stopped, with [message]: its error output, then why it was stopped. */
    data class Git(val message: String) : GitCloneFailure

    /** Git did not run, for [reason]. */
    data class Blocked(val reason: VcsCloneBlock) : GitCloneFailure
}

/** What a clone needs: the repository's [url], the [parentDir] that holds its folder, and that folder's name. */
internal typealias GitCloneRun = suspend (url: String, parentDir: Path, folderName: String, onOutput: (VcsOutputLine) -> Unit) -> VcsCloneResult

/**
 * Runs one clone at a time through [clone], which is `GitCloner::clone`, and keeps what the Clone dialog shows: whether
 * it [isRunning], git's [output] so far and, when it did not give a repository, its [failure]. [onCloned] gets the new
 * folder. A clone stops with [cancel], and when [scope] is cancelled, as it is when the dialog leaves the screen;
 * `GitCloner` then removes the unfinished folder. Plain class with Compose state, like `GitWriteCoordinator`.
 */
@Stable
internal class GitCloneCoordinator(
    private val clone: GitCloneRun,
    private val scope: CoroutineScope,
    private val onCloned: (Path) -> Unit,
) {
    private val log = logger<GitCloneCoordinator>()

    var isRunning by mutableStateOf(false)
        private set

    /** Why the last clone gave no repository; cleared when the next one starts. */
    var failure by mutableStateOf<GitCloneFailure?>(null)
        private set

    /** What the running clone printed so far, as [GitWriteOutput] keeps it; it is set on git's threads. */
    var output by mutableStateOf<List<String>>(emptyList())
        private set

    private var cloning: Job? = null

    /** Starts cloning [url] into [folderName] in [parentDir], unless a clone is running; then it returns null. */
    fun start(url: String, parentDir: Path, folderName: String): Job? {
        if (isRunning) return null
        isRunning = true
        failure = null
        output = emptyList()
        val collector = GitWriteOutput(LOG_LABEL) { output = it }
        return scope.launch {
            try {
                when (val result = clone(url, parentDir, folderName, collector::accept)) {
                    is VcsCloneResult.Done -> {
                        log.debug("[git-write] clone done: {}", result.directory)
                        onCloned(result.directory)
                    }

                    is VcsCloneResult.Failed -> {
                        log.error("[git-write] clone failed: {}", result.message)
                        failure = GitCloneFailure.Git(result.message)
                    }

                    is VcsCloneResult.Blocked -> {
                        log.error("[git-write] clone blocked: {}", result.reason)
                        failure = GitCloneFailure.Blocked(result.reason)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("[git-write] clone failed with an exception", e)
                failure = GitCloneFailure.Git(e.message ?: e.javaClass.simpleName)
            } finally {
                collector.close()
                cloning = null
                isRunning = false
            }
        }.also { cloning = it }
    }

    /** Stops the running clone; a no-op when none runs. */
    fun cancel() {
        cloning?.cancel()
    }

    private companion object {
        const val LOG_LABEL = "CLONE"
    }
}
