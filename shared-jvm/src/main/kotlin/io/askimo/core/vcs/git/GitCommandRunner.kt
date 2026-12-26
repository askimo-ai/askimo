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
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Runs `git` through [ProcessBuilderExt] at reduced CPU priority, with a hard timeout.
 *
 * - macOS: `taskpolicy -b git …` (background QoS); Linux: `nice -n 10 git …`; Windows: plain
 *   `git` (the scheduler's concurrency cap is the only throttle there).
 * - [isInteractive] runners (history, which the user waits for) use `taskpolicy -c utility` on macOS instead:
 *   background QoS made `git log` on git/git about 3× slower (5.1 s instead of 1.5 s).
 * - `--no-optional-locks` / `GIT_OPTIONAL_LOCKS=0` keep status from refreshing the index,
 *   so it never competes with the user's own git commands for `index.lock`.
 * - Long pathspec lists are split so the command line stays under Windows' limit.
 */
internal class GitCommandRunner(
    private val timeoutMillis: Long,
    private val isInteractive: Boolean = false,
) {
    private val log = logger<GitCommandRunner>()
    private val running: MutableSet<Process> = Collections.synchronizedSet(mutableSetOf())
    private val developerDirLogged = AtomicBoolean(false)
    private val isMac = System.getProperty("os.name", "").lowercase().contains("mac")

    @Volatile
    private var wasKilled = false

    /** Absolute path to `git`, or null when git is not installed. Resolved once, off the UI thread. */
    val gitExecutable: String? by lazy { ProcessBuilderExt.which("git") }

    private val priorityPrefix: List<String> by lazy {
        val os = System.getProperty("os.name", "").lowercase()
        when {
            os.contains("mac") -> listOf("/usr/sbin/taskpolicy")
                .filter { File(it).canExecute() }
                .map { if (isInteractive) listOf(it, "-c", "utility") else listOf(it, "-b") }
                .firstOrNull()
                .orEmpty()

            os.contains("linux") -> ProcessBuilderExt.which("nice")?.let { listOf(it, "-n", "10") }.orEmpty()

            else -> emptyList()
        }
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

    /**
     * Runs a git command once with a [timeoutMillis] limit instead of the status timeout. Returns its stdout.
     * [failureExpected] logs a non-zero exit at debug level.
     */
    fun output(dir: Path, args: List<String>, timeoutMillis: Long, failureExpected: Boolean = false): GitOutcome = run(dir, args, failureExpected, timeoutMillis)

    /**
     * Streams stdout of a long-running command as records split on [separator]. The bytes before the first
     * separator are ignored.
     *
     * - A record longer than [maxRecordBytes] keeps its first [maxRecordBytes] bytes plus, when present, the part
     *   after its last [fieldSeparator]; [onRecord] then gets `truncated = true`.
     * - [onRecord] returning false stops git at once (the process is destroyed, not drained).
     * - There is no total deadline: git is stopped when it sends nothing for [idleTimeoutMillis], or when the
     *   calling thread is interrupted.
     */
    fun streamRecords(
        dir: Path,
        args: List<String>,
        idleTimeoutMillis: Long,
        separator: Byte,
        fieldSeparator: Byte,
        maxRecordBytes: Int,
        onRecord: (bytes: ByteArray, truncated: Boolean) -> Boolean,
    ): GitStreamResult {
        val splitter = RecordSplitter(separator, fieldSeparator, maxRecordBytes, onRecord)
        val result = pump(dir, args, idleTimeoutMillis, idle = true) { buffer, length -> splitter.accept(buffer, length) }
        return if (result == GitStreamResult.Completed && !splitter.finish()) GitStreamResult.Stopped else result
    }

    /**
     * Reads stdout up to [maxBytes] and [maxLines]. When git prints more, it is stopped and the output is cut after
     * the last full line that fits ([GitTruncatedOutcome.Content.isTruncated]). [timeoutMillis] is a total deadline.
     */
    fun readTruncated(dir: Path, args: List<String>, timeoutMillis: Long, maxBytes: Int, maxLines: Int): GitTruncatedOutcome {
        val reader = TruncatingReader(maxBytes, maxLines)
        return when (val result = pump(dir, args, timeoutMillis, idle = false) { buffer, length -> reader.accept(buffer, length) }) {
            GitStreamResult.Completed, GitStreamResult.Stopped -> GitTruncatedOutcome.Content(reader.bytes(), reader.isTruncated)
            GitStreamResult.TimedOut -> GitTruncatedOutcome.Failed(GitFailure(GitFailure.Kind.TIMEOUT, "git did not finish within $timeoutMillis ms"))
            GitStreamResult.Cancelled -> GitTruncatedOutcome.Failed(GitFailure(GitFailure.Kind.CANCELLED, "cancelled"))
            is GitStreamResult.Failed -> GitTruncatedOutcome.Failed(result.failure)
        }
    }

    /**
     * Starts git and hands stdout chunks to [onChunk] until it returns false. The watchdog stops git after
     * [timeoutMillis] without output ([idle]) or in total, and when the calling thread is interrupted.
     */
    private fun pump(
        dir: Path,
        args: List<String>,
        timeoutMillis: Long,
        idle: Boolean,
        onChunk: (ByteArray, Int) -> Boolean,
    ): GitStreamResult {
        val subcommand = args.subcommand()
        val git = gitExecutable ?: return GitStreamResult.Failed(GitFailure(GitFailure.Kind.GIT_NOT_FOUND, "git executable not found on PATH"))
        val command = gitCommand(git, dir, args)
        log.debug("[git-history] stream: {}", command.joinToString(" ").abbreviate())
        val startedAt = System.nanoTime()
        val process = try {
            processBuilder(command, dir).apply { environment()["GIT_FLUSH"] = "1" }.start()
        } catch (e: Exception) {
            log.warn("[git-history] git {} could not run in {}: {}", subcommand, dir, e.message)
            return GitStreamResult.Failed(GitFailure(GitFailure.Kind.START_FAILED, e.describe()))
        }
        running += process
        val timedOut = AtomicBoolean(false)
        val lastActivity = AtomicLong(startedAt)
        val callerThread = Thread.currentThread()
        val since: () -> Long = if (idle) {
            lastActivity::get
        } else {
            { startedAt }
        }
        val watchdog = watch(process, callerThread, TimeUnit.MILLISECONDS.toNanos(timeoutMillis), timedOut, since)
        val run = StreamRun(subcommand, dir, startedAt, timeoutMillis)
        return try {
            process.outputStream.close()
            val stderr = BoundedBuffer(MAX_STDERR_BYTES)
            val stderrReader = thread(isDaemon = true, name = "git-history-stderr") {
                runCatching { process.errorStream.use { stderr.drain(it) } }
            }
            val wasStopped = process.inputStream.use { readChunks(it, lastActivity, onChunk) }
            when {
                wasStopped -> run.stopped(process)
                wasKilled || callerThread.isInterrupted -> run.cancelled()
                timedOut.get() -> run.timedOut()
                else -> run.finished(process, stderr, stderrReader)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            log.debug("[git-history] git {} interrupted in {}: {}", subcommand, dir, e.message)
            GitStreamResult.Cancelled
        } catch (e: Exception) {
            run.crashed(e)
        } finally {
            watchdog.cancel(false)
            running -= process
            if (process.isAlive) process.destroyTree()
        }
    }

    /** Stops [process] when [callerThread] is interrupted or [timeoutNanos] have passed since [since]. */
    private fun watch(
        process: Process,
        callerThread: Thread,
        timeoutNanos: Long,
        timedOut: AtomicBoolean,
        since: () -> Long,
    ) = timeoutScheduler.scheduleWithFixedDelay(
        {
            if (callerThread.isInterrupted) {
                process.destroyTree()
            } else if (System.nanoTime() - since() >= timeoutNanos) {
                timedOut.set(true)
                process.destroyTree()
            }
        },
        PROCESS_WATCHDOG_POLL_MILLIS,
        PROCESS_WATCHDOG_POLL_MILLIS,
        TimeUnit.MILLISECONDS,
    )

    /** Feeds [input] to [onChunk] until the end of the stream. Returns true when [onChunk] asked to stop. */
    private fun readChunks(input: InputStream, lastActivity: AtomicLong, onChunk: (ByteArray, Int) -> Boolean): Boolean {
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        while (true) {
            val read = try {
                input.read(buffer)
            } catch (_: IOException) {
                -1
            }
            if (read < 0) return false
            lastActivity.set(System.nanoTime())
            if (read > 0 && !onChunk(buffer, read)) return true
        }
    }

    /** Logs and builds the [GitStreamResult] of one [pump] call. */
    private inner class StreamRun(val subcommand: String?, val dir: Path, val startedAt: Long, val timeoutMillis: Long) {
        private val elapsedMs get() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        fun stopped(process: Process): GitStreamResult {
            process.destroyTree()
            log.debug("[git-history] git {} stopped by the reader after {} ms, dir={}", subcommand, elapsedMs, dir)
            return GitStreamResult.Stopped
        }

        fun cancelled(): GitStreamResult {
            log.debug("[git-history] git {} cancelled after {} ms, dir={}", subcommand, elapsedMs, dir)
            return GitStreamResult.Cancelled
        }

        fun timedOut(): GitStreamResult {
            log.warn("[git-history] git {} sent nothing for {} ms; stopped after {} ms, dir={}", subcommand, timeoutMillis, elapsedMs, dir)
            return GitStreamResult.TimedOut
        }

        fun crashed(e: Exception): GitStreamResult {
            if (wasKilled) return GitStreamResult.Cancelled
            log.warn("[git-history] git {} output could not be read in {}", subcommand, dir, e)
            return GitStreamResult.Failed(GitFailure(GitFailure.Kind.CRASHED, e.describe()))
        }

        fun finished(process: Process, stderr: BoundedBuffer, stderrReader: Thread): GitStreamResult {
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) return GitStreamResult.TimedOut
            stderrReader.join(STDERR_WAIT_MILLIS)
            val exit = process.exitValue()
            if (exit == 0) {
                log.debug("[git-history] git {} ok in {} ms, dir={}", subcommand, elapsedMs, dir)
                return GitStreamResult.Completed
            }
            val message = stderr.text().trim().abbreviate()
            log.warn("[git-history] git {} failed with exit {} in {} ms, dir={}: {}", subcommand, exit, elapsedMs, dir, message)
            return GitStreamResult.Failed(GitFailure.fromStderr(exit, message))
        }
    }

    /** Kills every running git process; used when the provider closes. */
    fun killAll() {
        wasKilled = true
        val processes = synchronized(running) { running.toList() }
        if (processes.isNotEmpty()) log.debug("[git-status] killing {} running git process(es)", processes.size)
        processes.forEach { it.destroyForcibly() }
    }

    /**
     * Runs one git command. [failureExpected] marks probes (such as `rev-parse` outside a
     * repository) whose non-zero exit is normal, so it is logged at debug instead of warn.
     */
    private fun run(
        dir: Path,
        args: List<String>,
        failureExpected: Boolean = false,
        commandTimeoutMillis: Long = timeoutMillis,
    ): GitOutcome = when (val result = execute(dir, args, failureExpected, commandTimeoutMillis = commandTimeoutMillis)) {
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
        commandTimeoutMillis: Long = timeoutMillis,
    ): RawResult {
        val subcommand = args.subcommand()
        val git = gitExecutable
        if (git == null) {
            log.debug("[git-status] git not found; skipping git {} in {}", subcommand, dir)
            return rawFailed(GitFailure.Kind.GIT_NOT_FOUND, "git executable not found on PATH")
        }
        val command = gitCommand(git, dir, args)
        log.debug("[git-status] exec: {}", command.joinToString(" ").abbreviate())
        val startedAt = System.nanoTime()
        return try {
            val process = processBuilder(command, dir).start()
            running += process
            val timedOut = AtomicBoolean(false)
            val callerThread = Thread.currentThread()
            val processDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(commandTimeoutMillis)
            val watchdog = timeoutScheduler.scheduleWithFixedDelay(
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
                    val wasInterrupted = Thread.currentThread().isInterrupted
                    log.debug(
                        "[git-status] git {} in {} stopped: {}",
                        subcommand,
                        dir,
                        if (wasInterrupted) "caller cancelled" else "output exceeded $maxStdoutBytes byte(s)",
                    )
                    return if (wasInterrupted) rawFailed(GitFailure.Kind.CANCELLED, "cancelled") else RawResult.Overflow
                }
                val hasFinished = process.waitFor(commandTimeoutMillis, TimeUnit.MILLISECONDS)
                stdinWriter?.join(STDERR_WAIT_MILLIS)
                stderrReader.join(STDERR_WAIT_MILLIS)
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                when {
                    wasKilled -> {
                        log.debug("[git-status] git {} in {} stopped because the provider closed", subcommand, dir)
                        rawFailed(GitFailure.Kind.CANCELLED, "provider closed")
                    }

                    timedOut.get() || !hasFinished -> {
                        log.warn("[git-status] git {} timed out after {} ms in {} (limit {} ms)", subcommand, elapsedMs, dir, commandTimeoutMillis)
                        rawFailed(GitFailure.Kind.TIMEOUT, "git ${subcommand ?: "command"} did not finish within $commandTimeoutMillis ms")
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
            if (wasKilled) {
                log.debug("[git-status] git {} in {} interrupted by close: {}", subcommand, dir, e.message)
                rawFailed(GitFailure.Kind.CANCELLED, "provider closed")
            } else {
                log.warn("[git-status] git {} could not run in {}: {}", subcommand, dir, e.message)
                rawFailed(GitFailure.Kind.START_FAILED, e.describe())
            }
        }
    }

    private fun gitCommand(git: String, dir: Path, args: List<String>): List<String> = priorityPrefix + listOf(git, "--no-optional-locks", "-c", "core.quotepath=false", "-C", dir.toString()) + args

    private fun processBuilder(command: List<String>, dir: Path): ProcessBuilderExt {
        val builder = ProcessBuilderExt.withCachedPath(command).directory(dir.toFile())
        builder.environment()["GIT_OPTIONAL_LOCKS"] = "0"
        builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
        if (isMac) {
            ProcessBuilderExt.repairDeveloperDir(builder.environment())?.let { adjustment ->
                if (developerDirLogged.compareAndSet(false, true)) log.info("[git-status] {}", adjustment)
            }
        }
        return builder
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
        val current = mutableListOf<String>()
        var length = 0
        for (spec in pathspecs) {
            if (current.isNotEmpty() && length + spec.length + 1 > MAX_PATHSPEC_CHARS) {
                chunks += current.toList()
                current.clear()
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

        /** `SimpleName: message`, or just the class name when the exception carries no message. */
        fun Throwable.describe(): String = message?.let { "${javaClass.simpleName}: $it" } ?: javaClass.simpleName

        const val READ_BUFFER_BYTES = 8 * 1024
        const val STREAM_BUFFER_BYTES = 64 * 1024
        const val MAX_STDERR_BYTES = 64 * 1024
        const val PROCESS_WATCHDOG_POLL_MILLIS = 50L

        /** stderr fragments of `git cat-file` when the path (or HEAD itself) is not committed. */
        val BLOB_MISSING_MARKERS = listOf("does not exist in", "exists on disk, but not in", "invalid object name", "not a valid object name")

        val BLAME_MISSING_MARKERS = listOf("no such path", "not in the working tree", "does not exist in")

        /** Keeps one command line well under Windows' 32,767-character limit. */
        const val MAX_PATHSPEC_CHARS = 20_000

        const val STDERR_WAIT_MILLIS = 200L

        const val MAX_LOGGED_CHARS = 500

        /** The git subcommand, skipping global options such as `-c key=value` and `--literal-pathspecs`. */
        fun List<String>.subcommand(): String? {
            var i = 0
            while (i < size) {
                val arg = this[i]
                when {
                    arg == "-c" || arg == "-C" -> i += 2
                    arg.startsWith("-") -> i++
                    else -> return arg
                }
            }
            return null
        }

        /** Destroys the process and its children, so a child holding stdout cannot keep the reader blocked. */
        fun Process.destroyTree() {
            runCatching { descendants().forEach { it.destroyForcibly() } }
            destroyForcibly()
        }

        fun String.abbreviate(): String = if (length <= MAX_LOGGED_CHARS) this else take(MAX_LOGGED_CHARS) + "… (+${length - MAX_LOGGED_CHARS} chars)"

        val timeoutScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "git-status-timeout").apply { isDaemon = true }
        }
    }
}

internal sealed interface GitStreamResult {
    /** Git exited with status 0 and all output was read. */
    data object Completed : GitStreamResult

    /** The reader asked to stop; git was destroyed. */
    data object Stopped : GitStreamResult

    /** No output for the idle timeout (streams), or the total deadline passed (truncating reads). */
    data object TimedOut : GitStreamResult

    /** The calling thread was interrupted, or the provider closed. */
    data object Cancelled : GitStreamResult

    data class Failed(val failure: GitFailure) : GitStreamResult
}

internal sealed interface GitTruncatedOutcome {
    class Content(val bytes: ByteArray, val isTruncated: Boolean) : GitTruncatedOutcome

    data class Failed(val failure: GitFailure) : GitTruncatedOutcome
}

/** Splits a byte stream into records; see [GitCommandRunner.streamRecords]. */
internal class RecordSplitter(
    private val separator: Byte,
    private val fieldSeparator: Byte,
    private val maxRecordBytes: Int,
    private val onRecord: (ByteArray, Boolean) -> Boolean,
) {
    private val head = ByteArrayOutputStream()
    private var tail: ByteArrayOutputStream? = null
    private var hasOverflowed = false
    private var hasStarted = false

    /** Returns false when [onRecord] asked to stop. */
    fun accept(buffer: ByteArray, length: Int): Boolean {
        var start = 0
        for (i in 0 until length) {
            if (buffer[i] != separator) continue
            append(buffer, start, i)
            if (!emit()) return false
            hasStarted = true
            start = i + 1
        }
        append(buffer, start, length)
        return true
    }

    /** Emits the last record, which has no separator after it. Returns false when [onRecord] asked to stop. */
    fun finish(): Boolean = emit()

    private fun append(buffer: ByteArray, from: Int, to: Int) {
        if (!hasStarted || from >= to) return
        var offset = from
        if (!hasOverflowed) {
            val fits = minOf(to - from, maxRecordBytes - head.size())
            head.write(buffer, offset, fits)
            offset += fits
            if (offset == to) return
            hasOverflowed = true
        }
        var lastField = -1
        for (i in offset until to) if (buffer[i] == fieldSeparator) lastField = i
        if (lastField >= 0) {
            tail = ByteArrayOutputStream()
            offset = lastField + 1
        }
        tail?.let { it.write(buffer, offset, minOf(to - offset, maxRecordBytes - it.size()).coerceAtLeast(0)) }
    }

    private fun emit(): Boolean {
        if (!hasStarted) return true
        val bytes = tail?.let { head.toByteArray() + fieldSeparator + it.toByteArray() } ?: head.toByteArray()
        val isTruncated = hasOverflowed
        head.reset()
        tail = null
        hasOverflowed = false
        return bytes.isEmpty() || onRecord(bytes, isTruncated)
    }
}

/** Keeps output up to a byte and line budget, cut after the last full line; see [GitCommandRunner.readTruncated]. */
internal class TruncatingReader(private val maxBytes: Int, private val maxLines: Int) {
    private val out = ByteArrayOutputStream()
    private var lines = 0
    private var cutAt = 0

    var isTruncated = false
        private set

    /** Returns false once the budget is exceeded. */
    fun accept(buffer: ByteArray, length: Int): Boolean {
        for (i in 0 until length) {
            if (out.size() + (i + 1) > maxBytes || lines >= maxLines) {
                out.write(buffer, 0, i)
                isTruncated = true
                return false
            }
            if (buffer[i] == NEWLINE) {
                lines++
                cutAt = out.size() + i + 1
            }
        }
        out.write(buffer, 0, length)
        return true
    }

    fun bytes(): ByteArray = if (isTruncated) out.toByteArray().copyOf(cutAt) else out.toByteArray()

    private companion object {
        const val NEWLINE = '\n'.code.toByte()
    }
}

/** Collects the first [limit] bytes of a stream and discards the rest, so git never blocks on a full pipe. */
private class BoundedBuffer(private val limit: Int) {
    private val out = ByteArrayOutputStream()

    fun drain(input: InputStream) {
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            synchronized(out) { out.write(buffer, 0, minOf(read, limit - out.size()).coerceAtLeast(0)) }
        }
    }

    fun text(): String = synchronized(out) { out.toString(Charsets.UTF_8) }
}
