/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import io.askimo.core.config.EditorConfig
import io.askimo.core.language.CodeLanguage
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.navigation.CodeSymbols
import io.askimo.core.navigation.SymbolHint
import io.askimo.core.run.RunService
import io.askimo.core.run.RunTarget
import io.askimo.core.search.workspace.TextEdit
import io.askimo.core.search.workspace.WorkspaceReplaceEdits
import io.askimo.core.vcs.diff.LineDiff
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.ui.agent.common.model.lineStartOffsets
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.format.model.FormatResult
import io.askimo.ui.agent.format.model.ShownFormatFailure
import io.askimo.ui.agent.format.model.formatDocument
import io.askimo.ui.agent.format.model.mapSelectionThroughWhitespaceChange
import io.askimo.ui.agent.model.EditorFoldRegion
import io.askimo.ui.agent.model.EditorFoldingTransformation
import io.askimo.ui.agent.model.EditorHistoryEntry
import io.askimo.ui.agent.model.EditorHistoryStep
import io.askimo.ui.agent.model.EditorSearchResults
import io.askimo.ui.agent.model.appendSnapshot
import io.askimo.ui.agent.model.editorReplaceAllEdits
import io.askimo.ui.agent.model.findEditorSearchMatches
import io.askimo.ui.agent.model.foldEditImpact
import io.askimo.ui.agent.model.foldedRegionsContainingSelection
import io.askimo.ui.agent.model.mapOffsetThroughEdits
import io.askimo.ui.agent.model.recordEditsInHistory
import io.askimo.ui.agent.model.redoEditorHistory
import io.askimo.ui.agent.model.undoEditorHistory
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.agent.run.model.editorSelectionOf
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.keymap.KeyMapManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private val log = currentFileLogger()

/** What the editor's keyboard shortcuts act on; [handleEditorShortcut] decides which one runs. */
internal interface EditorShortcutTarget {
    val isSearchVisible: Boolean
    val isSearchFieldFocused: Boolean
    val isReplaceVisible: Boolean
    val isReplaceFieldFocused: Boolean
    val hasSearchMatches: Boolean
    var shouldSwallowTypedFormatKey: Boolean

    fun openSearch(replace: Boolean = false)

    fun closeSearch()

    fun navigateSearch(direction: Int)

    fun replaceCurrentMatch()

    fun navigate(action: AgentEditorNavigationAction): Boolean

    fun formatEditorText(): Boolean

    fun runAtCaret(): Boolean
}

/**
 * Runs the editor action for [shortcut], or for Enter in the find bar when [isEnter], and returns
 * whether the key was used. Code actions are skipped while a find bar field has focus.
 */
internal fun handleEditorShortcut(
    shortcut: KeyMapManager.AppShortcut?,
    isEnter: Boolean,
    isShiftPressed: Boolean,
    target: EditorShortcutTarget,
): Boolean {
    val isInCode = !target.isSearchFieldFocused && !target.isReplaceFieldFocused
    val canStepThroughMatches = target.isSearchVisible && target.hasSearchMatches
    return when {
        shortcut == KeyMapManager.AppShortcut.SEARCH_IN_CHAT || shortcut == KeyMapManager.AppShortcut.REPLACE_IN_EDITOR -> {
            target.openSearch(replace = shortcut == KeyMapManager.AppShortcut.REPLACE_IN_EDITOR)
            true
        }

        shortcut == KeyMapManager.AppShortcut.GO_TO_DEFINITION -> isInCode && target.navigate(AgentEditorNavigationAction.GO_TO_DEFINITION)

        shortcut == KeyMapManager.AppShortcut.FIND_USAGES -> isInCode && target.navigate(AgentEditorNavigationAction.FIND_USAGES)

        shortcut == KeyMapManager.AppShortcut.FORMAT_DOCUMENT -> {
            target.shouldSwallowTypedFormatKey = isInCode && target.formatEditorText()
            target.shouldSwallowTypedFormatKey
        }

        shortcut == KeyMapManager.AppShortcut.RUN_AT_CARET -> isInCode && target.runAtCaret()

        shortcut == KeyMapManager.AppShortcut.CLOSE_SEARCH -> {
            val isSearchVisible = target.isSearchVisible
            if (isSearchVisible) target.closeSearch()
            isSearchVisible
        }

        shortcut == KeyMapManager.AppShortcut.NEXT_SEARCH_RESULT || shortcut == KeyMapManager.AppShortcut.PREVIOUS_SEARCH_RESULT -> {
            if (canStepThroughMatches) target.navigateSearch(if (shortcut == KeyMapManager.AppShortcut.NEXT_SEARCH_RESULT) 1 else -1)
            canStepThroughMatches
        }

        else -> isEnter && target.isSearchVisible && handleSearchEnter(isShiftPressed, target)
    }
}

/** Enter steps through matches in the find field, and replaces the current match in the replace field. */
private fun handleSearchEnter(isShiftPressed: Boolean, target: EditorShortcutTarget): Boolean = when {
    target.isSearchFieldFocused -> {
        target.navigateSearch(if (isShiftPressed) -1 else 1)
        target.hasSearchMatches
    }

    target.isReplaceVisible && target.isReplaceFieldFocused -> {
        val hasMatch = target.hasSearchMatches
        target.replaceCurrentMatch()
        hasMatch
    }

    else -> false
}

/**
 * The code editor's behavior for one composition: editing, undo, folding, find and replace,
 * navigation and formatting. It is rebuilt on every composition from the remembered [state]
 * and the values derived from it, so callbacks captured by long-lived pointer handlers see
 * the same values the former local functions did.
 */
internal class AgentEditorController(
    val path: String,
    val state: AgentEditorState,
    private val session: AgentWorkspaceDocumentSession,
    val language: CodeLanguage?,
    private val editorConfig: EditorConfig,
    private val scope: CoroutineScope,
    val density: Density,
    val editorLineStarts: IntArray,
    val runTargets: List<RunTarget>,
    val foldRegions: List<EditorFoldRegion>,
    val searchResults: EditorSearchResults,
    val activeSearchMatchIndex: Int,
    val foldingTransformation: EditorFoldingTransformation,
    val editorHorizontalStartPaddingPx: Float,
    private val currentOnNavigate: State<((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)?>,
    private val currentOnPreviewDefinition: State<(suspend (AgentEditorNavigationTarget) -> DefinitionPreview)?>,
    private val onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)?,
    private val onRunTarget: ((File, Int?) -> Unit)?,
) : EditorShortcutTarget {
    private val textState get() = state.textState
    private val view get() = state.view
    private val navigationLanguage = language?.takeIf { it.isNavigable }

    val isNavigationEnabled: Boolean get() = currentOnNavigate.value != null
    val previewDefinition get() = currentOnPreviewDefinition.value
    override val isSearchVisible: Boolean get() = state.isSearchVisible
    override val isSearchFieldFocused: Boolean get() = view.isSearchFieldFocused
    override val isReplaceVisible: Boolean get() = state.isReplaceVisible
    override val isReplaceFieldFocused: Boolean get() = view.isReplaceFieldFocused
    override val hasSearchMatches: Boolean get() = searchResults.matches.isNotEmpty()
    override var shouldSwallowTypedFormatKey: Boolean
        get() = view.shouldSwallowTypedFormatKey
        set(value) {
            view.shouldSwallowTypedFormatKey = value
        }

    fun currentSelection(): AgentEditorSelection? = editorSelectionOf(
        path = path,
        text = textState.text.toString(),
        start = (if (textState.selection.collapsed) state.view.retainedSelection?.start else textState.selection.start)
            ?: textState.selection.start,
        end = (if (textState.selection.collapsed) state.view.retainedSelection?.end else textState.selection.end)
            ?: textState.selection.end,
    )

    fun onTextFocusChanged(isFocused: Boolean) {
        state.view.isTextFieldFocused = isFocused
        if (!isFocused) {
            if (!textState.selection.collapsed) {
                state.view.retainedSelection = textState.selection
            }
            state.view.retainedSelection?.let { retained ->
                val length = textState.text.length
                textState.edit {
                    selection = TextRange(
                        retained.start.coerceIn(0, length),
                        retained.end.coerceIn(0, length),
                    )
                }
            }
        }
    }

    fun addSelectionToAgent(): Boolean {
        val callback = onAddSelectionToAgent ?: return false
        val selection = currentSelection() ?: return false
        callback(selection)
        return true
    }

    override fun runAtCaret(): Boolean {
        val run = onRunTarget ?: return false
        val offset = textState.selection.start
        if (RunService.shared.targetAt(runTargets, offset) == null) return false
        run(File(path), offset)
        return true
    }

    /** Shows the document's new text, recording edits made elsewhere (e.g. Replace in Files) as undo steps. */
    fun syncDocumentText(documentText: String) {
        val recorded = session.recordedEditChain(textState.text.toString(), documentText)
        if (recorded != null) {
            // Changes such as Replace in Files become undo steps; the caret stays where it was.
            val (history, selection) = recordEditsInHistory(
                edits = recorded,
                selection = textState.selection,
                undoHistory = state.undoHistory,
                limit = editorConfig.undoHistoryLimit,
                maxChars = editorConfig.undoHistoryMaxChars,
            )
            textState.edit {
                replace(0, length, documentText)
                this.selection = selection
            }
            state.undoHistory = history
            state.lastChangeSelection = selection
            state.lastEditTime = 0L
            state.currentSearchMatchIndex = 0
        } else {
            textState.setTextAndPlaceCursorAtEnd(documentText)
            state.lastChangeSelection = textState.selection
            state.undoHistory = emptyList()
        }
        state.editorText = documentText
        state.redoHistory = emptyList()
    }

    private fun applyHistory(step: EditorHistoryStep) {
        state.undoHistory = step.undoHistory
        state.redoHistory = step.redoHistory
        textState.edit {
            replace(0, length, step.value.text)
            selection = step.value.selection
        }
        state.editorText = step.value.text
        state.lastChangeSelection = step.value.selection
        session.updateText(step.value.text)
        state.currentSearchMatchIndex = 0
        state.lastEditTime = 0L
        state.caretRevealRequest++
    }

    fun undo() {
        undoEditorHistory(
            current = EditorHistoryEntry(textState.text.toString(), state.lastChangeSelection),
            undoHistory = state.undoHistory,
            redoHistory = state.redoHistory,
            limit = editorConfig.undoHistoryLimit,
            maxChars = editorConfig.undoHistoryMaxChars,
        )?.let(::applyHistory)
    }

    fun redo() {
        redoEditorHistory(
            current = EditorHistoryEntry(textState.text.toString(), state.lastChangeSelection),
            undoHistory = state.undoHistory,
            redoHistory = state.redoHistory,
            limit = editorConfig.undoHistoryLimit,
            maxChars = editorConfig.undoHistoryMaxChars,
        )?.let(::applyHistory)
    }

    fun handleUserEdit(buffer: TextFieldBuffer) {
        val changes = buffer.changes
        if (changes.changeCount == 0 || revertEditInsideFold(buffer)) return
        val updatedText = buffer.asCharSequence().toString()
        if (buffer.originalText.contentEquals(updatedText)) return
        val now = System.currentTimeMillis()
        if (now - state.lastEditTime > editorConfig.undoGroupingMillis.toLong()) {
            state.undoHistory = state.undoHistory.appendSnapshot(
                EditorHistoryEntry(buffer.originalText.toString(), buffer.originalSelection),
                editorConfig.undoHistoryLimit,
                editorConfig.undoHistoryMaxChars,
            )
        }
        state.lastEditTime = now
        state.lastChangeSelection = buffer.selection
        state.editorText = updatedText
        state.redoHistory = emptyList()
        state.currentSearchMatchIndex = 0
        session.updateText(updatedText)
    }

    /** Opens folds an edit touches; returns true when the edit was reverted because it would change hidden text. */
    private fun revertEditInsideFold(buffer: TextFieldBuffer): Boolean {
        val folding = foldingTransformation
        if (folding.replacements.isEmpty() || !folding.sourceText.contentEquals(buffer.originalText)) return false
        val changes = buffer.changes
        val (revertEdit, regionIdsToExpand) = foldEditImpact(
            replacements = folding.replacements,
            originalSelection = buffer.originalSelection,
            changedRanges = List(changes.changeCount, changes::getOriginalRange),
        )
        if (regionIdsToExpand.isNotEmpty()) state.foldedRegionIds = state.foldedRegionIds - regionIdsToExpand
        if (revertEdit) buffer.revertAllChanges()
        return revertEdit
    }

    fun expandFoldsForSelection(selection: TextRange) {
        val expandedIds = foldedRegionsContainingSelection(foldRegions, state.foldedRegionIds, selection)
        if (expandedIds.isNotEmpty()) state.foldedRegionIds = state.foldedRegionIds - expandedIds
    }

    /** Selects [range], opening any fold around it, and scrolls it to the middle of the focused editor. */
    fun selectAndReveal(range: TextRange) {
        expandFoldsForSelection(range)
        textState.edit { selection = range }
        state.shouldCenterCaretOnReveal = true
        state.caretRevealRequest++
        val _ = runCatching { view.editorFocusRequester.requestFocus() }
    }

    fun toggleFoldAtLine(line: Int) {
        val region = foldingTransformation.visibleRegions.firstOrNull { it.startLine == line } ?: return
        if (region.id in state.foldedRegionIds) {
            state.foldedRegionIds = state.foldedRegionIds - region.id
            return
        }
        state.foldedRegionIds = state.foldedRegionIds + region.id
        if (foldedRegionsContainingSelection(listOf(region), setOf(region.id), textState.selection).isNotEmpty()) {
            textState.edit { selection = TextRange(region.replaceStartOffset) }
        }
    }

    /** Opens a folded block from its placeholder and puts the caret at the start of the hidden text. */
    fun expandFoldFromPlaceholder(region: EditorFoldRegion) {
        state.foldedRegionIds = state.foldedRegionIds - region.id
        textState.edit {
            selection = TextRange(region.hiddenStartOffset.coerceAtMost(length))
        }
        view.editorFocusRequester.requestFocus()
    }

    // Like VS Code: Find opens the bar without the replace row unless the bar is already open.
    override fun openSearch(replace: Boolean) {
        if (!view.isSearchFieldFocused && !view.isReplaceFieldFocused) {
            val selection = textState.selection
            val selectedText = textState.text.substring(selection.min, selection.max)
            if (selectedText.isNotEmpty() && '\n' !in selectedText) {
                state.searchQueryState.setTextAndPlaceCursorAtEnd(selectedText)
                state.currentSearchMatchIndex = 0
            }
        }
        if (replace) {
            state.isReplaceVisible = true
        } else if (!state.isSearchVisible) {
            state.isReplaceVisible = false
        }
        state.shouldFocusReplaceField = replace && state.searchQueryState.text.isNotEmpty()
        state.isSearchVisible = true
        state.searchBarFocusRequest++
    }

    override fun closeSearch() {
        state.isSearchVisible = false
        view.isSearchFieldFocused = false
        view.isReplaceFieldFocused = false
        view.editorFocusRequester.requestFocus()
    }

    fun toggleReplace() {
        state.isReplaceVisible = !state.isReplaceVisible
        if (!state.isReplaceVisible) view.isReplaceFieldFocused = false
        state.shouldFocusReplaceField = state.isReplaceVisible
        state.searchBarFocusRequest++
    }

    fun toggleCaseSensitive() {
        state.isSearchCaseSensitive = !state.isSearchCaseSensitive
        state.currentSearchMatchIndex = 0
    }

    override fun navigateSearch(direction: Int) {
        val matchCount = searchResults.matches.size
        if (matchCount == 0) return
        state.currentSearchMatchIndex = (activeSearchMatchIndex + direction + matchCount) % matchCount
        state.searchMatchRevealRequest++
    }

    /** The text layout and the fold plan that produced it, or null while the two disagree. */
    fun currentLayout(): Pair<TextLayoutResult, EditorFoldingTransformation>? {
        val layout = view.textLayout ?: return null
        val folding = view.layoutFolding ?: return null
        return (layout to folding).takeIf { layout.layoutInput.text.text == folding.text.text }
    }

    /** The bottom-left of the caret at [offset] in window coordinates, where a chooser can open. */
    private fun anchorInWindow(offset: Int): IntOffset? {
        val coordinates = view.textCoordinates?.takeIf { it.isAttached } ?: return null
        val (layout, folding) = currentLayout() ?: return null
        val displayed = folding.offsetMapping.originalToTransformed(offset.coerceIn(0, textState.text.length))
        val rect = layout.getCursorRect(displayed.coerceIn(0, layout.layoutInput.text.length))
        val point = coordinates.localToWindow(Offset(rect.left, rect.bottom))
        return IntOffset(point.x.roundToInt(), point.y.roundToInt())
    }

    /** The document offset under [position] in the text, or null when it is past the end of its line. */
    fun offsetAt(position: Offset): Int? {
        val (layout, folding) = currentLayout() ?: return null
        val displayed = layout.getOffsetForPosition(position)
        val line = layout.getLineForOffset(displayed)
        if (position.x > layout.getLineRight(line) || position.y > layout.getLineBottom(line)) return null
        return folding.offsetMapping.transformedToOriginal(displayed)
    }

    fun isSymbolAt(offset: Int): Boolean = CodeSymbols.at(textState.text, offset, navigationLanguage) != null

    /** The symbol a ⌘/Ctrl-click at [pointerInWindow] would act on, found the same way as the click. */
    private fun navigationHintAt(pointerInWindow: Offset): SymbolHint? {
        val coordinates = view.textCoordinates?.takeIf { it.isAttached } ?: return null
        val offset = offsetAt(coordinates.windowToLocal(pointerInWindow)) ?: return null
        return CodeSymbols.hintAt(textState.text, offset, navigationLanguage)
    }

    fun updateNavigationHover() {
        if (currentOnNavigate.value == null) state.navigationHover.clear() else state.navigationHover.update(::navigationHintAt)
    }

    override fun navigate(action: AgentEditorNavigationAction): Boolean = navigate(action, textState.selection.start)

    /** Asks for [action] at [offset]; true when navigation is available, even if there is no symbol there. */
    fun navigate(action: AgentEditorNavigationAction, offset: Int, anchor: IntOffset? = null): Boolean {
        val callback = currentOnNavigate.value ?: return false
        if (isSymbolAt(offset)) {
            callback(action, AgentEditorNavigationTarget(path, textState.text.toString(), offset, anchor ?: anchorInWindow(offset)))
        }
        return true
    }

    /** Puts back the lines one part of an agent's change replaced, as one edit that Undo reverts. */
    fun undoAgentHunk(hunk: LineHunk) {
        val before = textState.text.toString()
        val after = LineDiff.undoHunk(before, hunk)
        if (after == before) return
        val caret = lineStartOffsets(after).getOrElse(hunk.change.startLine) { after.length }
        replaceTextAsOneEdit(after, TextRange(caret))
        state.caretRevealRequest++
    }

    /** Replaces the whole text in one undo step, which restores the current text and selection. */
    private fun replaceTextAsOneEdit(after: String, selection: TextRange) {
        state.undoHistory = state.undoHistory.appendSnapshot(
            EditorHistoryEntry(textState.text.toString(), textState.selection),
            editorConfig.undoHistoryLimit,
            editorConfig.undoHistoryMaxChars,
        )
        state.redoHistory = emptyList()
        textState.edit {
            replace(0, length, after)
            this.selection = selection
        }
        state.editorText = after
        state.lastChangeSelection = selection
        state.lastEditTime = 0L
        session.updateText(after)
    }

    // Replacing is one undo step, like a single typed edit. Returns the new text, or null when nothing changed.
    private fun applySearchReplace(edits: List<TextEdit>, selectionAfter: (String) -> TextRange): String? {
        val before = textState.text.toString()
        val after = WorkspaceReplaceEdits.apply(before, edits)
        if (after == before) return null
        replaceTextAsOneEdit(after, selectionAfter(after))
        return after
    }

    private fun applyFormatResult(before: String, result: FormatResult) {
        when (result) {
            is FormatResult.Formatted -> {
                replaceTextAsOneEdit(result.text, mapSelectionThroughWhitespaceChange(before, result.text, textState.selection))
                state.shownFormatFailure = null
                state.caretRevealRequest++
            }

            FormatResult.Unchanged -> state.shownFormatFailure = null

            is FormatResult.Problem -> state.shownFormatFailure = ShownFormatFailure(before, result)

            FormatResult.Unsafe -> {
                log.warn("Format Document left {} unchanged: the formatter changed more than whitespace", path)
                state.shownFormatFailure = ShownFormatFailure(before, FormatResult.Unsafe)
            }
        }
    }

    /**
     * Formats the text off the UI thread. Returns false when the language has no formatter, so the key types as usual.
     * A second request while one runs is ignored, and a result is dropped if the text changed in the meantime.
     */
    override fun formatEditorText(): Boolean {
        val formatLanguage = language?.takeIf { it.isFormattable } ?: return false
        if (state.isFormatting) return true
        state.isFormatting = true
        val before = textState.text.toString()
        scope.launch {
            val result = try {
                withContext(Dispatchers.Default) { formatSafely(before, formatLanguage) }
            } finally {
                state.isFormatting = false
            }
            if (textState.text.contentEquals(before)) applyFormatResult(before, result)
        }
        return true
    }

    private fun formatSafely(text: String, formatLanguage: CodeLanguage): FormatResult = try {
        formatDocument(text, formatLanguage)
    } catch (e: Exception) {
        log.warn("Format Document failed for $path", e)
        FormatResult.Unsafe
    }

    fun goToFormatProblem(problem: FormatResult.Problem) {
        selectAndReveal(TextRange(problem.offset.coerceIn(0, textState.text.length)))
    }

    override fun replaceCurrentMatch() {
        val match = searchResults.matches.getOrNull(activeSearchMatchIndex) ?: return
        val replacement = state.replaceTextState.text.toString()
        val caret = match.start + replacement.length
        val after = applySearchReplace(listOf(TextEdit(match.start, match.end, replacement))) { TextRange(caret) }
        val nextFrom = if (after == null) match.end else caret
        val matches = findEditorSearchMatches(
            text = after ?: state.editorText,
            query = state.searchQuery,
            caseSensitive = state.isSearchCaseSensitive,
            limit = editorConfig.maxSearchMatches,
        ).matches
        state.currentSearchMatchIndex = matches.indexOfFirst { it.start >= nextFrom }.coerceAtLeast(0)
        state.searchMatchRevealRequest++
    }

    // Replaces every occurrence, including those past the find bar's match limit.
    fun replaceAllMatches() {
        val edits = editorReplaceAllEdits(
            state.editorText,
            state.searchQuery,
            state.replaceTextState.text.toString(),
            state.isSearchCaseSensitive,
        )
        val selection = textState.selection
        applySearchReplace(edits) { after ->
            TextRange(
                mapOffsetThroughEdits(selection.start, edits).coerceIn(0, after.length),
                mapOffsetThroughEdits(selection.end, edits).coerceIn(0, after.length),
            )
        } ?: return
        state.currentSearchMatchIndex = 0
        state.searchMatchRevealRequest++
    }

    /** Root-level shortcuts. On macOS ⇧⌥F also types Ï as a separate typed event, which is swallowed. */
    fun onEditorPreviewKey(event: KeyEvent): Boolean {
        val isTypedFormatKey = view.shouldSwallowTypedFormatKey && event.type == KeyEventType.Unknown
        view.shouldSwallowTypedFormatKey = false
        return when {
            isTypedFormatKey -> true

            event.type != KeyEventType.KeyDown -> false

            else -> handleEditorShortcut(
                shortcut = KeyMapManager.handleKeyEvent(event, AppMode.AGENT),
                isEnter = event.key == Key.Enter,
                isShiftPressed = event.isShiftPressed,
                target = this,
            )
        }
    }

    /** Undo, redo and Add Selection to Agent in the text, plus tracking ⌘/Ctrl for the navigation hint. */
    fun onTextPreviewKey(event: KeyEvent): Boolean {
        state.navigationHover.onKey(
            isPrimaryModifierKey = event.key in KeyMapManager.modifierScheme.primaryModifierKeys,
            isKeyDown = event.type == KeyEventType.KeyDown,
        )
        updateNavigationHover()
        val hasShortcutModifier = event.isCtrlPressed || event.isMetaPressed
        if (event.type != KeyEventType.KeyDown || !hasShortcutModifier) return false
        return when {
            event.key == Key.Z && event.isShiftPressed -> {
                redo()
                true
            }

            event.key == Key.Z -> {
                undo()
                true
            }

            event.key == Key.Y -> {
                redo()
                true
            }

            KeyMapManager.AppShortcut.ADD_SELECTION_TO_AGENT.matches(event) -> addSelectionToAgent()

            else -> false
        }
    }
}
internal fun retainEditorSelection(
    retained: TextRange?,
    current: TextRange,
    isTextFieldFocused: Boolean,
): TextRange? = when {
    !current.collapsed -> current
    isTextFieldFocused -> null
    else -> retained
}
