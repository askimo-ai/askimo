/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import io.askimo.ui.agent.format.model.ShownFormatFailure
import io.askimo.ui.agent.model.EditorFoldingTransformation
import io.askimo.ui.agent.model.EditorHistoryEntry
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.state.EditorNavigationHover

private val EDITOR_HISTORY_SAVER = listSaver<List<EditorHistoryEntry>, Any>(
    save = { entries -> entries.flatMap { listOf(it.text, it.selection.start, it.selection.end) } },
    restore = { values ->
        if (values.size % 3 != 0) {
            emptyList()
        } else {
            values.chunked(3).mapNotNull(::restoreEditorHistoryEntry)
        }
    },
)

private fun restoreEditorHistoryEntry(entry: List<Any>): EditorHistoryEntry? {
    val text = entry.getOrNull(0) as? String ?: return null
    val start = entry.getOrNull(1) as? Int ?: return null
    val end = entry.getOrNull(2) as? Int ?: return null
    return EditorHistoryEntry(text, TextRange(start, end))
}

private val FOLDED_REGION_IDS_SAVER = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/** Editor state that is not tied to the open file: focus, layout and the fields' focus flags. */
@Stable
internal class EditorViewState {
    val editorFocusRequester = FocusRequester()
    val searchFocusRequester = FocusRequester()
    val replaceFocusRequester = FocusRequester()
    var shouldSwallowTypedFormatKey by mutableStateOf(false)
    var isSearchFieldFocused by mutableStateOf(false)
    var isReplaceFieldFocused by mutableStateOf(false)
    var isTextFieldFocused by mutableStateOf(false)
    var retainedSelection by mutableStateOf<TextRange?>(null)
    var textLayout by mutableStateOf<TextLayoutResult?>(null)
    var textCoordinates by mutableStateOf<LayoutCoordinates?>(null)

    // Fold plan that produced [textLayout]; composition can briefly be one plan ahead of the layout.
    var layoutFolding by mutableStateOf<EditorFoldingTransformation?>(null, referentialEqualityPolicy())
}

/**
 * Everything the code editor remembers for one file. The saved parts survive leaving the
 * composition; the rest lasts while the same file is shown, except [view], which outlives file changes.
 */
@Stable
internal class AgentEditorState(
    val textState: TextFieldState,
    val searchQueryState: TextFieldState,
    val replaceTextState: TextFieldState,
    undoHistoryState: MutableState<List<EditorHistoryEntry>>,
    redoHistoryState: MutableState<List<EditorHistoryEntry>>,
    isSearchVisibleState: MutableState<Boolean>,
    isSearchCaseSensitiveState: MutableState<Boolean>,
    currentSearchMatchIndexState: MutableState<Int>,
    isReplaceVisibleState: MutableState<Boolean>,
    foldedRegionIdsState: MutableState<Set<String>>,
    isSoftWrapEnabledState: MutableState<Boolean>,
    val view: EditorViewState,
    val scrollState: ScrollState,
    val horizontalScrollState: ScrollState,
) {
    var undoHistory by undoHistoryState
    var redoHistory by redoHistoryState
    var isSearchVisible by isSearchVisibleState
    var isSearchCaseSensitive by isSearchCaseSensitiveState
    var currentSearchMatchIndex by currentSearchMatchIndexState
    var isReplaceVisible by isReplaceVisibleState
    var foldedRegionIds by foldedRegionIdsState
    var isSoftWrapEnabled by isSoftWrapEnabledState

    var editorText by mutableStateOf(textState.text.toString())
    var lastEditTime by mutableLongStateOf(0L)
    var lastChangeSelection by mutableStateOf(textState.selection)
    var isGutterMenuExpanded by mutableStateOf(false)
    var gutterMenuPosition by mutableStateOf(IntOffset.Zero)
    var hoveredBlameLine by mutableStateOf<Int?>(null)
    var hoveredBlamePosition by mutableStateOf(IntOffset.Zero)
    var isBlameTooltipVisible by mutableStateOf(false)
    var shownFormatFailure by mutableStateOf<ShownFormatFailure?>(null)
    var isFormatting by mutableStateOf(false)
    var searchBarFocusRequest by mutableIntStateOf(0)
    var searchMatchRevealRequest by mutableIntStateOf(0)
    var shouldFocusReplaceField by mutableStateOf(false)

    // Where the context menu was opened, so its navigation items act on the clicked symbol.
    var contextMenuOffset by mutableStateOf<Int?>(null)
    var contextMenuAnchor by mutableStateOf<IntOffset?>(null)

    // ⌘/Ctrl-hover underlines the symbol a click would act on and explains the shortcuts.
    val navigationHover = EditorNavigationHover()
    var isNavigationHintVisible by mutableStateOf(false)
    var definitionPreview by mutableStateOf<DefinitionPreview?>(null)
    var caretRevealRequest by mutableIntStateOf(0)
    var handledCaretRevealRequest by mutableIntStateOf(0)
    var shouldCenterCaretOnReveal by mutableStateOf(false)
    var syntaxHighlight by mutableStateOf<AnnotatedString?>(null)

    val searchQuery: String get() = searchQueryState.text.toString()
}

/** Remembers the editor state of [path], restoring its saved parts when the file is shown again. */
@Composable
internal fun rememberAgentEditorState(path: String, initialText: String, defaultSoftWrap: Boolean): AgentEditorState {
    val textState = rememberSaveable(path, saver = TextFieldState.Saver) {
        TextFieldState(initialText, TextRange.Zero)
    }
    val undoHistory = rememberSaveable(path, stateSaver = EDITOR_HISTORY_SAVER) {
        mutableStateOf(emptyList<EditorHistoryEntry>())
    }
    val redoHistory = rememberSaveable(path, stateSaver = EDITOR_HISTORY_SAVER) {
        mutableStateOf(emptyList<EditorHistoryEntry>())
    }
    val isSearchVisible = rememberSaveable(path) { mutableStateOf(false) }
    val searchQueryState = rememberSaveable(path, saver = TextFieldState.Saver) { TextFieldState() }
    val isSearchCaseSensitive = rememberSaveable(path) { mutableStateOf(false) }
    val currentSearchMatchIndex = rememberSaveable(path) { mutableStateOf(0) }
    val isReplaceVisible = rememberSaveable(path) { mutableStateOf(false) }
    val replaceTextState = rememberSaveable(path, saver = TextFieldState.Saver) { TextFieldState() }
    val foldedRegionIds = rememberSaveable(path, stateSaver = FOLDED_REGION_IDS_SAVER) {
        mutableStateOf(emptySet<String>())
    }
    val isSoftWrapEnabled = rememberSaveable(path) { mutableStateOf(defaultSoftWrap) }
    val view = remember { EditorViewState() }
    val scrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()
    return remember(path) {
        AgentEditorState(
            textState = textState,
            searchQueryState = searchQueryState,
            replaceTextState = replaceTextState,
            undoHistoryState = undoHistory,
            redoHistoryState = redoHistory,
            isSearchVisibleState = isSearchVisible,
            isSearchCaseSensitiveState = isSearchCaseSensitive,
            currentSearchMatchIndexState = currentSearchMatchIndex,
            isReplaceVisibleState = isReplaceVisible,
            foldedRegionIdsState = foldedRegionIds,
            isSoftWrapEnabledState = isSoftWrapEnabled,
            view = view,
            scrollState = scrollState,
            horizontalScrollState = horizontalScrollState,
        )
    }
}
