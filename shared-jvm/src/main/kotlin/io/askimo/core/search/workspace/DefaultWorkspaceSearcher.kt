/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import io.askimo.core.logging.logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Searches with the bundled ripgrep and falls back to [JvmWorkspaceSearchBackend] when ripgrep
 * cannot run. Open editor buffers are searched in memory and replace their files' disk results.
 */
class DefaultWorkspaceSearcher internal constructor(
    private val settingsProvider: () -> WorkspaceSearchSettings,
    private val locateRipgrep: () -> RipgrepLocation,
) : WorkspaceSearcher {
    constructor() : this(WorkspaceSearchSettings::fromAppConfig, RipgrepLocator::locate)

    private val log = logger<DefaultWorkspaceSearcher>()

    /** Why ripgrep failed to run earlier in this app session; later searches skip it. */
    @Volatile
    private var ripgrepFailure: String? = null

    @Volatile
    private var hasLoggedFallback = false

    override fun search(
        request: WorkspaceSearchRequest,
        openBuffers: List<OpenBufferSnapshot>,
    ): Flow<WorkspaceSearchEvent> = flow { runSearch(request, openBuffers) }.flowOn(Dispatchers.IO)

    private suspend fun FlowCollector<WorkspaceSearchEvent>.runSearch(
        request: WorkspaceSearchRequest,
        openBuffers: List<OpenBufferSnapshot>,
    ) {
        if (request.query.isEmpty()) {
            emit(WorkspaceSearchEvent.Completed(filesScanned = 0, matchCount = 0, isTruncated = false))
            return
        }
        if (WorkspaceSearchPatterns.isMultiline(request.query, request.mode)) {
            emit(WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.MULTILINE_NOT_SUPPORTED, "Multiline search is not supported yet."))
            return
        }
        val root = request.root.toAbsolutePath().normalize()
        if (!Files.isDirectory(root)) {
            emit(WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.INVALID_SCOPE, "The workspace folder does not exist: $root"))
            return
        }
        val start = request.scope?.let { root.resolve(it).toAbsolutePath().normalize() } ?: root
        if (!start.startsWith(root) || !Files.isDirectory(start)) {
            emit(WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.INVALID_SCOPE, "The folder to search is not in the workspace: $start"))
            return
        }

        val settings = settingsProvider()
        var patternError: PatternSyntaxException? = null
        val pattern = try {
            WorkspaceSearchPatterns.compile(request)
        } catch (e: PatternSyntaxException) {
            patternError = e
            null
        }
        val buffers = openBuffers
            .map { it.copy(path = it.path.toAbsolutePath().normalize()) }
            .filter { it.path.startsWith(root) && it.path != root }
            .distinctBy { it.path }
        // Disk results for open files are replaced by the buffers, unless the buffers can't be searched.
        val skipPaths = if (pattern != null) buffers.mapTo(HashSet()) { it.path } else emptySet()

        val location = ripgrepFailure?.let(RipgrepLocation::Unavailable) ?: locateRipgrep()
        if (location is RipgrepLocation.Found) {
            val overlay = searchBuffers(buffers, pattern, root, start, request, settings, applyBuiltIns = false)
            val remaining = settings.maxResults - overlay.matchCount
            var hasStarted = false
            try {
                val backend = if (remaining > 0) {
                    RipgrepSearchBackend(location.executable, settings).search(request, root, start, skipPaths, remaining)
                } else {
                    null
                }
                val events = backend?.reportFailures() ?: flowOf(capReached())
                events.collect { event ->
                    if (!hasStarted) {
                        hasStarted = true
                        emit(WorkspaceSearchEvent.Started(SearchBackend.RIPGREP))
                        overlay.files.forEach { emit(it) }
                    }
                    emit(overlay.combine(event, openBuffersSkipped = pattern == null && buffers.isNotEmpty()))
                }
            } catch (e: RipgrepUnavailableException) {
                check(!hasStarted) { "ripgrep failed after it produced results" }
                ripgrepFailure = e.message
                runFallback(e.message ?: "ripgrep could not run", pattern, patternError, buffers, skipPaths, root, start, request, settings)
            }
        } else {
            runFallback((location as RipgrepLocation.Unavailable).reason, pattern, patternError, buffers, skipPaths, root, start, request, settings)
        }
    }

    private suspend fun FlowCollector<WorkspaceSearchEvent>.runFallback(
        reason: String,
        pattern: Pattern?,
        patternError: PatternSyntaxException?,
        buffers: List<OpenBufferSnapshot>,
        skipPaths: Set<Path>,
        root: Path,
        start: Path,
        request: WorkspaceSearchRequest,
        settings: WorkspaceSearchSettings,
    ) {
        if (!hasLoggedFallback) {
            hasLoggedFallback = true
            log.warn("Find in Files is using basic search: {}", reason)
        }
        if (pattern == null) {
            val detail = patternError?.description ?: "invalid pattern"
            emit(
                WorkspaceSearchEvent.Failed(
                    WorkspaceSearchFailure.INVALID_PATTERN,
                    "Basic search mode uses Java regular expressions, which cannot read this pattern: $detail",
                    patternError,
                ),
            )
            return
        }
        emit(WorkspaceSearchEvent.Started(SearchBackend.JVM_FALLBACK, reason))
        val overlay = searchBuffers(buffers, pattern, root, start, request, settings, applyBuiltIns = true)
        overlay.files.forEach { emit(it) }
        val remaining = settings.maxResults - overlay.matchCount
        if (remaining <= 0) {
            emit(overlay.combine(capReached(), openBuffersSkipped = false))
            return
        }
        val filter = pathFilter(root, start, request, settings, applyBuiltIns = true)
        JvmWorkspaceSearchBackend(settings).search(pattern, filter, skipPaths, remaining)
            .reportFailures()
            .collect { emit(overlay.combine(it, openBuffersSkipped = false)) }
    }

    private class OverlayResult(
        val files: List<WorkspaceSearchEvent.FileMatches>,
        val filesScanned: Long,
        val matchCount: Int,
        val isTruncated: Boolean,
        val regexTimeouts: Int,
    ) {
        fun combine(event: WorkspaceSearchEvent, openBuffersSkipped: Boolean): WorkspaceSearchEvent = when (event) {
            is WorkspaceSearchEvent.Completed -> event.copy(
                filesScanned = event.filesScanned + filesScanned,
                matchCount = event.matchCount + matchCount,
                isTruncated = event.isTruncated || isTruncated,
                regexTimeouts = event.regexTimeouts + regexTimeouts,
                areOpenBuffersSkipped = openBuffersSkipped,
            )

            is WorkspaceSearchEvent.Progress -> event.copy(filesScanned = event.filesScanned + filesScanned)

            is WorkspaceSearchEvent.Started,
            is WorkspaceSearchEvent.FileMatches,
            is WorkspaceSearchEvent.Failed,
            -> event
        }
    }

    private suspend fun searchBuffers(
        buffers: List<OpenBufferSnapshot>,
        pattern: Pattern?,
        root: Path,
        start: Path,
        request: WorkspaceSearchRequest,
        settings: WorkspaceSearchSettings,
        applyBuiltIns: Boolean,
    ): OverlayResult {
        if (pattern == null || buffers.isEmpty()) return OverlayResult(emptyList(), 0, 0, false, 0)
        val context = currentCoroutineContext()
        val filter = pathFilter(root, start, request, settings, applyBuiltIns)
        val files = mutableListOf<WorkspaceSearchEvent.FileMatches>()
        var scanned = 0L
        var count = 0
        var isTruncated = false
        var timeouts = 0
        for (buffer in buffers) {
            if (!filter.admitsFile(buffer.path)) continue
            val remaining = settings.maxResults - count
            if (remaining <= 0) {
                isTruncated = true
                break
            }
            val result = scanText(
                text = buffer.text,
                pattern = pattern,
                maxMatches = minOf(settings.maxMatchesPerFile, remaining),
                timeoutNanos = TimeUnit.MILLISECONDS.toNanos(settings.regexTimeoutMillisPerFile),
                isCancelled = { !context.isActive },
            )
            scanned++
            if (result.hasTimedOut) {
                timeouts++
                isTruncated = true
            }
            if (result.hasOverflow) isTruncated = true
            if (result.matches.isNotEmpty()) {
                count += result.matches.size
                files += WorkspaceSearchEvent.FileMatches(buffer.path, result.matches, isFromOpenBuffer = true)
            }
        }
        return OverlayResult(files, scanned, count, isTruncated, timeouts)
    }

    private fun pathFilter(
        root: Path,
        start: Path,
        request: WorkspaceSearchRequest,
        settings: WorkspaceSearchSettings,
        applyBuiltIns: Boolean,
    ) = WorkspacePathFilter(
        root = root,
        start = start,
        globs = WorkspaceGlobs(root, request.includeGlobs, request.excludeGlobs + settings.extraExcludeGlobs),
        shouldApplyBuiltInIgnoredDirectories = applyBuiltIns,
    )

    private fun capReached() = WorkspaceSearchEvent.Completed(filesScanned = 0, matchCount = 0, isTruncated = true)

    /** Turns an unexpected backend error into [WorkspaceSearchEvent.Failed]; ripgrep's unavailability passes through. */
    private fun Flow<WorkspaceSearchEvent>.reportFailures(): Flow<WorkspaceSearchEvent> = catch { e ->
        if (e is RipgrepUnavailableException) throw e
        log.warn("Find in Files failed", e)
        emit(WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.ERROR, e.message ?: "Search failed", e))
    }

    companion object {
        /** The app-wide searcher; it remembers when ripgrep cannot run. */
        val shared: DefaultWorkspaceSearcher by lazy { DefaultWorkspaceSearcher() }
    }
}
