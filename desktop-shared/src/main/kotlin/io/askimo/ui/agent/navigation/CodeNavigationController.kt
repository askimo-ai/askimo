/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import io.askimo.core.language.CodeLanguage
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.navigation.CodeLocation
import io.askimo.core.navigation.CodeLocationKind
import io.askimo.core.navigation.CodeNavigationService
import io.askimo.core.navigation.DefinitionResult
import io.askimo.core.navigation.NavigationRequest
import io.askimo.core.navigation.UsageEvent
import io.askimo.core.navigation.UsageScope
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.ui.agent.search.WorkspaceSearchBuffer
import io.askimo.ui.agent.search.WorkspaceSearchFileResult
import io.askimo.ui.agent.search.openDocumentBuffers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Path

private val log = currentFileLogger()

/** How often streamed usages are pushed to the UI while a search runs. */
private const val USAGES_FLUSH_INTERVAL_MILLIS = 100L

/** Definition lookups kept for hover previews and the Go to Definition that follows them. */
private const val DEFINITION_CACHE_SIZE = 32

/** How long a definition lookup is reused; catches files changed on disk by the agent or git. */
internal const val DEFINITION_CACHE_TTL_MILLIS = 30_000L

/**
 * Where the editor asks to navigate from: the caret [offset] in [text], the editor's copy of
 * [path]. [anchorInWindow] is the caret's position in the window, for the definition chooser.
 */
internal data class AgentEditorNavigationTarget(
    val path: String,
    val text: String,
    val offset: Int,
    val anchorInWindow: IntOffset? = null,
)

/** What the editor asks for at the caret: from a shortcut, the context menu, a ⌘/Ctrl-click, or the menu bar. */
internal enum class AgentEditorNavigationAction { GO_TO_DEFINITION, FIND_USAGES }

/** A navigation command from the menu bar for the active editor; [id] lets a repeated command through. */
internal data class AgentEditorNavigationCommand(
    val id: Long,
    val action: AgentEditorNavigationAction,
)

internal enum class UsagesStatus { SEARCHING, COMPLETED, STOPPED, FAILED, UNAVAILABLE }

/** Why Find Usages ran instead of Go to Definition. */
internal sealed interface CodeNavigationNotice {
    val symbol: String

    data class NoDeclaration(override val symbol: String) : CodeNavigationNotice

    data class DefinitionFailed(override val symbol: String, val message: String) : CodeNavigationNotice
}

/** What Go to Definition would find for the hovered symbol, for the ⌘/Ctrl-hover tooltip. */
internal sealed interface DefinitionPreview {
    data object Searching : DefinitionPreview

    /** Declarations, best first; [relativePath] is the first one's path in the workspace. */
    data class Found(val locations: List<CodeLocation>, val relativePath: String) : DefinitionPreview

    /** No declaration, so a click shows usages. */
    data object None : DefinitionPreview

    /** Nothing reliable to show: the lookup failed, no provider could answer, or the symbol is its own declaration. */
    data object Unknown : DefinitionPreview
}

/** Go to Definition found several candidates; the user picks one near [anchorInWindow]. */
internal data class DefinitionChooser(
    val symbol: String,
    val candidates: List<CodeLocation>,
    val anchorInWindow: IntOffset?,
)

/**
 * Go to Definition and Find Usages for one workspace. All requests go through [service], which
 * picks the navigation provider, so the UI doesn't depend on how symbols are resolved. Runs on
 * [scope], which should be the composition's scope.
 */
@Stable
internal class CodeNavigationController(
    workspaceRoot: File,
    private val scope: CoroutineScope,
    private val service: CodeNavigationService = CodeNavigationService.shared,
    private val openBuffers: (Path) -> List<WorkspaceSearchBuffer> = ::openDocumentBuffers,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val root: Path = workspaceRoot.toPath().toAbsolutePath().normalize()

    var isUsagesVisible by mutableStateOf(false)
        private set

    /** The last Find Usages; null until the first one, and after [closeUsages]. */
    var usagesRequest by mutableStateOf<NavigationRequest?>(null)
        private set
    var usageScope by mutableStateOf(UsageScope.FAMILY)
        private set
    var status by mutableStateOf(UsagesStatus.COMPLETED)
        private set

    /** False when the results are text matches that may include other symbols with the same name. */
    var isExact by mutableStateOf(false)
        private set
    var results by mutableStateOf(emptyList<WorkspaceSearchFileResult>())
        private set

    /** Match ids of declarations, by file path. */
    var declarations by mutableStateOf(emptyMap<String, Set<String>>())
        private set
    var usageCount by mutableIntStateOf(0)
        private set
    var isTruncated by mutableStateOf(false)
        private set
    var warnings by mutableStateOf(emptyList<String>())
        private set
    var failureMessage by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<CodeNavigationNotice?>(null)
        private set
    var collapsedPaths by mutableStateOf(emptySet<String>())
        private set

    /** Files whose text no longer matches a usage that was opened. */
    var stalePaths by mutableStateOf(emptySet<String>())
        private set
    var chooser by mutableStateOf<DefinitionChooser?>(null)
        private set

    /** True while Go to Definition looks up candidates. */
    var isResolvingDefinition by mutableStateOf(false)
        private set

    /** Incremented when a Find Usages starts, to scroll the results back to the top. */
    var searchCount by mutableIntStateOf(0)
        private set

    /** Key of the result row last opened or toggled, shown as selected. */
    var selectedRowKey by mutableStateOf<String?>(null)

    /** Kept here so the scroll position survives switching panel modes. */
    val listState = LazyListState()

    val hasUsages: Boolean get() = usagesRequest != null

    private var usagesJob: Job? = null
    private var definitionJob: Job? = null
    private var generation = 0
    private var definitionGeneration = 0

    // Least recently used first. Touched only on the UI thread.
    private val definitionLookups = object : LinkedHashMap<DefinitionKey, DefinitionLookup>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DefinitionKey, DefinitionLookup>): Boolean = size > DEFINITION_CACHE_SIZE
    }

    fun isDeclaration(path: String, match: SearchMatch): Boolean = declarations[path]?.contains(match.id) == true

    /** Shows the usages of the symbol at the caret; false when the caret is not on a symbol. */
    fun findUsages(target: AgentEditorNavigationTarget): Boolean {
        val request = request(target) ?: return false
        cancelDefinition()
        startUsages(request, notice = null)
        return true
    }

    /**
     * Goes to the declaration of the symbol at the caret: [onOpen] for a single candidate, a
     * chooser for several, and Find Usages when there is none or the caret is on the declaration.
     * Returns false when the caret is not on a symbol.
     */
    fun goToDefinition(target: AgentEditorNavigationTarget, onOpen: (CodeLocation) -> Unit): Boolean {
        val request = request(target) ?: return false
        cancelDefinition()
        val current = ++definitionGeneration
        isResolvingDefinition = true
        // Undispatched, so it joins a hover preview's lookup before the hover ends and cancels it.
        definitionJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = definitions(request)
            if (current == definitionGeneration) {
                isResolvingDefinition = false
                val symbol = request.symbol.name
                when (result) {
                    is DefinitionResult.Found -> when {
                        result.locations.isEmpty() -> startUsages(request, CodeNavigationNotice.NoDeclaration(symbol))

                        // On the declaration itself, show where it is used.
                        result.locations.any { it.isAt(request) } -> startUsages(request, notice = null)

                        result.locations.size == 1 -> onOpen(result.locations.single())

                        else -> chooser = DefinitionChooser(symbol, result.locations, target.anchorInWindow)
                    }

                    DefinitionResult.None,
                    is DefinitionResult.Unavailable,
                    -> startUsages(request, CodeNavigationNotice.NoDeclaration(symbol))

                    is DefinitionResult.Failed -> startUsages(request, CodeNavigationNotice.DefinitionFailed(symbol, result.message))
                }
            }
        }
        return true
    }

    /**
     * What Go to Definition would do for the symbol at [target], for the hover tooltip. The lookup
     * is shared with a Go to Definition on the same symbol, and is cancelled when nobody waits
     * for it any more, e.g. when the pointer moves to another symbol.
     */
    suspend fun previewDefinition(target: AgentEditorNavigationTarget): DefinitionPreview {
        val request = request(target) ?: return DefinitionPreview.Unknown
        return when (val result = definitions(request)) {
            is DefinitionResult.Found -> when {
                result.locations.isEmpty() -> DefinitionPreview.None
                result.locations.any { it.isAt(request) } -> DefinitionPreview.Unknown
                else -> DefinitionPreview.Found(result.locations, relativePath(result.locations.first().file))
            }

            DefinitionResult.None -> DefinitionPreview.None

            is DefinitionResult.Unavailable, is DefinitionResult.Failed -> DefinitionPreview.Unknown
        }
    }

    fun dismissChooser() {
        chooser = null
    }

    /** Shows the last usages again, as when switching back to the Usages tab. */
    fun showUsages() {
        if (hasUsages) isUsagesVisible = true
    }

    fun hideUsages() {
        isUsagesVisible = false
    }

    /** Hides the Usages tab and forgets its results. */
    fun closeUsages() {
        stop()
        generation++
        isUsagesVisible = false
        usagesRequest = null
        results = emptyList()
        declarations = emptyMap()
        usageCount = 0
        notice = null
    }

    fun changeScope(scope: UsageScope) {
        if (usageScope == scope) return
        usageScope = scope
        refresh()
    }

    fun refresh() {
        val request = usagesRequest ?: return
        startUsages(request.withCurrentBuffers(), notice)
    }

    fun stop() {
        if (status != UsagesStatus.SEARCHING) return
        generation++
        usagesJob?.cancel()
        status = UsagesStatus.STOPPED
    }

    fun dismissNotice() {
        notice = null
    }

    /** Marks [path] as changed since the search, after one of its usages could not be revealed. */
    fun markStale(path: String) {
        val normalized = Path.of(path).toAbsolutePath().normalize().toString()
        if (results.any { it.path == normalized }) stalePaths = stalePaths + normalized
    }

    fun toggleCollapsed(path: String) {
        collapsedPaths = if (path in collapsedPaths) collapsedPaths - path else collapsedPaths + path
    }

    fun collapseAll() {
        collapsedPaths = results.mapTo(HashSet()) { it.path }
    }

    fun expandAll() {
        collapsedPaths = emptySet()
    }

    /** Stops all work; called when the view no longer shows this workspace. */
    fun dispose() {
        generation++
        definitionGeneration++
        usagesJob?.cancel()
        definitionJob?.cancel()
        definitionLookups.values.forEach { it.deferred.cancel() }
        definitionLookups.clear()
    }

    private fun request(target: AgentEditorNavigationTarget): NavigationRequest? {
        val file = Path.of(target.path).toAbsolutePath().normalize()
        return service.request(root, file, target.text, target.offset, snapshots())
    }

    private fun snapshots(): List<OpenBufferSnapshot> = openBuffers(root).map { OpenBufferSnapshot(Path.of(it.path), it.text) }

    /** The request with the open documents as they are now; the symbol stays the same. */
    private fun NavigationRequest.withCurrentBuffers(): NavigationRequest {
        val buffers = snapshots()
        val current = buffers.firstOrNull { it.path.toAbsolutePath().normalize() == file }?.text
        return copy(text = current ?: text, openBuffers = buffers)
    }

    /**
     * The definitions for [request], from a fresh cached lookup when there is one. Lookups run on
     * [scope] so callers can share them; the last caller to stop waiting cancels an unfinished one.
     */
    private suspend fun definitions(request: NavigationRequest): DefinitionResult {
        val key = DefinitionKey(request)
        val lookup = definitionLookups[key]?.takeIf { it.isReusable(clock()) } ?: DefinitionLookup().also { lookup ->
            lookup.deferred = scope.async {
                val result = try {
                    service.findDefinitions(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn("Go to Definition failed", e)
                    DefinitionResult.Failed(e.message ?: e.javaClass.simpleName, e)
                }
                lookup.result = result
                lookup.completedAt = clock()
                result
            }
            definitionLookups[key] = lookup
        }
        lookup.waiters++
        try {
            return lookup.deferred.await()
        } finally {
            lookup.waiters--
            if (lookup.waiters == 0 && lookup.result == null) {
                lookup.deferred.cancel()
                definitionLookups.remove(key, lookup)
            }
        }
    }

    private fun cancelDefinition() {
        definitionGeneration++
        definitionJob?.cancel()
        isResolvingDefinition = false
        chooser = null
    }

    private fun startUsages(request: NavigationRequest, notice: CodeNavigationNotice?) {
        usagesJob?.cancel()
        val current = ++generation
        searchCount++
        usagesRequest = request
        this.notice = notice
        isUsagesVisible = true
        isExact = false
        results = emptyList()
        declarations = emptyMap()
        usageCount = 0
        isTruncated = false
        warnings = emptyList()
        failureMessage = null
        collapsedPaths = emptySet()
        stalePaths = emptySet()
        selectedRowKey = null
        status = UsagesStatus.SEARCHING
        usagesJob = scope.launch { collectUsages(current, request) }
    }

    private suspend fun collectUsages(current: Int, request: NavigationRequest) {
        val found = HashMap<String, Pair<WorkspaceSearchFileResult, Set<String>>>()
        var isDirty = false

        fun flush() {
            if (current != generation || !isDirty) return
            val ordered = found.values.sortedWith(resultOrder(request.file.toString()))
            results = ordered.map { it.first }
            declarations = ordered.associate { it.first.path to it.second }
            usageCount = ordered.sumOf { it.first.matches.size }
            isDirty = false
        }

        val ticker = scope.launch {
            while (true) {
                delay(USAGES_FLUSH_INTERVAL_MILLIS)
                flush()
            }
        }
        try {
            service.findUsages(request, usageScope).collect { event ->
                if (current == generation) {
                    when (event) {
                        is UsageEvent.Started -> isExact = event.isExact

                        is UsageEvent.FileUsages -> {
                            val file = event.file.toAbsolutePath().normalize()
                            val result = WorkspaceSearchFileResult(
                                path = file.toString(),
                                relativePath = relativePath(file),
                                matches = event.locations.map { it.match },
                                isFromOpenBuffer = event.isFromOpenBuffer,
                            )
                            val declarationIds = event.locations
                                .filter { it.kind == CodeLocationKind.DECLARATION }
                                .mapTo(HashSet()) { it.match.id }
                            found[result.path] = result to declarationIds
                            isDirty = true
                        }

                        is UsageEvent.Completed -> {
                            flush()
                            isTruncated = event.isTruncated
                            warnings = event.warnings
                            status = UsagesStatus.COMPLETED
                        }

                        is UsageEvent.Unavailable -> {
                            failureMessage = event.reason
                            status = UsagesStatus.UNAVAILABLE
                        }

                        is UsageEvent.Failed -> {
                            flush()
                            failureMessage = event.message
                            status = UsagesStatus.FAILED
                        }
                    }
                }
            }
            if (current == generation && status == UsagesStatus.SEARCHING) {
                flush()
                status = UsagesStatus.COMPLETED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Find Usages failed", e)
            if (current == generation) {
                failureMessage = e.message ?: e.javaClass.simpleName
                status = UsagesStatus.FAILED
            }
        } finally {
            ticker.cancel()
        }
    }

    private fun relativePath(file: Path): String = if (file.startsWith(root)) root.relativize(file).joinToString("/") else file.toString()

    /**
     * What a definition lookup depends on: the symbol, where it is (the ranking prefers nearby
     * lines), and the open documents, so any unsaved edit starts a new lookup.
     */
    private data class DefinitionKey(
        val root: Path,
        val file: Path,
        val line: Int,
        val symbol: String,
        val isMemberAccess: Boolean,
        val language: CodeLanguage?,
        val buffersHash: Int,
    ) {
        constructor(request: NavigationRequest) : this(
            root = request.root,
            file = request.file,
            line = request.line,
            symbol = request.symbol.name,
            isMemberAccess = request.symbol.isMemberAccess,
            language = request.language,
            // Order-independent, so the same documents listed in another order still match.
            buffersHash = request.openBuffers.fold(request.text.hashCode()) { hash, buffer ->
                hash + (31 * buffer.path.hashCode() xor buffer.text.hashCode())
            },
        )
    }

    private class DefinitionLookup {
        lateinit var deferred: Deferred<DefinitionResult>
        var waiters = 0

        /** Set when the lookup finishes. */
        var result: DefinitionResult? = null
        var completedAt = 0L

        /** Still running, or finished with an answer that is recent enough; failures are retried. */
        fun isReusable(now: Long): Boolean = when (result) {
            null -> deferred.isActive
            is DefinitionResult.Found, DefinitionResult.None -> now - completedAt <= DEFINITION_CACHE_TTL_MILLIS
            is DefinitionResult.Unavailable, is DefinitionResult.Failed -> false
        }
    }

    private companion object {
        /** The caret's file first, then by path, ignoring case. */
        fun resultOrder(currentPath: String) = compareBy<Pair<WorkspaceSearchFileResult, Set<String>>> { it.first.path != currentPath }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.first.relativePath }
            .thenBy { it.first.relativePath }
    }
}
