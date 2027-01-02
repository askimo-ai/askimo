/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import io.askimo.core.run.RunService
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.model.agentEditorLineRange
import io.askimo.ui.agent.common.model.agentEditorRevealRange
import io.askimo.ui.agent.common.model.logicalLineAt
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.EditorFoldRegion
import io.askimo.ui.agent.model.foldedRegionsContainingSelection
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.common.keymap.KeyMapManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlin.time.Duration.Companion.milliseconds

/** Keeps the editor in step with its document: query resets, stale folds, the reported cursor and reloads. */
@Composable
internal fun editorDocumentEffects(
    editor: AgentEditorController,
    document: AgentWorkspaceDocumentState,
    onCursorChange: (AgentEditorCursor?) -> Unit,
) {
    val state = editor.state
    val searchQueryState = state.searchQueryState
    // Any query edit, including undo, starts again from the first match.
    LaunchedEffect(searchQueryState) {
        snapshotFlow { searchQueryState.text.toString() }.drop(1).collect {
            state.currentSearchMatchIndex = 0
            state.searchMatchRevealRequest++
        }
    }

    LaunchedEffect(editor.foldRegions) {
        val validRegionIds = editor.foldRegions.mapTo(mutableSetOf(), EditorFoldRegion::id)
        state.foldedRegionIds = state.foldedRegionIds.intersect(validRegionIds)
    }

    val editorText = state.editorText
    val editorSelection = state.textState.selection
    LaunchedEffect(editor.path, editorText, editorSelection, editor.runTargets) {
        state.view.retainedSelection = retainEditorSelection(
            retained = state.view.retainedSelection,
            current = editorSelection,
            isTextFieldFocused = state.view.isTextFieldFocused,
        )?.let { retained ->
            TextRange(
                retained.start.coerceIn(0, editorText.length),
                retained.end.coerceIn(0, editorText.length),
            )
        }
        val lineStarts = editor.editorLineStarts
        val selection = editor.currentSelection()
        val retainedOffset = state.view.retainedSelection?.start
        val offset = when {
            !editorSelection.collapsed -> editorSelection.start
            else -> retainedOffset ?: editorSelection.start
        }.coerceIn(0, editorText.length)
        val lineIndex = logicalLineAt(lineStarts, offset).coerceIn(0, lineStarts.lastIndex)
        onCursorChange(
            AgentEditorCursor(
                path = editor.path,
                line = lineIndex + 1,
                column = offset - lineStarts[lineIndex] + 1,
                selection = selection,
                offset = offset,
                runTarget = RunService.shared.targetAt(editor.runTargets, offset),
            ),
        )
    }

    LaunchedEffect(document.text, document.isLoaded) {
        if (document.isLoaded && !state.textState.text.contentEquals(document.text)) {
            editor.syncDocumentText(document.text)
        }
    }
}

/** Handles one-off requests from outside the editor: reveal a location, open find, navigate and format. */
@Composable
internal fun editorRequestEffects(
    editor: AgentEditorController,
    document: AgentWorkspaceDocumentState,
    revealRequest: AgentEditorRevealRequest?,
    onRevealHandled: (Long, Boolean) -> Unit,
    openSearchRequest: AgentEditorSearchRequest?,
    onSearchRequestHandled: () -> Unit,
    navigationCommand: AgentEditorNavigationCommand?,
    onNavigationCommandHandled: (Long) -> Unit,
    formatRequest: Long?,
    onFormatRequestHandled: (Long) -> Unit,
) {
    val state = editor.state
    val editorText = state.editorText
    // Find in Files result: select the match once the editor shows the document's current text.
    LaunchedEffect(revealRequest?.id, editorText, document.text) {
        val request = revealRequest?.takeIf { it.path == editor.path }
        if (request != null && state.textState.text.contentEquals(document.text)) {
            val range = revealRange(editorText, request)
            if (range != null) editor.selectAndReveal(range)
            onRevealHandled(request.id, range != null)
        }
    }

    // The caret cannot rest inside folded text, so programmatic selections there (undo, reload) open the fold.
    val editorSelection = state.textState.selection
    LaunchedEffect(editorSelection, editor.foldRegions, state.foldedRegionIds) {
        editor.expandFoldsForSelection(editorSelection)
    }

    LaunchedEffect(openSearchRequest) {
        if (openSearchRequest != null) {
            editor.openSearch(replace = openSearchRequest == AgentEditorSearchRequest.REPLACE)
            onSearchRequestHandled()
        }
    }

    LaunchedEffect(navigationCommand?.id) {
        if (navigationCommand != null) {
            onNavigationCommandHandled(navigationCommand.id)
            editor.navigate(navigationCommand.action)
        }
    }

    LaunchedEffect(formatRequest) {
        if (formatRequest != null) {
            onFormatRequestHandled(formatRequest)
            editor.formatEditorText()
        }
    }
}

private fun revealRange(text: String, request: AgentEditorRevealRequest): TextRange? {
    val endLine = request.endLine
    return if (endLine != null) {
        agentEditorLineRange(text, startLine = request.line, endLine = endLine)
    } else {
        agentEditorRevealRange(
            text = text,
            line = request.line,
            startColumn = request.startColumn,
            endColumn = request.endColumn,
            matchedText = request.matchedText,
        )
    }
}

/** Shows the ⌘/Ctrl-hover hint and its definition preview after a short pause on a symbol. */
@Composable
internal fun editorNavigationHoverEffects(editor: AgentEditorController, isNavigationAvailable: Boolean) {
    val state = editor.state
    val navigationHover = state.navigationHover
    val windowInfo = LocalWindowInfo.current
    // The window's modifiers also change while focus is elsewhere, e.g. ⌘ pressed in the chat input.
    LaunchedEffect(editor.path, windowInfo) {
        snapshotFlow { windowInfo.keyboardModifiers }.collect { modifiers ->
            navigationHover.onModifiers(isPrimaryDown = KeyMapManager.modifierScheme.isPrimaryPressed(modifiers))
            editor.updateNavigationHover()
        }
    }
    val isWindowFocused = windowInfo.isWindowFocused
    LaunchedEffect(isWindowFocused, isNavigationAvailable) {
        if (!isWindowFocused || !isNavigationAvailable) navigationHover.clear()
    }
    val hoveredSymbol = navigationHover.hint?.symbol
    LaunchedEffect(hoveredSymbol) {
        state.isNavigationHintVisible = false
        state.definitionPreview = null
        if (hoveredSymbol != null) {
            delay(EDITOR_TOOLTIP_DELAY_MILLIS.milliseconds)
            state.isNavigationHintVisible = true
            val hint = navigationHover.hint?.takeIf { it.symbol == hoveredSymbol && it.canGoToDefinition && !it.isDeclaration }
            val preview = editor.previewDefinition
            if (hint != null && preview != null) {
                // A cached answer returns without suspending, so "Searching" is never drawn for it.
                state.definitionPreview = DefinitionPreview.Searching
                state.definitionPreview = preview(
                    AgentEditorNavigationTarget(editor.path, state.textState.text.toString(), hoveredSymbol.start),
                )
            }
        }
    }
}

/** Moves focus into the find bar and keeps the active match and the caret scrolled into view. */
@Composable
internal fun editorScrollEffects(editor: AgentEditorController) {
    val state = editor.state
    val view = state.view
    LaunchedEffect(state.isSearchVisible, state.searchBarFocusRequest) {
        if (state.isSearchVisible) {
            val target = if (state.shouldFocusReplaceField && state.isReplaceVisible) view.replaceFocusRequester else view.searchFocusRequester
            state.shouldFocusReplaceField = false
            val _ = runCatching { target.requestFocus() }
        }
    }

    LaunchedEffect(
        state.isSearchVisible,
        state.searchQuery,
        state.isSearchCaseSensitive,
        state.searchMatchRevealRequest,
    ) {
        editor.revealActiveSearchMatch()
    }

    val horizontalScrollState = state.horizontalScrollState
    LaunchedEffect(
        state.isSoftWrapEnabled,
        state.textState.selection,
        view.textLayout,
        horizontalScrollState.maxValue,
        horizontalScrollState.viewportSize,
    ) {
        if (state.isSoftWrapEnabled) {
            horizontalScrollState.scrollTo(0)
        } else {
            editor.scrollCaretIntoHorizontalView()
        }
    }

    LaunchedEffect(state.caretRevealRequest, view.textLayout, state.scrollState.viewportSize, editor.foldingTransformation) {
        editor.revealCaretIfRequested()
    }
}

/** Selects the active find match, opening a fold that hides it first, and scrolls it into state.view. */
private suspend fun AgentEditorController.revealActiveSearchMatch() {
    if (!state.isSearchVisible) return
    val match = searchResults.matches.getOrNull(activeSearchMatchIndex) ?: return
    val hiddenRegionIds = foldedRegionsContainingSelection(
        foldRegions,
        state.foldedRegionIds,
        TextRange(match.start, match.end),
    )
    if (hiddenRegionIds.isNotEmpty()) {
        state.foldedRegionIds = state.foldedRegionIds - hiddenRegionIds
    }

    state.textState.edit {
        selection = TextRange(match.start.coerceAtMost(length), match.end.coerceAtMost(length))
    }
    state.caretRevealRequest++
    val layout = state.view.textLayout ?: return
    if (layout.layoutInput.text.text != foldingTransformation.text.text) return
    val displayedOffset = foldingTransformation.offsetMapping.originalToTransformed(match.start)
    val visualLine = layout.getLineForOffset(displayedOffset)
    val scrollTarget = (with(density) { EDITOR_VERTICAL_PADDING.toPx() } + layout.getLineTop(visualLine)).toInt()
    state.scrollState.animateScrollTo(scrollTarget.coerceAtLeast(0))
}

private suspend fun AgentEditorController.scrollCaretIntoHorizontalView() {
    val layout = state.view.textLayout ?: return
    if (layout.layoutInput.text.text != foldingTransformation.text.text) return
    val displayedOffset = foldingTransformation.offsetMapping.originalToTransformed(state.textState.selection.end)
    val cursorRect = layout.getCursorRect(displayedOffset)
    val cursorStart = cursorRect.left + editorHorizontalStartPaddingPx
    val cursorEnd = cursorRect.right + editorHorizontalStartPaddingPx
    val horizontalScrollState = state.horizontalScrollState
    val viewportWidth = horizontalScrollState.viewportSize.toFloat()
    if (viewportWidth <= 0f) return

    val currentScroll = horizontalScrollState.value.toFloat()
    val targetScroll = when {
        cursorStart < currentScroll -> cursorStart
        cursorEnd > currentScroll + viewportWidth -> cursorEnd - viewportWidth
        else -> return
    }
    horizontalScrollState.animateScrollTo(targetScroll.toInt().coerceAtLeast(0))
}

private suspend fun AgentEditorController.revealCaretIfRequested() {
    if (state.caretRevealRequest == state.handledCaretRevealRequest) return
    val layout = state.view.textLayout ?: return
    val scrollState = state.scrollState
    val viewportHeight = scrollState.viewportSize
    if (viewportHeight <= 0 || layout.layoutInput.text.text != foldingTransformation.text.text) return
    state.handledCaretRevealRequest = state.caretRevealRequest

    val verticalPaddingPx = with(density) { EDITOR_VERTICAL_PADDING.toPx() }
    val displayedOffset = foldingTransformation.offsetMapping.originalToTransformed(state.textState.selection.end)
    val cursorRect = layout.getCursorRect(displayedOffset)
    val cursorTop = cursorRect.top + verticalPaddingPx
    val cursorBottom = cursorRect.bottom + verticalPaddingPx
    val currentScroll = scrollState.value.toFloat()
    val isCentered = state.shouldCenterCaretOnReveal
    state.shouldCenterCaretOnReveal = false
    val isAbove = cursorTop < currentScroll
    val isBelow = cursorBottom > currentScroll + viewportHeight
    val targetScroll = when {
        !isAbove && !isBelow -> return
        isCentered -> (cursorTop + cursorBottom - viewportHeight) / 2
        isAbove -> cursorTop
        else -> cursorBottom - viewportHeight
    }
    scrollState.scrollTo(targetScroll.toInt().coerceAtLeast(0))
}
