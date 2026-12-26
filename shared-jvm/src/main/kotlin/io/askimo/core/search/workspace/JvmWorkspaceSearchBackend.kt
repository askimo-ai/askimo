/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.regex.Pattern

/**
 * Searches with Java regex when ripgrep is unavailable. It applies the built-in ignored folders,
 * `.gitignore` and `.ignore` files from the workspace root down, and the request's globs; see
 * the Find in Files design for what it does not apply. Emits no [WorkspaceSearchEvent.Started].
 */
internal class JvmWorkspaceSearchBackend(private val settings: WorkspaceSearchSettings) {

    /**
     * [pattern] comes from [WorkspaceSearchPatterns.compile]; [skipPaths] are searched from open
     * editors instead; [maxResults] is what remains of the total cap after those files.
     */
    fun search(
        pattern: Pattern,
        filter: WorkspacePathFilter,
        skipPaths: Set<Path>,
        maxResults: Int,
    ): Flow<WorkspaceSearchEvent> = channelFlow {
        val scanners = settings.maxConcurrentScans.coerceAtLeast(1)
        val executor = Executors.newFixedThreadPool(scanners + 1, searchThreadFactory())
        val dispatcher = executor.asCoroutineDispatcher()
        val state = ScanState(maxResults)
        try {
            coroutineScope {
                val paths = Channel<Path>(PATH_BUFFER)
                launch(dispatcher) {
                    try {
                        walk(filter, skipPaths, paths, currentCoroutineContext().job, state)
                    } finally {
                        paths.close()
                    }
                }
                val workers = List(scanners) {
                    launch(dispatcher) {
                        val job = currentCoroutineContext().job
                        for (path in paths) {
                            if (state.stopped.get()) break
                            scan(path, pattern, state, job)
                        }
                    }
                }
                try {
                    workers.joinAll()
                } finally {
                    // Wakes the walker if it is blocked on a full channel.
                    paths.cancel()
                }
            }
            send(
                WorkspaceSearchEvent.Completed(
                    filesScanned = state.filesScanned.get(),
                    matchCount = state.matchCount.get(),
                    isTruncated = state.truncated.get(),
                    warnings = state.warnings.toList(),
                    regexTimeouts = state.regexTimeouts.get(),
                ),
            )
        } finally {
            dispatcher.close()
        }
    }

    private class ScanState(val maxResults: Int) {
        val matchCount = AtomicInteger()
        val filesScanned = AtomicLong()
        val regexTimeouts = AtomicInteger()
        val truncated = AtomicBoolean()
        val stopped = AtomicBoolean()
        val lastProgressNanos = AtomicLong(System.nanoTime())
        val warnings: MutableList<String> = Collections.synchronizedList(mutableListOf())

        fun warn(message: String) {
            if (warnings.size < MAX_WARNINGS) warnings += message
        }

        /** Takes up to [count] matches from the total budget and returns how many were granted. */
        fun reserve(count: Int): Int {
            while (true) {
                val current = matchCount.get()
                val granted = minOf(count, maxResults - current).coerceAtLeast(0)
                if (matchCount.compareAndSet(current, current + granted)) return granted
            }
        }
    }

    private fun ProducerScope<WorkspaceSearchEvent>.walk(
        filter: WorkspacePathFilter,
        skipPaths: Set<Path>,
        paths: Channel<Path>,
        job: Job,
        state: ScanState,
    ) {
        val layers = ArrayList(filter.layersAboveStart())
        val pushed = ArrayDeque<Boolean>()
        Files.walkFileTree(
            filter.start,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!job.isActive || state.stopped.get()) return FileVisitResult.TERMINATE
                    if (dir != filter.start && filter.isExcluded(dir, isDirectory = true, layers)) return FileVisitResult.SKIP_SUBTREE
                    val layer = WorkspaceIgnoreRules.load(dir)
                    if (layer != null) layers += layer
                    pushed.addLast(layer != null)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (pushed.removeLast()) layers.removeAt(layers.lastIndex)
                    return if (job.isActive && !state.stopped.get()) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!job.isActive || state.stopped.get()) return FileVisitResult.TERMINATE
                    if (!attrs.isRegularFile || attrs.size() > settings.maxFileSizeBytes) return FileVisitResult.CONTINUE
                    if (file in skipPaths || filter.isExcluded(file, isDirectory = false, layers)) return FileVisitResult.CONTINUE
                    return if (paths.trySendBlocking(file).isSuccess) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    state.warn("${filter.relativePath(file)}: ${exc.message ?: exc.javaClass.simpleName}")
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }

    private suspend fun SendChannel<WorkspaceSearchEvent>.scan(path: Path, pattern: Pattern, state: ScanState, job: Job) {
        val text = try {
            readSearchableText(path, settings.maxFileSizeBytes)
        } catch (e: IOException) {
            state.warn("${path.fileName}: ${e.message ?: e.javaClass.simpleName}")
            null
        } ?: return

        val remaining = state.maxResults - state.matchCount.get()
        if (remaining <= 0) {
            stop(state)
            return
        }
        val result = scanText(
            text = text,
            pattern = pattern,
            maxMatches = minOf(settings.maxMatchesPerFile, remaining),
            timeoutNanos = TimeUnit.MILLISECONDS.toNanos(settings.regexTimeoutMillisPerFile),
            isCancelled = { !job.isActive },
        )
        state.filesScanned.incrementAndGet()
        if (result.hasTimedOut) {
            state.regexTimeouts.incrementAndGet()
            state.truncated.set(true)
        }
        if (result.hasOverflow) state.truncated.set(true)
        if (result.matches.isNotEmpty()) {
            val granted = state.reserve(result.matches.size)
            if (granted < result.matches.size) stop(state)
            if (granted > 0) send(WorkspaceSearchEvent.FileMatches(path, result.matches.take(granted)))
        }
        if (state.matchCount.get() >= state.maxResults) stop(state)

        val now = System.nanoTime()
        val last = state.lastProgressNanos.get()
        if (now - last >= PROGRESS_INTERVAL_NANOS && state.lastProgressNanos.compareAndSet(last, now)) {
            send(WorkspaceSearchEvent.Progress(state.filesScanned.get()))
        }
    }

    private fun stop(state: ScanState) {
        state.truncated.set(true)
        state.stopped.set(true)
    }

    private fun searchThreadFactory(): ThreadFactory {
        val counter = AtomicInteger()
        return ThreadFactory { runnable ->
            Thread(runnable, "askimo-search-${counter.incrementAndGet()}").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
    }

    companion object {
        private const val PATH_BUFFER = 256
        private const val MAX_WARNINGS = 50
        private val PROGRESS_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(100)

        /**
         * Reads [path] as the editor would: null when it is larger than [maxBytes], contains a
         * NUL byte, or is not valid UTF-8. A leading BOM stays in the text as `U+FEFF`.
         */
        fun readSearchableText(path: Path, maxBytes: Long): String? {
            val bytes = Files.readAllBytes(path)
            if (bytes.size > maxBytes || bytes.any { it == 0.toByte() }) return null
            return try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            } catch (_: CharacterCodingException) {
                null
            }
        }
    }
}
