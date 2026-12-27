/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.core.vcs.git.GitFileHistory.Companion.isObjectId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * The write actions of [GitWorkspaceRepository] (R13). They run one at a time on the provider's write thread
 * ([dispatcher]) with no prompts, and a failure carries git's message and the command to run again in a terminal.
 * [environment] reads the app's environment variables, which git inherits.
 */
internal class GitRepoWriter(
    private val runner: GitCommandRunner,
    private val dispatcher: CoroutineDispatcher,
    private val isClosed: () -> Boolean,
    private val environment: (String) -> String? = System::getenv,
) {
    private val log = logger<GitRepoWriter>()

    /** Whether git has `switch`, once `git version` could be read. */
    @Volatile
    private var canSwitch: Boolean? = null

    suspend fun fetch(repoRoot: Path): VcsWriteResult = onWriteThread("fetch", repoRoot) { root ->
        val outcome = runner.write(root, FETCH_ARGS, FETCH_IDLE_TIMEOUT_MILLIS, idle = true, env = fetchEnvironment(root))
        resultOf(outcome, FETCH_TERMINAL_COMMAND, FETCH_IDLE_TIMEOUT_MILLIS, idle = true)
    }

    /**
     * `git switch` to [target] once git accepts its branch names. `--progress` keeps git printing while it updates many
     * files, so only [SWITCH_IDLE_TIMEOUT_MILLIS] of silence stops it: a checkout stopped halfway is worse than a wait.
     */
    suspend fun switchBranch(repoRoot: Path, target: VcsSwitchTarget): VcsWriteResult = onWriteThread("switch", repoRoot) { root ->
        val args = switchArgs(target)
        when {
            args == null -> UNAVAILABLE

            !supportsSwitch(root) -> VcsWriteResult.Blocked(VcsWriteBlock.GIT_TOO_OLD)

            !hasValidNames(root, target) -> VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)

            else -> {
                val outcome = runner.write(root, listOf("switch", "--progress") + args, SWITCH_IDLE_TIMEOUT_MILLIS, idle = true)
                resultOf(outcome, terminalCommand(listOf("git", "switch") + args), SWITCH_IDLE_TIMEOUT_MILLIS, idle = true)
            }
        }
    }

    /**
     * Runs a stash [command]. When there is nothing to stash, git exits 0 and says so only in the user's language, so
     * the newest stash is compared before and after instead. Apply, pop and drop first check that `stash@{n}` is still
     * the listed stash.
     */
    suspend fun stash(repoRoot: Path, command: VcsStashCommand): VcsWriteResult = onWriteThread("stash", repoRoot) { root ->
        when (command) {
            is VcsStashCommand.Push -> pushStash(root, command)
            is VcsStashCommand.Apply -> useStash(root, "apply", command.stash)
            is VcsStashCommand.Pop -> useStash(root, "pop", command.stash)
            is VcsStashCommand.Drop -> useStash(root, "drop", command.stash)
        }
    }

    private fun pushStash(root: Path, push: VcsStashCommand.Push): VcsWriteResult {
        val args = listOfNotNull("push", "--include-untracked".takeIf { push.shouldIncludeUntracked }) + push.message?.let { listOf("-m", it) }.orEmpty()
        val before = newestStash(root)
        val outcome = runner.write(root, listOf("stash") + args, STASH_TIMEOUT_MILLIS, idle = false)
        val result = resultOf(outcome, terminalCommand(listOf("git", "stash") + args), STASH_TIMEOUT_MILLIS, idle = false)
        val isNothingSaved = result is VcsWriteResult.Done && before != null && newestStash(root) == before
        return if (isNothingSaved) VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH) else result
    }

    /**
     * `git stash <subcommand> stash@{n}` for [stash], once `stash@{n}` still names its commit: a stash saved or dropped
     * since the list was read moves the others. Apply and pop report a conflict on stdout, after `git status`, whose
     * hints are turned off.
     */
    private fun useStash(root: Path, subcommand: String, stash: VcsStash): VcsWriteResult {
        val name = "stash@{${stash.index}}"
        return when {
            stash.index < 0 || !stash.oid.isObjectId() -> {
                log.warn("[git-write] stash {}: {} has no valid object id", subcommand, name)
                UNAVAILABLE
            }

            check(root, listOf("rev-parse", "-q", "--verify", name))?.trim() != stash.oid -> VcsWriteResult.Blocked(VcsWriteBlock.STASH_MOVED)

            else -> {
                val args = listOf(subcommand, name)
                val outcome = runner.write(root, NO_STATUS_HINTS + "stash" + args, STASH_TIMEOUT_MILLIS, idle = false)
                resultOf(outcome, terminalCommand(listOf("git", "stash") + args), STASH_TIMEOUT_MILLIS, idle = false)
            }
        }
    }

    /**
     * `git commit --only` for [paths], after `git add` for [addFirst]. The message goes on stdin, so git opens no
     * editor and keeps it as written; the hooks run, which is why the limit is [COMMIT_TIMEOUT_MILLIS] in total. When
     * the paths do not fit one command line, git reads them from a file instead (`--pathspec-from-file`, git 2.25),
     * and there is no command to run again in a terminal.
     */
    suspend fun commit(repoRoot: Path, message: String, paths: List<String>, addFirst: List<String>): VcsWriteResult = onWriteThread("commit", repoRoot) { root ->
        if (paths.isEmpty()) {
            log.warn("[git-write] commit: no paths to commit")
            UNAVAILABLE
        } else {
            addPaths(root, addFirst) ?: commitPaths(root, message, paths)
        }
    }

    /** `git add` for [paths], a command line at a time: the first failure, or null when every path was added. */
    private fun addPaths(root: Path, paths: List<String>): VcsWriteResult? {
        for (chunk in runner.chunk(paths).filter(List<String>::isNotEmpty)) {
            val outcome = runner.write(root, LITERAL_PATHSPECS + "add" + "--" + chunk, COMMIT_TIMEOUT_MILLIS, idle = false)
            if (outcome is GitWriteOutcome.Failed) {
                return resultOf(outcome, terminalCommand(listOf("git") + LITERAL_PATHSPECS + "add" + "--" + paths), COMMIT_TIMEOUT_MILLIS, idle = false)
            }
        }
        return null
    }

    private fun commitPaths(root: Path, message: String, paths: List<String>): VcsWriteResult {
        val stdin = message.toByteArray(Charsets.UTF_8)
        if (runner.chunk(paths).size == 1) {
            val outcome = runner.write(root, COMMIT_ARGS + "--" + paths, COMMIT_TIMEOUT_MILLIS, idle = false, stdin = stdin)
            return resultOf(outcome, commitCommand(message, paths), COMMIT_TIMEOUT_MILLIS, idle = false)
        }
        val pathFile = try {
            Files.createTempFile("askimo-commit-", ".paths").also { Files.write(it, paths.joinToString("\u0000").toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            log.warn("[git-write] commit: could not write the list of {} paths", paths.size, e)
            return VcsWriteResult.Failed("Could not write the list of files to commit: ${e.message ?: e.javaClass.simpleName}", null)
        }
        return try {
            val outcome = runner.write(root, COMMIT_ARGS + "--pathspec-from-file=$pathFile" + "--pathspec-file-nul", COMMIT_TIMEOUT_MILLIS, idle = false, stdin = stdin)
            resultOf(outcome, null, COMMIT_TIMEOUT_MILLIS, idle = false)
        } finally {
            runCatching { Files.deleteIfExists(pathFile) }
        }
    }

    /** The newest stash's id, "" when there is no stash, or null when git could not tell. */
    private fun newestStash(root: Path): String? = when (val outcome = runner.output(root, NEWEST_STASH_ARGS, CHECK_TIMEOUT_MILLIS, failureExpected = true)) {
        is GitOutcome.Success -> outcome.output.trim()
        is GitOutcome.Failure -> if (outcome.failure.isExit(1)) "" else null
    }

    /** The arguments after `git switch`; null, with a warning, when a new branch's start is not an object id. */
    private fun switchArgs(target: VcsSwitchTarget): List<String>? = when (target) {
        is VcsSwitchTarget.Local -> listOf("--no-guess", target.name)

        is VcsSwitchTarget.Remote -> listOf("--track", target.fullName)

        is VcsSwitchTarget.New -> if (target.startOid.isObjectId()) {
            listOf("-c", target.name, target.startOid)
        } else {
            log.warn("[git-write] switch: start point {} is not an object id", target.startOid)
            null
        }
    }

    private fun hasValidNames(root: Path, target: VcsSwitchTarget): Boolean = when (target) {
        is VcsSwitchTarget.Local -> isBranchName(root, target.name)
        is VcsSwitchTarget.New -> isBranchName(root, target.name)
        is VcsSwitchTarget.Remote -> target.fullName.startsWith(REMOTES_PREFIX) && check(root, listOf("check-ref-format", target.fullName)) != null
    }

    /**
     * Whether `git check-ref-format --branch` accepts [name] and gives it back unchanged: it also accepts `@{-1}`, which
     * names the previous branch instead of being a name.
     */
    private fun isBranchName(root: Path, name: String): Boolean = check(root, listOf("check-ref-format", "--branch", name))?.trimEnd('\r', '\n') == name

    /** Whether git is 2.23 or newer. `git version` is read once; when it cannot be read, git is let try. */
    private fun supportsSwitch(root: Path): Boolean {
        val isSupported = canSwitch ?: check(root, VERSION_ARGS)?.let(::hasSwitch)
        canSwitch = isSupported
        return isSupported != false
    }

    /** The output of a quick read-only git command, or null when it failed. */
    private fun check(root: Path, args: List<String>): String? = (runner.output(root, args, CHECK_TIMEOUT_MILLIS, failureExpected = true) as? GitOutcome.Success)?.output

    /**
     * `GIT_SSH_COMMAND=ssh -o BatchMode=yes`, so SSH fails at once instead of waiting for a passphrase nobody can type.
     * Empty when the user chose their own SSH command: `GIT_SSH_COMMAND` or `GIT_SSH` in the environment (the first
     * would override the second), or `core.sshCommand` in git's config.
     */
    fun fetchEnvironment(repoRoot: Path): Map<String, String> {
        if (SSH_VARIABLES.any { environment(it) != null }) return emptyMap()
        val configured = runner.output(repoRoot, SSH_COMMAND_CONFIG, CHECK_TIMEOUT_MILLIS, failureExpected = true)
        return if (configured is GitOutcome.Success && configured.output.isNotBlank()) emptyMap() else BATCH_SSH
    }

    /** Runs [block] on the write thread, or returns [UNAVAILABLE] when the provider closed or git is missing. */
    private suspend fun onWriteThread(action: String, repoRoot: Path, block: (Path) -> VcsWriteResult): VcsWriteResult {
        if (isClosed()) return UNAVAILABLE
        val root = repoRoot.toAbsolutePath().normalize()
        val result = try {
            runInterruptible(dispatcher) {
                if (isClosed() || runner.gitExecutable == null) UNAVAILABLE else block(root)
            }
        } catch (e: RejectedExecutionException) {
            log.debug("[git-write] {} rejected; provider closed", action, e)
            UNAVAILABLE
        }
        log.debug("[git-write] {} in {}: {}", action, root, result.javaClass.simpleName)
        return result
    }

    companion object {
        private val UNAVAILABLE = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

        /** `--progress`: without a terminal git prints nothing while it downloads, and the idle timeout would stop it. */
        private val FETCH_ARGS = listOf("fetch", "--progress", "--prune", "--no-recurse-submodules")
        private const val FETCH_TERMINAL_COMMAND = "git fetch --prune --no-recurse-submodules"
        private const val FETCH_IDLE_TIMEOUT_MILLIS = 120_000L

        private const val SWITCH_IDLE_TIMEOUT_MILLIS = 300_000L
        private const val STASH_TIMEOUT_MILLIS = 300_000L

        /** The hooks run inside the commit, and some run a whole test suite. */
        private const val COMMIT_TIMEOUT_MILLIS = 600_000L
        private val LITERAL_PATHSPECS = listOf("--literal-pathspecs")
        private const val REMOTES_PREFIX = "refs/remotes/"
        private val NEWEST_STASH_ARGS = listOf("rev-parse", "-q", "--verify", "refs/stash")
        private val NO_STATUS_HINTS = listOf("-c", "advice.statusHints=false")

        /** With nothing to commit, git prints the status on stdout, without its hints. */
        private val COMMIT_ARGS = LITERAL_PATHSPECS + NO_STATUS_HINTS + listOf("commit", "--only", "-F", "-")
        private val VERSION_ARGS = listOf("version")
        private val GIT_VERSION = Regex("""(\d+)\.(\d+)""")
        private const val SWITCH_MAJOR = 2
        private const val SWITCH_MINOR = 23

        private val SSH_VARIABLES = listOf("GIT_SSH_COMMAND", "GIT_SSH")
        private val SSH_COMMAND_CONFIG = listOf("config", "--get", "core.sshCommand")
        private val BATCH_SSH = mapOf("GIT_SSH_COMMAND" to "ssh -o BatchMode=yes")

        /** For the quick read-only commands around a write: config, name checks, version, stash ids. */
        private const val CHECK_TIMEOUT_MILLIS = 10_000L

        /** Words that every shell the terminal may run reads back unchanged. */
        private val PLAIN_WORD = Regex("""[\p{L}-][\p{L}\p{M}\p{N}._/-]*""")

        /**
         * Characters that no quoting makes safe in every one of those shells: quotes (PowerShell also ends a quote at
         * `‘ ’ ‚ ‛`, and Windows PowerShell passes `"` on unescaped), `\` (fish), `& | < > ^ %` (`cmd.exe` has no
         * single quotes), `!` (csh expands it inside quotes), and control characters, which could end the line.
         */
        private val UNSAFE_CHARACTER = Regex("""['"\u2018-\u201B\\&|<>^%!\p{C}\p{Zl}\p{Zp}]""")

        private val UNAVAILABLE_KINDS = setOf(GitFailure.Kind.CANCELLED, GitFailure.Kind.GIT_NOT_FOUND)

        private const val MAX_MESSAGE_LINES = 20
        private const val MAX_MESSAGE_CHARS = 4_000

        /**
         * Lines git prints while it works: `Receiving objects:  45% (9/20), 1.2 MiB | 1.1 MiB/s`, `remote: Enumerating
         * objects: 5, done.` and `remote: Total 3 (delta 0), reused 0 (delta 0), pack-reused 0`.
         */
        private val PROGRESS_LINES = listOf(
            Regex("""^(remote: )?[A-Z][^:]*: +\d+% \(\d+/\d+\)"""),
            Regex("""^(remote: )?[A-Z][^:]*: \d+(, done\.)?$"""),
            Regex("""^remote: Total \d+ \(delta \d+\)"""),
        )

        /** [timeoutMillis] is how long git may stay silent when [idle], else how long it may run. */
        private fun resultOf(outcome: GitWriteOutcome, terminalCommand: String?, timeoutMillis: Long, idle: Boolean): VcsWriteResult = when (outcome) {
            is GitWriteOutcome.Done -> VcsWriteResult.Done(cleanOutput(outcome.stderr).ifEmpty { null })

            is GitWriteOutcome.Failed -> if (outcome.failure.kind in UNAVAILABLE_KINDS) {
                UNAVAILABLE
            } else {
                VcsWriteResult.Failed(failureMessage(outcome, timeoutMillis, idle), terminalCommand)
            }
        }

        /**
         * Git's own message, then why the command was stopped when git did not exit by itself. Git's message is its
         * output, then its errors: a stash that conflicts is reported on stdout, most errors on stderr.
         */
        private fun failureMessage(outcome: GitWriteOutcome.Failed, timeoutMillis: Long, idle: Boolean): String {
            val failure = outcome.failure
            val seconds = TimeUnit.MILLISECONDS.toSeconds(timeoutMillis)
            val reason = when (failure.kind) {
                GitFailure.Kind.EXIT_NONZERO -> null

                GitFailure.Kind.TIMEOUT -> if (idle) "Git sent nothing for $seconds seconds and was stopped." else "Git did not finish within $seconds seconds and was stopped."

                GitFailure.Kind.XCODE_TOOLS, GitFailure.Kind.UNSAFE_REPOSITORY -> failure.kind.hint

                GitFailure.Kind.START_FAILED,
                GitFailure.Kind.CRASHED,
                GitFailure.Kind.GIT_NOT_FOUND,
                GitFailure.Kind.CANCELLED,
                -> listOf(failure.kind.hint, failure.detail).filter(String::isNotBlank).joinToString(" ")
            }
            val output = listOf(outcome.stdout, outcome.stderr).map(String::trimEnd).filter(String::isNotEmpty).joinToString("\n")
            return listOfNotNull(cleanOutput(output).ifEmpty { null }, reason).joinToString("\n").ifEmpty { failure.detail }
        }

        /**
         * [text] without progress lines, cut to its last [MAX_MESSAGE_LINES] lines and [MAX_MESSAGE_CHARS] characters.
         * A line redrawn with `\r` keeps its last state, and the padding after remote lines is dropped.
         */
        fun cleanOutput(text: String): String {
            val lines = text.split('\n')
                .map { it.trimEnd('\r').substringAfterLast('\r').trimEnd() }
                .filterNot { line -> PROGRESS_LINES.any { it.containsMatchIn(line) } }
                .dropWhile(String::isBlank)
                .dropLastWhile(String::isBlank)
            val all = lines.joinToString("\n")
            val kept = lines.takeLast(MAX_MESSAGE_LINES).joinToString("\n").takeLast(MAX_MESSAGE_CHARS)
            return if (kept.length < all.length) "…\n$kept" else kept
        }

        /** Whether `git version` printed 2.23 or newer, which has `switch`; null when [versionOutput] names no version. */
        fun hasSwitch(versionOutput: String): Boolean? {
            val match = GIT_VERSION.find(versionOutput) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            return major > SWITCH_MAJOR || (major == SWITCH_MAJOR && minor >= SWITCH_MINOR)
        }

        /**
         * [word] for the terminal's shell: `$SHELL`, Windows PowerShell or `cmd.exe`. Plain when it is letters, digits
         * and `._/-` starting with a letter or `-` (PowerShell reads `1.50` and `1kb` as numbers), else in single
         * quotes; null when it has an [UNSAFE_CHARACTER].
         */
        fun shellWord(word: String): String? = when {
            PLAIN_WORD.matches(word) -> word
            UNSAFE_CHARACTER.containsMatchIn(word) -> null
            else -> "'$word'"
        }

        /**
         * `git commit --only` for [paths], with [message] in `-m` when it is one line that [shellWord] can quote; else
         * without it, so git opens the editor. Null when a path cannot be written safely.
         */
        fun commitCommand(message: String, paths: List<String>): String? {
            val oneLine = message.trim().takeIf { it.isNotEmpty() && shellWord(it) != null }
            return terminalCommand(listOf("git") + LITERAL_PATHSPECS + listOf("commit", "--only") + oneLine?.let { listOf("-m", it) }.orEmpty() + "--" + paths)
        }

        /** [words] as one command line, or null when one of them cannot be written safely. */
        fun terminalCommand(words: List<String>): String? {
            val quoted = words.map(::shellWord)
            return if (null in quoted) null else quoted.joinToString(" ")
        }
    }
}
