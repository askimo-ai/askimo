/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.state

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.search.workspace.DefaultWorkspaceSearcher
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.SearchBackend
import io.askimo.core.search.workspace.SearchMode
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchFailure
import io.askimo.core.search.workspace.WorkspaceSearchPatterns
import io.askimo.core.search.workspace.WorkspaceSearchRequest
import io.askimo.core.search.workspace.WorkspaceSearcher
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.state.WorkspaceSearchBuffer
import io.askimo.ui.agent.common.state.openDocumentBuffers
import io.askimo.ui.agent.search.action.WorkspaceReplaceFilePreview
import io.askimo.ui.agent.search.action.WorkspaceReplaceSpec
import io.askimo.ui.agent.search.action.WorkspaceReplaceTransaction
import io.askimo.ui.agent.search.action.WorkspaceReplacer
import io.askimo.ui.agent.search.model.WorkspaceReplaceBlocker
import io.askimo.ui.agent.search.model.WorkspaceReplaceDiff
import io.askimo.ui.agent.search.model.WorkspaceReplaceIssue
import io.askimo.ui.agent.search.model.WorkspaceReplaceNotice
import io.askimo.ui.agent.search.model.WorkspaceReplacePreviewStatus
import io.askimo.ui.agent.search.model.WorkspaceSearchForm
import io.askimo.ui.agent.search.model.WorkspaceSearchGlobs
import io.askimo.ui.agent.search.model.WorkspaceSearchStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Path
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.PatternSyntaxException

private val log = currentFileLogger()

/** How often streamed results are pushed to the UI while a search runs. */
private const val RESULT_FLUSH_INTERVAL_MILLIS = 100L

internal object WorkspaceSearchForms {
    private val forms = ConcurrentHashMap<String, WorkspaceSearchForm>()

    fun get(workspaceRoot: Path): WorkspaceSearchForm = forms[workspaceRoot.toString()] ?: WorkspaceSearchForm()

    fun set(workspaceRoot: Path, form: WorkspaceSearchForm) {
        forms[workspaceRoot.toString()] = form
    }
}

/** The last Replace All of each workspace, kept for Undo Replace for the app session. */
internal object WorkspaceReplaceTransactions {
    private val transactions = ConcurrentHashMap<String, WorkspaceReplaceTransaction>()

    fun get(workspaceRoot: Path): WorkspaceReplaceTransaction? = transactions[workspaceRoot.toString()]

    fun set(workspaceRoot: Path, transaction: WorkspaceReplaceTransaction) {
        transactions[workspaceRoot.toString()] = transaction
    }

    fun remove(workspaceRoot: Path, transaction: WorkspaceReplaceTransaction) {
        transactions.remove(workspaceRoot.toString(), transaction)
    }
}

/**
 * State and actions of the workspace Search panel. Runs searches on [scope], which should be
 * the composition's scope so a search stops when the view goes away.
 */
@Stable
internal class WorkspaceSearchController(
    workspaceRoot: File,
    private val scope: CoroutineScope,
    private val searcher: WorkspaceSearcher = DefaultWorkspaceSearcher.shared,
    private val openBuffers: (Path) -> List<WorkspaceSearchBuffer> = ::openDocumentBuffers,
    private val debounceMillis: () -> Long = { AppConfig.workspaceSearch.debounceMillis.toLong() },
    private val replacer: WorkspaceReplacer = WorkspaceReplacer(EditorReplaceDocuments),
    private val history: WorkspaceSearchHistory,
) {
    val root: Path = workspaceRoot.toPath().toAbsolutePath().normalize()
    private val initial = WorkspaceSearchForms.get(root)

    var searchHistory by mutableStateOf(history.load())
        private set

    var isVisible by mutableStateOf(initial.isVisible)
        private set

    /** The query field's text and selection; the panel reports the user's edits through [onQueryChange]. */
    val queryField = TextFieldState(initial.query)
    val query: String get() = queryField.text.toString()

    /** The query last persisted and searched for, so that [onQueryChange] ignores edits that keep the text. */
    private var lastQuery = initial.query
    var isCaseSensitive by mutableStateOf(initial.isCaseSensitive)
        private set
    var isWholeWord by mutableStateOf(initial.isWholeWord)
        private set
    var isRegex by mutableStateOf(initial.isRegex)
        private set
    var includeText by mutableStateOf(initial.includeText)
        private set
    var excludeText by mutableStateOf(initial.excludeText)
        private set
    var isDetailsVisible by mutableStateOf(initial.isDetailsVisible)
        private set

    /** Shows the replacement field, file checkboxes, and replace previews. */
    var isReplaceMode by mutableStateOf(initial.isReplaceMode)
        private set
    var replacementText by mutableStateOf(initial.replacement)
        private set

    /** Folder the search is limited to, or null for the whole workspace. */
    var scopeFolder by mutableStateOf(initial.scopePath?.let(Path::of)?.takeIf { it.startsWith(root) && it != root })
        private set

    var status by mutableStateOf(WorkspaceSearchStatus.IDLE)
        private set
    var backend by mutableStateOf<SearchBackend?>(null)
        private set
    var fallbackReason by mutableStateOf<String?>(null)
        private set
    var results by mutableStateOf(emptyList<WorkspaceSearchFileResult>())
        private set
    var matchCount by mutableIntStateOf(0)
        private set
    var filesScanned by mutableLongStateOf(0L)
        private set
    var completion by mutableStateOf<WorkspaceSearchEvent.Completed?>(null)
        private set
    var failure by mutableStateOf<WorkspaceSearchEvent.Failed?>(null)
        private set
    var collapsedPaths by mutableStateOf(emptySet<String>())
        private set

    /** Open documents edited after the search read them; their results may be out of date. */
    var stalePaths by mutableStateOf(emptySet<String>())
        private set

    /** Result files the user unchecked; Replace All leaves them alone. Reset by each search. */
    var excludedPaths by mutableStateOf(emptySet<String>())
        private set
    var previewStatus by mutableStateOf(WorkspaceReplacePreviewStatus.NONE)
        private set
    var previews by mutableStateOf(emptyMap<String, WorkspaceReplaceFilePreview>())
        private set

    /** Files the last Replace All could not change, with the reason. */
    var replaceIssues by mutableStateOf(emptyMap<String, WorkspaceReplaceIssue>())
        private set

    /** True while Replace All or Undo Replace runs. */
    var isReplacing by mutableStateOf(false)
        private set
    var replaceNotice by mutableStateOf<WorkspaceReplaceNotice?>(null)
        private set
    var undoTransaction by mutableStateOf(WorkspaceReplaceTransactions.get(root))
        private set
    var diff by mutableStateOf<WorkspaceReplaceDiff?>(null)
        private set

    /** Incremented to move focus to the query field. */
    var focusRequestKey by mutableIntStateOf(0)
        private set

    /** The last [focusRequestKey] the panel acted on, so re-showing the panel doesn't steal focus. */
    var handledFocusRequestKey = 0

    /** Incremented when a search starts, to scroll the results back to the top. */
    var searchCount by mutableIntStateOf(0)
        private set

    /** Key of the result row last opened or toggled, shown as selected. */
    var selectedRowKey by mutableStateOf<String?>(null)

    /** Kept here so the scroll position survives switching to Files and back. */
    val listState = LazyListState()

    private var debounceJob: Job? = null
    private var searchJob: Job? = null
    private var stalenessJob: Job? = null
    private var previewJob: Job? = null
    private var previewDebounceJob: Job? = null
    private var diffJob: Job? = null
    private var searchGeneration = 0

    /** The request behind [results]; Replace uses its pattern even if the query was edited since. */
    private var searchedRequest: WorkspaceSearchRequest? = null

    /** True when an unchanged result file's matches may be out of date. */
    val hasStaleResults: Boolean get() = stalePaths.isNotEmpty() && results.any { it.path in stalePaths }

    /** Why Replace All can't run, or null when it can. */
    val replaceBlocker: WorkspaceReplaceBlocker?
        get() = when {
            isReplacing -> WorkspaceReplaceBlocker.BUSY
            status == WorkspaceSearchStatus.SEARCHING -> WorkspaceReplaceBlocker.SEARCHING
            status != WorkspaceSearchStatus.COMPLETED || results.isEmpty() -> WorkspaceReplaceBlocker.NO_RESULTS
            completion?.isTruncated == true -> WorkspaceReplaceBlocker.TRUNCATED
            previewStatus == WorkspaceReplacePreviewStatus.INVALID_PATTERN -> WorkspaceReplaceBlocker.INVALID_PATTERN
            previewStatus != WorkspaceReplacePreviewStatus.READY -> WorkspaceReplaceBlocker.PREPARING
            replaceTargets().isEmpty() -> WorkspaceReplaceBlocker.NOTHING_SELECTED
            else -> null
        }

    /** Why [path] can't be replaced, from the preview or the last Replace All. */
    fun replaceIssue(path: String): WorkspaceReplaceIssue? = replaceIssues[path] ?: previews[path]?.issue

    /** The text that replaces match [index] of [result], or null until the preview has rendered it. */
    fun replacementFor(result: WorkspaceSearchFileResult, index: Int): String? = if (isRegex && '$' in replacementText) {
        previews[result.path]?.run { replacements.getOrNull(index) }
    } else {
        replacementText
    }

    /**
     * Shows the panel and focuses the query. A single-line [prefill] (the editor selection)
     * replaces the query and searches; otherwise the previous query is kept and selected.
     * [replace] turns on replace mode; otherwise replace mode stays as it was.
     */
    fun show(prefill: String? = null, replace: Boolean = false) {
        updateVisibility(true)
        if (replace && !isReplaceMode) {
            isReplaceMode = true
            persist()
            preparePreview()
        }
        val text = prefill?.takeIf { it.isNotBlank() && '\n' !in it && '\r' !in it }
        if (text != null) {
            setQuerySelected(text)
            persist()
            searchNow()
        } else {
            queryField.edit { selection = TextRange(0, length) }
            ensureSearched()
        }
        focusRequestKey++
    }

    fun hide() = updateVisibility(false)

    /** Shows the panel limited to [folder]; the workspace root means no limit. */
    fun findInFolder(folder: File) {
        val path = folder.toPath().toAbsolutePath().normalize()
        scopeFolder = path.takeIf { it.startsWith(root) && it != root }
        updateVisibility(true)
        queryField.edit { selection = TextRange(0, length) }
        persist()
        searchNow()
        focusRequestKey++
    }

    fun clearScope() {
        if (scopeFolder == null) return
        scopeFolder = null
        persist()
        searchNow()
    }

    /** Runs the remembered query once when the panel is first shown for this workspace. */
    fun ensureSearched() {
        if (status == WorkspaceSearchStatus.IDLE && query.isNotEmpty()) searchNow()
    }

    fun onQueryChange(text: String) {
        if (query != text) replaceQuery(text, isSelected = false)
        if (text == lastQuery) return
        lastQuery = text
        persist()
        scheduleSearch()
    }

    fun refreshSearchHistory() {
        searchHistory = history.load()
    }

    fun selectSearchHistory(text: String) {
        setQuerySelected(text)
        persist()
        searchNow()
    }

    fun clearSearchHistory() {
        history.clear()
        searchHistory = emptyList()
    }

    private fun setQuerySelected(text: String) {
        replaceQuery(text, isSelected = true)
        lastQuery = text
    }

    /** Uses [TextFieldState.edit] only: the state layer may not import the text field extensions such as `clearText`. */
    private fun replaceQuery(text: String, isSelected: Boolean) {
        queryField.edit {
            replace(0, length, text)
            selection = if (isSelected) TextRange(0, length) else TextRange(length)
        }
    }

    fun onIncludeChange(text: String) {
        if (text == includeText) return
        includeText = text
        persist()
        scheduleSearch()
    }

    fun onExcludeChange(text: String) {
        if (text == excludeText) return
        excludeText = text
        persist()
        scheduleSearch()
    }

    fun toggleCaseSensitive() {
        isCaseSensitive = !isCaseSensitive
        persist()
        searchNow()
    }

    fun toggleWholeWord() {
        isWholeWord = !isWholeWord
        persist()
        searchNow()
    }

    fun toggleRegex() {
        isRegex = !isRegex
        persist()
        searchNow()
    }

    fun toggleReplaceMode() {
        isReplaceMode = !isReplaceMode
        persist()
        if (isReplaceMode) {
            preparePreview()
        } else {
            previewJob?.cancel()
            previewDebounceJob?.cancel()
            previews = emptyMap()
            previewStatus = WorkspaceReplacePreviewStatus.NONE
            closeDiff()
        }
    }

    fun onReplacementChange(text: String) {
        if (text == replacementText) return
        // Only regex replacements with `$` references differ per match, so only they need a new preview.
        val shouldRenderPerMatch = isRegex && ('$' in text || '$' in replacementText)
        replacementText = text
        persist()
        if (shouldRenderPerMatch && previewStatus != WorkspaceReplacePreviewStatus.NONE) {
            previewDebounceJob?.cancel()
            previewDebounceJob = scope.launch {
                delay(debounceMillis())
                preparePreview()
            }
        }
        diff?.let { showDiff(it.result) }
    }

    /** Checks or unchecks [path] for Replace All. */
    fun toggleIncluded(path: String) {
        excludedPaths = if (path in excludedPaths) excludedPaths - path else excludedPaths + path
    }

    /** Replaces every match in the checked files, then removes the replaced files from the results. */
    fun replaceAll() {
        if (replaceBlocker != null) return
        val spec = replaceSpec() ?: return
        val targets = replaceTargets()
        val generation = searchGeneration
        isReplacing = true
        replaceNotice = null
        closeDiff()
        scope.launch {
            // Finish and keep the transaction even if the panel goes away, so Undo Replace covers every changed file.
            val outcome = withContext(NonCancellable) {
                replacer.apply(targets, spec).also { outcome ->
                    outcome.transaction?.let { WorkspaceReplaceTransactions.set(root, it) }
                }
            }
            undoTransaction = WorkspaceReplaceTransactions.get(root)
            if (generation == searchGeneration) {
                val replaced = outcome.replacedPaths.toSet()
                results = results.filterNot { it.path in replaced }
                matchCount -= outcome.replacedMatches
                previews = previews - replaced
                replaceIssues = replaceIssues + outcome.issues
            }
            replaceNotice = WorkspaceReplaceNotice.Replaced(outcome.replacedMatches, outcome.replacedPaths.size, outcome.issues)
            isReplacing = false
        }
    }

    /** Restores the files the last Replace All changed, skipping files changed since. */
    fun undoReplace() {
        val transaction = undoTransaction ?: return
        if (isReplacing) return
        isReplacing = true
        replaceNotice = null
        closeDiff()
        scope.launch {
            val outcome = withContext(NonCancellable) {
                replacer.undo(transaction).also { WorkspaceReplaceTransactions.remove(root, transaction) }
            }
            undoTransaction = WorkspaceReplaceTransactions.get(root)
            stalePaths = stalePaths + results.map { it.path }
            replaceNotice = WorkspaceReplaceNotice.Undone(outcome.restoredPaths.size, outcome.issues)
            isReplacing = false
        }
    }

    fun dismissReplaceNotice() {
        replaceNotice = null
    }

    /** Opens the side-by-side diff of what Replace would change in [result]'s file. */
    fun showDiff(result: WorkspaceSearchFileResult) {
        diffJob?.cancel()
        val spec = replaceSpec()
        if (spec == null) {
            diff = WorkspaceReplaceDiff(result, rows = null, isLoading = false)
            return
        }
        diff = WorkspaceReplaceDiff(result, rows = diff?.takeIf { it.result.path == result.path }?.rows, isLoading = true)
        diffJob = scope.launch {
            val rows = try {
                replacer.diff(result, spec)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Replace preview failed for {}", result.path, e)
                null
            }
            diff = WorkspaceReplaceDiff(result, rows, isLoading = false)
        }
    }

    fun closeDiff() {
        diffJob?.cancel()
        diff = null
    }

    fun toggleDetails() {
        isDetailsVisible = !isDetailsVisible
        persist()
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

    fun markStale(path: String) {
        stalePaths = stalePaths + path
    }

    /** Clears the query and the results. */
    fun clear() {
        replaceQuery("", isSelected = false)
        lastQuery = ""
        persist()
        searchNow()
        focusRequestKey++
    }

    fun stop() {
        debounceJob?.cancel()
        if (status != WorkspaceSearchStatus.SEARCHING) return
        searchGeneration++
        searchJob?.cancel()
        status = WorkspaceSearchStatus.STOPPED
    }

    fun searchNow() {
        debounceJob?.cancel()
        startSearch()
    }

    /** Stops all work; called when the view no longer shows this workspace. */
    fun dispose() {
        searchGeneration++
        debounceJob?.cancel()
        searchJob?.cancel()
        stalenessJob?.cancel()
        previewJob?.cancel()
        previewDebounceJob?.cancel()
        diffJob?.cancel()
    }

    private fun replaceTargets(): List<Pair<WorkspaceSearchFileResult, WorkspaceReplaceFilePreview>> = results.mapNotNull { result ->
        if (result.path in excludedPaths || result.path in replaceIssues) {
            null
        } else {
            previews[result.path]?.takeIf { it.issue == null }?.let { result to it }
        }
    }

    private fun replaceSpec(): WorkspaceReplaceSpec? {
        val request = searchedRequest ?: return null
        return try {
            WorkspaceReplaceSpec(WorkspaceSearchPatterns.compile(request), replacementText, request.mode)
        } catch (_: PatternSyntaxException) {
            null
        }
    }

    /** Reads the result files in the background to check them and render each replacement. */
    private fun preparePreview() {
        previewJob?.cancel()
        previewDebounceJob?.cancel()
        val isReady = isReplaceMode &&
            status == WorkspaceSearchStatus.COMPLETED &&
            results.isNotEmpty() &&
            completion?.isTruncated != true
        if (!isReady) {
            previews = emptyMap()
            previewStatus = WorkspaceReplacePreviewStatus.NONE
            return
        }
        val spec = replaceSpec()
        if (spec == null) {
            previews = emptyMap()
            previewStatus = WorkspaceReplacePreviewStatus.INVALID_PATTERN
            return
        }
        val generation = searchGeneration
        val files = results
        previewStatus = WorkspaceReplacePreviewStatus.PREPARING
        previewJob = scope.launch {
            val prepared = replacer.prepare(files, spec)
            if (generation == searchGeneration) {
                previews = prepared
                previewStatus = WorkspaceReplacePreviewStatus.READY
            }
        }
    }

    private fun scheduleSearch() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMillis())
            startSearch()
        }
    }

    private fun startSearch() {
        searchJob?.cancel()
        stalenessJob?.cancel()
        previewJob?.cancel()
        previewDebounceJob?.cancel()
        val generation = ++searchGeneration
        searchCount++
        collapsedPaths = emptySet()
        stalePaths = emptySet()
        selectedRowKey = null
        completion = null
        failure = null
        excludedPaths = emptySet()
        previews = emptyMap()
        previewStatus = WorkspaceReplacePreviewStatus.NONE
        replaceIssues = emptyMap()
        replaceNotice = null
        searchedRequest = null
        closeDiff()
        val text = query
        if (text.isEmpty()) {
            results = emptyList()
            matchCount = 0
            filesScanned = 0
            status = WorkspaceSearchStatus.IDLE
            return
        }
        searchHistory = history.record(text)
        val request = WorkspaceSearchRequest(
            root = root,
            query = text,
            mode = if (isRegex) SearchMode.REGEX else SearchMode.LITERAL,
            isCaseSensitive = isCaseSensitive,
            isWholeWord = isWholeWord,
            includeGlobs = WorkspaceSearchGlobs.includeGlobs(includeText),
            excludeGlobs = WorkspaceSearchGlobs.excludeGlobs(excludeText),
            scope = scopeFolder,
        )
        val buffers = openBuffers(root)
        searchedRequest = request
        status = WorkspaceSearchStatus.SEARCHING
        searchJob = scope.launch { collectResults(generation, request, buffers) }
        if (buffers.isNotEmpty()) {
            stalenessJob = scope.launch {
                buffers.forEach { buffer ->
                    launch {
                        buffer.textChanges.first { it != buffer.text }
                        if (generation == searchGeneration || status == WorkspaceSearchStatus.STOPPED) markStale(buffer.path)
                    }
                }
            }
        }
    }

    private suspend fun collectResults(
        generation: Int,
        request: WorkspaceSearchRequest,
        buffers: List<WorkspaceSearchBuffer>,
    ) {
        val found = TreeMap<String, WorkspaceSearchFileResult>(RESULT_ORDER)
        var foundMatches = 0
        var scanned = 0L
        var wasShownOnce = false
        var isDirty = false

        // The previous results stay on screen until the first flush, so typing doesn't flash an empty list.
        fun flush() {
            if (generation != searchGeneration) return
            if (isDirty || !wasShownOnce) {
                results = found.values.toList()
                matchCount = foundMatches
                wasShownOnce = true
                isDirty = false
            }
            filesScanned = scanned
        }

        val ticker = scope.launch {
            while (true) {
                delay(RESULT_FLUSH_INTERVAL_MILLIS)
                flush()
            }
        }
        try {
            searcher.search(request, buffers.map { OpenBufferSnapshot(Path.of(it.path), it.text) }).collect { event ->
                if (generation == searchGeneration) {
                    when (event) {
                        is WorkspaceSearchEvent.Started -> {
                            backend = event.backend
                            fallbackReason = event.fallbackReason
                        }

                        is WorkspaceSearchEvent.FileMatches -> {
                            val result = fileResult(event)
                            found.put(result.relativePath, result)?.let { foundMatches -= it.matches.size }
                            foundMatches += result.matches.size
                            isDirty = true
                        }

                        is WorkspaceSearchEvent.Progress -> scanned = event.filesScanned

                        is WorkspaceSearchEvent.Completed -> {
                            scanned = maxOf(scanned, event.filesScanned)
                            flush()
                            completion = event
                            status = WorkspaceSearchStatus.COMPLETED
                            preparePreview()
                        }

                        is WorkspaceSearchEvent.Failed -> {
                            found.clear()
                            foundMatches = 0
                            isDirty = true
                            flush()
                            failure = event
                            status = WorkspaceSearchStatus.FAILED
                        }
                    }
                }
            }
            if (generation == searchGeneration && status == WorkspaceSearchStatus.SEARCHING) {
                flush()
                status = WorkspaceSearchStatus.COMPLETED
                preparePreview()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Find in Files failed", e)
            if (generation == searchGeneration) {
                found.clear()
                foundMatches = 0
                isDirty = true
                flush()
                failure = WorkspaceSearchEvent.Failed(WorkspaceSearchFailure.ERROR, e.message ?: e.javaClass.simpleName, e)
                status = WorkspaceSearchStatus.FAILED
            }
        } finally {
            ticker.cancel()
        }
    }

    private fun fileResult(event: WorkspaceSearchEvent.FileMatches): WorkspaceSearchFileResult {
        val file = event.file.toAbsolutePath().normalize()
        return WorkspaceSearchFileResult(
            path = file.toString(),
            relativePath = root.relativize(file).joinToString("/"),
            matches = event.matches,
            isFromOpenBuffer = event.isFromOpenBuffer,
        )
    }

    private fun updateVisibility(visible: Boolean) {
        if (isVisible == visible) return
        isVisible = visible
        persist()
    }

    private fun persist() {
        WorkspaceSearchForms.set(
            root,
            WorkspaceSearchForm(
                isVisible = isVisible,
                query = query,
                isCaseSensitive = isCaseSensitive,
                isWholeWord = isWholeWord,
                isRegex = isRegex,
                includeText = includeText,
                excludeText = excludeText,
                isDetailsVisible = isDetailsVisible,
                scopePath = scopeFolder?.toString(),
                isReplaceMode = isReplaceMode,
                replacement = replacementText,
            ),
        )
    }

    private companion object {
        /** Folder by folder, ignoring case, so a folder's files stay together. */
        val RESULT_ORDER = Comparator<String> { a, b -> compareFolderByFolder(a, b) }

        private fun compareFolderByFolder(a: String, b: String): Int {
            val left = a.split('/')
            val right = b.split('/')
            for (i in 0 until minOf(left.size, right.size)) {
                val byName = left[i].compareTo(right[i], ignoreCase = true).takeIf { it != 0 } ?: left[i].compareTo(right[i])
                if (byName != 0) return byName
            }
            return left.size.compareTo(right.size)
        }
    }
}
