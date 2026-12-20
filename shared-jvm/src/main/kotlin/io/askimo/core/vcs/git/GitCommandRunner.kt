/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Runs `git` through [ProcessBuilderExt] at reduced CPU priority, with a hard timeout.
 *
 * - macOS: `taskpolicy -b git …` (background QoS); Linux: `nice -n 10 git …`; Windows: plain
 *   `git` (the scheduler's concurrency cap is the only throttle there).
 * - `--no-optional-locks` / `GIT_OPTIONAL_LOCKS=0` keep status from refreshing the index,
 *   so it never competes with the user's own git commands for `index.lock`.
 * - Long pathspec lists are split so the command line stays under Windows' limit.
 */
internal class GitCommandRunner(
    private val timeoutMillis: Long,
) {
    private val log = logger<GitCommandRunner>()
    private val running: MutableSet<Process> = Collections.synchronizedSet(mutableSetOf())
    private val developerDirLogged = AtomicBoolean(false)
    private val isMac = System.getProperty("os.name", "").lowercase().contains("mac")

    @Volatile
    private var killed = false

    /** Absolute path to `git`, or null when git is not installed. Resolved once, off the UI thread. */
    val gitExecutable: String? by lazy { ProcessBuilderExt.which("git") }

    private val priorityPrefix: List<String> by lazy {
        val os = System.getProperty("os.name", "").lowercase()
        when {
            os.contains("mac") -> listOf("/usr/sbin/taskpolicy").filter { File(it).canExecute() }.map { listOf(it, "-b") }.firstOrNull()
            os.contains("linux") -> ProcessBuilderExt.which("nice")?.let { listOf(it, "-n", "10") }
            else -> null
        } ?: emptyList()
    }

    /** `git status` for [pathspecs] (relative to [repoRoot]). */
    fun status(repoRoot: Path, pathspecs: List<String>): GitOutcome {
        val output = StringBuilder()
        for (specs in chunk(pathspecs)) {
            when (
                val result = run(
                    repoRoot,
                    listOf(
                        "status",
                        "--porcelain=v2",
                        "-z",
                        "--branch",
                        "--untracked-files=normal",
                        "--",
                    ) + specs,
                )
            ) {
                is GitOutcome.Success -> output.append(result.output)
                is GitOutcome.Failure -> return result
            }
        }
        return GitOutcome.Success(output.toString())
    }

    /** `git rev-parse --show-toplevel` from [dir]; null when [dir] is not inside a repository. */
    fun showToplevel(dir: Path): Path? = (run(dir, listOf("rev-parse", "--show-toplevel"), failureExpected = true) as? GitOutcome.Success)
        ?.output
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { Path.of(it) }

    /**
     * Raw `HEAD` content of [relativePath] (repository-relative, `/` separators) via
     * `git cat-file blob`, so no textconv or smudge filters run. Reading stops, and the process
     * is killed, once more than [maxBytes] arrive or the calling thread is interrupted.
     */
    fun headBlob(repoRoot: Path, relativePath: String, maxBytes: Int): GitBlobOutcome = when (
        val result = execute(repoRoot, listOf("cat-file", "blob", "HEAD:$relativePath"), failureExpected = true, maxStdoutBytes = maxBytes)
    ) {
        is RawResult.Ok -> GitBlobOutcome.Content(result.stdout)

        RawResult.Overflow -> GitBlobOutcome.TooLarge

        is RawResult.Failed -> {
            val detail = result.failure.detail.lowercase()
            if (result.failure.kind == GitFailure.Kind.EXIT_NONZERO && BLOB_MISSING_MARKERS.any { it in detail }) {
                GitBlobOutcome.NotInHead
            } else {
                GitBlobOutcome.Failed(result.failure)
            }
        }
    }

    /** Blames [contents] as the current contents of [relativePath], without writing it to disk. */
    fun blame(repoRoot: Path, relativePath: String, contents: ByteArray, maxOutputBytes: Int): GitBlameOutcome {
        log.debug(
            "[git-blame] running blame for {} with {} editor byte(s), output limit {} byte(s)",
            relativePath,
            contents.size,
            maxOutputBytes,
        )
        val outcome = when (
            val result = execute(
                repoRoot,
                listOf("blame", "--line-porcelain", "--contents", "-", "--", relativePath),
                failureExpected = true,
                maxStdoutBytes = maxOutputBytes,
                stdin = contents,
            )
        ) {
            is RawResult.Ok -> GitBlameOutcome.Content(String(result.stdout, Charsets.UTF_8))

            RawResult.Overflow -> GitBlameOutcome.TooLarge

            is RawResult.Failed -> {
                val detail = result.failure.detail.lowercase()
                if (result.failure.kind == GitFailure.Kind.EXIT_NONZERO && BLAME_MISSING_MARKERS.any { it in detail }) {
                    GitBlameOutcome.NotInHead
                } else {
                    GitBlameOutcome.Failed(result.failure)
                }
            }
        }
        log.debug("[git-blame] blame command for {} returned {}", relativePath, outcome.javaClass.simpleName)
        return outcome
    }

    /** Kills every running git process; used when the provider closes. */
    fun killAll() {
        killed = true
        val processes = synchronized(running) { running.toList() }
        if (processes.isNotEmpty()) log.debug("[git-status] killing {} running git process(es)", processes.size)
        processes.forEach { it.destroyForcibly() }
    }

    /**
     * Runs one git command. [failureExpected] marks probes (such as `rev-parse` outside a
     * repository) whose non-zero exit is normal, so it is logged at debug instead of warn.
     */
    private fun run(dir: Path, args: List<String>, failureExpected: Boolean = false): GitOutcome = when (val result = execute(dir, args, failureExpected)) {
        is RawResult.Ok -> GitOutcome.Success(String(result.stdout, Charsets.UTF_8))
        RawResult.Overflow -> failed(GitFailure.Kind.CRASHED, "unexpected output limit")
        is RawResult.Failed -> GitOutcome.Failure(result.failure)
    }

    private fun execute(
        dir: Path,
        args: List<String>,
        failureExpected: Boolean,
        maxStdoutBytes: Int = Int.MAX_VALUE,
        stdin: ByteArray? = null,
    ): RawResult {
        val subcommand = args.firstOrNull()
        val git = gitExecutable
        if (git == null) {
            log.debug("[git-status] git not found; skipping git {} in {}", subcommand, dir)
            return rawFailed(GitFailure.Kind.GIT_NOT_FOUND, "git executable not found on PATH")
        }
        val command = priorityPrefix + listOf(git, "--no-optional-locks", "-c", "core.quotepath=false", "-C", dir.toString()) + args
        log.debug("[git-status] exec: {}", command.joinToString(" ").abbreviate())
        val startedAt = System.nanoTime()
        return try {
            val builder = ProcessBuilderExt.withCachedPath(command).directory(dir.toFile())
            builder.environment()["GIT_OPTIONAL_LOCKS"] = "0"
            builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
            if (isMac) {
                ProcessBuilderExt.repairDeveloperDir(builder.environment())?.let { adjustment ->
                    if (developerDirLogged.compareAndSet(false, true)) log.info("[git-status] {}", adjustment)
                }
            }
            val process = builder.start()
            running += process
            val timedOut = AtomicBoolean(false)
            val callerThread = Thread.currentThread()
            val processDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            val watchdog = timeoutScheduler.scheduleAtFixedRate(
                {
                    if (callerThread.isInterrupted) {
                        process.destroyForcibly()
                    } else if (System.nanoTime() >= processDeadline) {
                        timedOut.set(true)
                        process.destroyForcibly()
                    }
                },
                PROCESS_WATCHDOG_POLL_MILLIS,
                PROCESS_WATCHDOG_POLL_MILLIS,
                TimeUnit.MILLISECONDS,
            )
            try {
                val stderr = ByteArrayOutputStream()
                val stdinWriteFailure = AtomicReference<IOException?>()
                val stderrReader = thread(isDaemon = true, name = "git-status-stderr") {
                    runCatching { process.errorStream.use { it.copyTo(stderr) } }
                }
                val stdinWriter = if (stdin == null) {
                    process.outputStream.close()
                    null
                } else {
                    thread(isDaemon = true, name = "git-status-stdin") {
                        try {
                            process.outputStream.use { it.write(stdin) }
                        } catch (e: IOException) {
                            stdinWriteFailure.set(e)
                        }
                    }
                }
                val stdout = process.inputStream.use { readBounded(it, maxStdoutBytes) }
                if (stdout == null) {
                    process.destroyForcibly()
                    val interrupted = Thread.currentThread().isInterrupted
                    log.debug(
                        "[git-status] git {} in {} stopped: {}",
                        subcommand,
                        dir,
                        if (interrupted) "caller cancelled" else "output exceeded $maxStdoutBytes byte(s)",
                    )
                    return if (interrupted) rawFailed(GitFailure.Kind.CANCELLED, "cancelled") else RawResult.Overflow
                }
                val finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
                stdinWriter?.join(STDERR_WAIT_MILLIS)
                stderrReader.join(STDERR_WAIT_MILLIS)
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                when {
                    killed -> {
                        log.debug("[git-status] git {} in {} stopped because the provider closed", subcommand, dir)
                        rawFailed(GitFailure.Kind.CANCELLED, "provider closed")
                    }

                    timedOut.get() || !finished -> {
                        log.warn("[git-status] git {} timed out after {} ms in {} (limit {} ms)", subcommand, elapsedMs, dir, timeoutMillis)
                        rawFailed(GitFailure.Kind.TIMEOUT, "git $subcommand did not finish within $timeoutMillis ms")
                    }

                    process.exitValue() == 0 && stdinWriteFailure.get() != null -> {
                        val detail = stdinWriteFailure.get()?.message ?: "could not write git stdin"
                        log.warn("[git-blame] could not send editor contents to git in {}: {}", dir, detail)
                        rawFailed(GitFailure.Kind.CRASHED, detail)
                    }

                    process.exitValue() == 0 -> {
                        log.debug("[git-status] git {} ok in {} ms, {} byte(s) of output, dir={}", subcommand, elapsedMs, stdout.size, dir)
                        RawResult.Ok(stdout)
                    }

                    else -> {
                        val message = stderr.toString(Charsets.UTF_8).trim().abbreviate()
                        val failure = GitFailure.fromStderr(process.exitValue(), message)
                        if (failureExpected) {
                            log.debug("[git-status] git {} exited {} in {} ms, dir={}: {}", subcommand, process.exitValue(), elapsedMs, dir, message)
                        } else {
                            log.warn("[git-status] git {} failed [{}] with exit {} in {} ms, dir={}: {}", subcommand, failure.kind.id, process.exitValue(), elapsedMs, dir, message)
                        }
                        RawResult.Failed(failure)
                    }
                }
            } finally {
                watchdog.cancel(false)
                running -= process
                if (process.isAlive) process.destroyForcibly()
            }
        } catch (e: Exception) {
            if (killed) {
                log.debug("[git-status] git {} in {} interrupted by close: {}", subcommand, dir, e.message)
                rawFailed(GitFailure.Kind.CANCELLED, "provider closed")
            } else {
                log.warn("[git-status] git {} could not run in {}: {}", subcommand, dir, e.message)
                rawFailed(GitFailure.Kind.START_FAILED, "${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** Reads [input] fully, or returns null once more than [limit] bytes arrive or the thread is interrupted. */
    private fun readBounded(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        while (true) {
            if (Thread.currentThread().isInterrupted) return null
            val read = input.read(buffer)
            if (read < 0) return out.toByteArray()
            if (out.size().toLong() + read > limit) return null
            out.write(buffer, 0, read)
        }
    }

    private sealed interface RawResult {
        class Ok(val stdout: ByteArray) : RawResult

        data object Overflow : RawResult

        class Failed(val failure: GitFailure) : RawResult
    }

    private fun chunk(pathspecs: List<String>): List<List<String>> {
        val chunks = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var length = 0
        for (spec in pathspecs) {
            if (current.isNotEmpty() && length + spec.length + 1 > MAX_PATHSPEC_CHARS) {
                chunks += current
                current = mutableListOf()
                length = 0
            }
            current += spec
            length += spec.length + 1
        }
        if (current.isNotEmpty() || chunks.isEmpty()) chunks += current
        return chunks
    }

    private companion object {
        fun failed(kind: GitFailure.Kind, detail: String) = GitOutcome.Failure(GitFailure(kind, detail))

        fun rawFailed(kind: GitFailure.Kind, detail: String): RawResult = RawResult.Failed(GitFailure(kind, detail))

        const val READ_BUFFER_BYTES = 8 * 1024
        const val PROCESS_WATCHDOG_POLL_MILLIS = 50L

        /** stderr fragments of `git cat-file` when the path (or HEAD itself) is not committed. */
        val BLOB_MISSING_MARKERS = listOf("does not exist in", "exists on disk, but not in", "invalid object name", "not a valid object name")

        val BLAME_MISSING_MARKERS = listOf("no such path", "not in the working tree", "does not exist in")

        /** Keeps one command line well under Windows' 32,767-character limit. */
        const val MAX_PATHSPEC_CHARS = 20_000

        const val STDERR_WAIT_MILLIS = 200L

        const val MAX_LOGGED_CHARS = 500

        fun String.abbreviate(): String = if (length <= MAX_LOGGED_CHARS) this else take(MAX_LOGGED_CHARS) + "… (+${length - MAX_LOGGED_CHARS} chars)"

        val timeoutScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "git-status-timeout").apply { isDaemon = true }
        }
    }
}
