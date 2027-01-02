/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import io.askimo.core.logging.logger
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Path
import kotlin.concurrent.thread

/** Ripgrep could not run at all (missing, blocked, or killed before any output); use the fallback. */
internal class RipgrepUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Runs ripgrep and streams its results. The flow throws [RipgrepUnavailableException] only before
 * any result was emitted. It emits no [WorkspaceSearchEvent.Started]; the caller does.
 */
internal class RipgrepSearchBackend(
    private val executable: Path,
    private val settings: WorkspaceSearchSettings,
) {
    private val log = logger<RipgrepSearchBackend>()

    /**
     * [root] and [start] are absolute and normalized; [skipPaths] are files searched from open
     * editors instead. [maxResults] is what remains of the total cap after those files.
     */
    fun search(
        request: WorkspaceSearchRequest,
        root: Path,
        start: Path,
        skipPaths: Set<Path>,
        maxResults: Int,
    ): Flow<WorkspaceSearchEvent> = callbackFlow {
        val searchPath = if (start == root) "." else root.relativize(start).toString()
        val command = RipgrepArguments.build(executable, request, settings, searchPath)
        val process = try {
            ProcessBuilder(command).directory(root.toFile()).start()
        } catch (e: IOException) {
            throw RipgrepUnavailableException("ripgrep could not be started: ${e.message ?: e.javaClass.simpleName}", e)
        }
        val _ = runCatching { process.outputStream.close() }
        val stderr = StderrCollector(process.errorStream)
        val parser = RipgrepJsonParser(root, skipPaths, settings.maxMatchesPerFile, maxResults)

        thread(isDaemon = true, name = "askimo-search-rg", priority = Thread.MIN_PRIORITY) {
            try {
                readResults(process, parser, stderr)
            } catch (e: Exception) {
                if (!isClosedForSend) {
                    log.warn("ripgrep search failed", e)
                    trySendBlocking(WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.ERROR, e.message ?: "Search failed", e))
                }
            } finally {
                close()
            }
        }
        awaitClose { destroy(process) }
    }

    private fun ProducerScope<WorkspaceSearchEvent>.readResults(
        process: Process,
        parser: RipgrepJsonParser,
        stderr: StderrCollector,
    ) {
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val event = try {
                        parser.accept(line)
                    } catch (e: Exception) {
                        log.debug("Skipping unreadable ripgrep output: {}", e.message)
                        null
                    }
                    if (event != null && trySendBlocking(event).isFailure) return
                    if (parser.isCapReached) break
                }
            }
        } catch (e: IOException) {
            // The stream closes under us when the search is cancelled.
            if (isClosedForSend) return
            throw e
        }
        if (isClosedForSend) return
        if (parser.isCapReached) {
            destroy(process)
            trySendBlocking(completed(parser, truncated = true, warnings = emptyList()))
            return
        }

        val exitCode = process.waitFor()
        finishSearch(parser, exitCode, stderr.await())
    }

    private fun ProducerScope<WorkspaceSearchEvent>.finishSearch(parser: RipgrepJsonParser, exitCode: Int, errorText: String) {
        when {
            exitCode == 0 || exitCode == 1 -> trySendBlocking(completed(parser, parser.isTruncated, emptyList()))

            exitCode == 2 && parser.hasSeenSummary -> trySendBlocking(completed(parser, parser.isTruncated, warningLines(errorText)))

            exitCode == 2 -> {
                val reason = if (PATTERN_ERROR_MARKERS.any { errorText.contains(it, ignoreCase = true) }) {
                    WorkspaceSearchFailure.INVALID_PATTERN
                } else {
                    WorkspaceSearchFailure.ERROR
                }
                trySendBlocking(WorkspaceSearchEvent.Failed(reason, errorText.trim().ifEmpty { "ripgrep reported an error" }))
            }

            !parser.hasSeenOutput -> close(RipgrepUnavailableException("ripgrep stopped before searching (exit code $exitCode). ${errorText.trim()}".trim()))

            else -> trySendBlocking(
                WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.ERROR, "ripgrep stopped unexpectedly (exit code $exitCode)"),
            )
        }
    }

    private fun completed(parser: RipgrepJsonParser, truncated: Boolean, warnings: List<String>) = WorkspaceSearchEvent.Completed(
        filesScanned = parser.filesScanned,
        matchCount = parser.matchCount,
        isTruncated = truncated,
        warnings = warnings,
    )

    private fun warningLines(errorText: String): List<String> = errorText.lineSequence().map(String::trim).filter(String::isNotEmpty).take(MAX_WARNINGS).toList()

    private fun destroy(process: Process) {
        process.descendants().forEach { it.destroyForcibly() }
        process.destroyForcibly()
    }

    /** Drains stderr on its own thread so a full pipe cannot block ripgrep; keeps the first [MAX_STDERR_BYTES]. */
    private class StderrCollector(stream: InputStream) {
        private val buffer = ByteArrayOutputStream()
        private val reader = thread(isDaemon = true, name = "askimo-search-rg-stderr") {
            try {
                stream.use { input ->
                    val chunk = ByteArray(8192)
                    while (true) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        synchronized(buffer) {
                            val room = MAX_STDERR_BYTES - buffer.size()
                            if (room > 0) buffer.write(chunk, 0, minOf(room, read))
                        }
                    }
                }
            } catch (_: IOException) {
            }
        }

        fun await(): String {
            reader.join(STDERR_WAIT_MILLIS)
            return synchronized(buffer) { buffer.toString(Charsets.UTF_8) }
        }
    }

    private companion object {
        const val MAX_STDERR_BYTES = 64 * 1024
        const val STDERR_WAIT_MILLIS = 2_000L
        const val MAX_WARNINGS = 50
        val PATTERN_ERROR_MARKERS = listOf("regex parse error", "error parsing regex", "PCRE2")
    }
}
