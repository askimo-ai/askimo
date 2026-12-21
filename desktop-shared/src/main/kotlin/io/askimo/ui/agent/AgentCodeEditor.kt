/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.config.AppConfig
import io.askimo.core.event.EventSeverity
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.VcsBlameLine
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalCodeFontFamily
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.CodeHighlighter
import io.askimo.ui.common.ui.filePreviewPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import java.nio.file.Path as NioPath

private const val LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_MILLIS = 100L
private const val LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_CHARS = 32 * 1024
private val EDITOR_VERTICAL_PADDING = 8.dp
private val SEARCH_HIGHLIGHT_COLOR = Color(0xFFFFD54F)
private val ACTIVE_SEARCH_HIGHLIGHT_COLOR = Color(0xFFFF8F00)
private val GIT_BLAME_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
private val GIT_BLAME_TOOLTIP_DATE_FORMAT =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
private const val GIT_BLAME_TOOLTIP_DELAY_MILLIS = 400L

@Composable
internal fun agentCodeEditor(
    path: String,
    displayName: String,
    session: AgentWorkspaceDocumentSession,
    openSearchRequestId: Int = 0,
    onSearchRequestHandled: () -> Unit = {},
    onCursorChange: (AgentEditorCursor?) -> Unit = {},
    onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)? = null,
    onAddFileToAgent: (() -> Unit)? = null,
    canAddFileToAgent: Boolean = true,
    onOpenTerminal: (() -> Unit)? = null,
    lineChanges: List<LineChange> = emptyList(),
    gitBlameEnabled: Boolean = false,
    gitBlame: VcsBlame? = null,
    onToggleGitBlame: (() -> Unit)? = null,
    onOpenGitCommit: (NioPath, String) -> Unit = { _, _ -> },
    onShowGitHistory: (() -> Unit)? = null,
    onCompareWithHead: (() -> Unit)? = null,
    onRevertToHead: (() -> Unit)? = null,
    onAddDiffToAgent: (() -> Unit)? = null,
    canAddDiffToAgent: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val document by session.state.collectAsState()

    when {
        !document.isLoaded -> Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }

        !document.isEditable -> filePreviewPane(
            path = path,
            displayName = displayName,
            onClose = null,
            modifier = modifier.fillMaxSize(),
        )

        else -> editableDocument(
            path = path,
            session = session,
            document = document,
            openSearchRequestId = openSearchRequestId,
            onSearchRequestHandled = onSearchRequestHandled,
            onCursorChange = onCursorChange,
            onAddSelectionToAgent = onAddSelectionToAgent,
            onAddFileToAgent = onAddFileToAgent,
            canAddFileToAgent = canAddFileToAgent,
            onOpenTerminal = onOpenTerminal,
            lineChanges = lineChanges,
            gitBlameEnabled = gitBlameEnabled,
            gitBlame = gitBlame,
            onToggleGitBlame = onToggleGitBlame,
            onOpenGitCommit = onOpenGitCommit,
            onShowGitHistory = onShowGitHistory,
            onCompareWithHead = onCompareWithHead,
            onRevertToHead = onRevertToHead,
            onAddDiffToAgent = onAddDiffToAgent,
            canAddDiffToAgent = canAddDiffToAgent,
            modifier = modifier,
        )
    }
}

internal data class EditorHistoryEntry(
    val text: String,
    val selection: TextRange,
)

internal data class EditorHistoryStep(
    val value: TextFieldValue,
    val undoHistory: List<EditorHistoryEntry>,
    val redoHistory: List<EditorHistoryEntry>,
)

private val EDITOR_HISTORY_SAVER = listSaver<List<EditorHistoryEntry>, Any>(
    save = { entries -> entries.flatMap { listOf(it.text, it.selection.start, it.selection.end) } },
    restore = { values ->
        if (values.size % 3 != 0) {
            emptyList()
        } else {
            values.chunked(3).mapNotNull { entry ->
                val text = entry.getOrNull(0) as? String ?: return@mapNotNull null
                val start = entry.getOrNull(1) as? Int ?: return@mapNotNull null
                val end = entry.getOrNull(2) as? Int ?: return@mapNotNull null
                EditorHistoryEntry(text, TextRange(start, end))
            }
        }
    },
)

private fun TextFieldValue.toHistoryEntry() = EditorHistoryEntry(text, selection)

private fun EditorHistoryEntry.toTextFieldValue() = TextFieldValue(
    text = text,
    selection = TextRange(
        selection.start.coerceIn(0, text.length),
        selection.end.coerceIn(0, text.length),
    ),
)

private fun List<EditorHistoryEntry>.appendSnapshot(
    snapshot: EditorHistoryEntry,
    limit: Int,
    maxChars: Int,
): List<EditorHistoryEntry> {
    val retained = mutableListOf<EditorHistoryEntry>()
    var totalChars = 0
    for (entry in (this + snapshot).asReversed()) {
        if (retained.size == limit || totalChars + entry.text.length > maxChars) break
        retained += entry
        totalChars += entry.text.length
    }
    return retained.asReversed()
}

internal fun undoEditorHistory(
    current: EditorHistoryEntry,
    undoHistory: List<EditorHistoryEntry>,
    redoHistory: List<EditorHistoryEntry>,
    limit: Int,
    maxChars: Int,
): EditorHistoryStep? {
    val restored = undoHistory.lastOrNull() ?: return null
    return EditorHistoryStep(
        value = restored.toTextFieldValue(),
        undoHistory = undoHistory.dropLast(1),
        redoHistory = redoHistory.appendSnapshot(current, limit, maxChars),
    )
}

internal fun redoEditorHistory(
    current: EditorHistoryEntry,
    undoHistory: List<EditorHistoryEntry>,
    redoHistory: List<EditorHistoryEntry>,
    limit: Int,
    maxChars: Int,
): EditorHistoryStep? {
    val restored = redoHistory.lastOrNull() ?: return null
    return EditorHistoryStep(
        value = restored.toTextFieldValue(),
        undoHistory = undoHistory.appendSnapshot(current, limit, maxChars),
        redoHistory = redoHistory.dropLast(1),
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun editableDocument(
    path: String,
    session: AgentWorkspaceDocumentSession,
    document: AgentWorkspaceDocumentState,
    openSearchRequestId: Int,
    onSearchRequestHandled: () -> Unit,
    onCursorChange: (AgentEditorCursor?) -> Unit,
    onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)?,
    onAddFileToAgent: (() -> Unit)?,
    canAddFileToAgent: Boolean,
    onOpenTerminal: (() -> Unit)?,
    lineChanges: List<LineChange>,
    gitBlameEnabled: Boolean,
    gitBlame: VcsBlame?,
    onToggleGitBlame: (() -> Unit)?,
    onOpenGitCommit: (NioPath, String) -> Unit,
    onShowGitHistory: (() -> Unit)?,
    onCompareWithHead: (() -> Unit)?,
    onRevertToHead: (() -> Unit)?,
    onAddDiffToAgent: (() -> Unit)?,
    canAddDiffToAgent: Boolean,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    var editorValue by rememberSaveable(path, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(document.text))
    }
    var undoHistory by rememberSaveable(path, stateSaver = EDITOR_HISTORY_SAVER) {
        mutableStateOf(emptyList<EditorHistoryEntry>())
    }
    var redoHistory by rememberSaveable(path, stateSaver = EDITOR_HISTORY_SAVER) {
        mutableStateOf(emptyList<EditorHistoryEntry>())
    }
    var isSearchVisible by rememberSaveable(path) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(path) { mutableStateOf("") }
    var isSearchCaseSensitive by rememberSaveable(path) { mutableStateOf(false) }
    var currentSearchMatchIndex by rememberSaveable(path) { mutableStateOf(0) }
    var lastEditTime by remember(path) { mutableLongStateOf(0L) }
    var lastChangeSelection by remember(path) { mutableStateOf(editorValue.selection) }
    val editorFocusRequester = remember { FocusRequester() }
    var isGitBlameMenuExpanded by remember(path) { mutableStateOf(false) }
    var gitBlameMenuPosition by remember(path) { mutableStateOf(IntOffset.Zero) }
    var hoveredBlameLine by remember(path) { mutableStateOf<Int?>(null) }
    var hoveredBlamePosition by remember(path) { mutableStateOf(IntOffset.Zero) }
    var isBlameTooltipVisible by remember(path) { mutableStateOf(false) }
    val editorConfig = AppConfig.editor
    val searchFocusRequester = remember { FocusRequester() }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val editorHorizontalStartPaddingPx = with(density) { Spacing.small.toPx() }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }

    fun currentSelection(): AgentEditorSelection? = editorSelectionOf(
        path = path,
        text = editorValue.text,
        start = editorValue.selection.start,
        end = editorValue.selection.end,
    )

    val addSelectionLabel = stringResource("agents.attach.selection.add")
    val addSelectionShortcut = KeyMapManager.AppShortcut.ADD_SELECTION_TO_AGENT.getDisplayString()
    val fileMenuItems = rememberAgentFileContextMenuItems(
        onAddFileToAgent = onAddFileToAgent,
        canAddFileToAgent = canAddFileToAgent,
        onOpenTerminal = onOpenTerminal,
        onShowGitHistory = onShowGitHistory,
        gitBlameEnabled = gitBlameEnabled,
        onToggleGitBlame = onToggleGitBlame,
        onCompareWithHead = onCompareWithHead,
        onRevertToHead = onRevertToHead,
        onAddDiffToAgent = onAddDiffToAgent,
        canAddDiffToAgent = canAddDiffToAgent,
    )

    fun addSelectionToAgent(): Boolean {
        val callback = onAddSelectionToAgent ?: return false
        val selection = currentSelection() ?: return false
        callback(selection)
        return true
    }

    LaunchedEffect(path, editorValue.text, editorValue.selection) {
        val offset = editorValue.selection.start.coerceIn(0, editorValue.text.length)
        val lineStarts = lineStartOffsets(editorValue.text)
        val lineIndex = logicalLineAt(lineStarts, offset).coerceIn(0, lineStarts.lastIndex)
        onCursorChange(
            AgentEditorCursor(
                path = path,
                line = lineIndex + 1,
                column = offset - lineStarts[lineIndex] + 1,
                selection = currentSelection(),
            ),
        )
    }

    LaunchedEffect(document.text, document.isLoaded) {
        if (document.isLoaded && editorValue.text != document.text) {
            editorValue = TextFieldValue(document.text, TextRange(document.text.length))
            lastChangeSelection = editorValue.selection
            undoHistory = emptyList()
            redoHistory = emptyList()
        }
    }

    var caretRevealRequest by remember(path) { mutableIntStateOf(0) }
    var handledCaretRevealRequest by remember(path) { mutableIntStateOf(0) }

    fun applyHistory(step: EditorHistoryStep?) {
        if (step == null) return
        undoHistory = step.undoHistory
        redoHistory = step.redoHistory
        editorValue = step.value
        lastChangeSelection = step.value.selection
        session.updateText(step.value.text)
        currentSearchMatchIndex = 0
        lastEditTime = 0L
        caretRevealRequest++
    }

    fun undo() = applyHistory(
        undoEditorHistory(
            current = EditorHistoryEntry(editorValue.text, lastChangeSelection),
            undoHistory = undoHistory,
            redoHistory = redoHistory,
            limit = editorConfig.undoHistoryLimit,
            maxChars = editorConfig.undoHistoryMaxChars,
        ),
    )

    fun redo() = applyHistory(
        redoEditorHistory(
            current = EditorHistoryEntry(editorValue.text, lastChangeSelection),
            undoHistory = undoHistory,
            redoHistory = redoHistory,
            limit = editorConfig.undoHistoryLimit,
            maxChars = editorConfig.undoHistoryMaxChars,
        ),
    )

    val isDark = AppColors.isCodeBlockDark()
    val highlightTheme = if (isDark) CodeHighlighter.darkTheme() else CodeHighlighter.lightTheme()
    val codeFontFamily = LocalCodeFontFamily.current
    val language = File(path).extension.lowercase()
    val searchResults = remember(
        editorValue.text,
        searchQuery,
        isSearchCaseSensitive,
        isSearchVisible,
        editorConfig.maxSearchMatches,
    ) {
        if (isSearchVisible) {
            findEditorSearchMatches(
                text = editorValue.text,
                query = searchQuery,
                caseSensitive = isSearchCaseSensitive,
                limit = editorConfig.maxSearchMatches,
            )
        } else {
            EditorSearchResults(emptyList(), isCapped = false)
        }
    }
    val activeSearchMatchIndex = currentSearchMatchIndex.coerceIn(
        minimumValue = 0,
        maximumValue = (searchResults.matches.size - 1).coerceAtLeast(0),
    )
    var syntaxHighlight by remember(path) { mutableStateOf<AnnotatedString?>(null) }
    val maxHighlightBytes = editorConfig.maxSyntaxHighlightFileSizeKb * 1024L
    LaunchedEffect(editorValue.text, language, highlightTheme, codeFontFamily, maxHighlightBytes) {
        val source = editorValue.text
        syntaxHighlight = null
        if (source.length > LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_CHARS) {
            delay(LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_MILLIS)
        }
        syntaxHighlight = highlightEditorText(
            code = source,
            language = language,
            theme = highlightTheme,
            codeFontFamily = codeFontFamily,
            maxBytes = maxHighlightBytes,
        )
    }

    val visualTransformation = remember(
        editorValue.text,
        language,
        highlightTheme,
        codeFontFamily,
        syntaxHighlight,
        searchResults,
        activeSearchMatchIndex,
    ) {
        VisualTransformation { source ->
            val base = syntaxHighlight
                ?.takeIf { it.text == source.text }
                ?: AnnotatedString(source.text)
            val transformed = if (searchResults.matches.isEmpty()) {
                base
            } else {
                highlightEditorSearchMatches(base, searchResults.matches, activeSearchMatchIndex)
            }
            TransformedText(transformed, OffsetMapping.Identity)
        }
    }

    fun openSearch() {
        if (!isSearchFieldFocused) {
            val selection = editorValue.selection
            val selectedText = editorValue.text.substring(selection.min, selection.max)
            if (selectedText.isNotEmpty() && '\n' !in selectedText) {
                searchQuery = selectedText
                currentSearchMatchIndex = 0
            }
        }
        if (isSearchVisible) {
            searchFocusRequester.requestFocus()
        } else {
            isSearchVisible = true
        }
    }

    LaunchedEffect(openSearchRequestId) {
        if (openSearchRequestId > 0) {
            openSearch()
            onSearchRequestHandled()
        }
    }

    fun closeSearch() {
        isSearchVisible = false
        editorFocusRequester.requestFocus()
    }

    fun navigateSearch(direction: Int) {
        val matchCount = searchResults.matches.size
        if (matchCount == 0) return
        currentSearchMatchIndex = (activeSearchMatchIndex + direction + matchCount) % matchCount
    }

    LaunchedEffect(isSearchVisible) {
        if (isSearchVisible) searchFocusRequester.requestFocus()
    }

    LaunchedEffect(
        isSearchVisible,
        searchQuery,
        isSearchCaseSensitive,
        editorValue.text,
        activeSearchMatchIndex,
    ) {
        if (!isSearchVisible) return@LaunchedEffect
        val match = searchResults.matches.getOrNull(activeSearchMatchIndex) ?: return@LaunchedEffect

        editorValue = editorValue.copy(selection = TextRange(match.start, match.end))
        val layout = textLayout ?: return@LaunchedEffect
        val visualLine = layout.getLineForOffset(match.start)
        val scrollTarget = (with(density) { EDITOR_VERTICAL_PADDING.toPx() } + layout.getLineTop(visualLine)).toInt()
        scrollState.animateScrollTo(scrollTarget.coerceAtLeast(0))
    }

    LaunchedEffect(
        editorValue.selection,
        textLayout,
        horizontalScrollState.maxValue,
        horizontalScrollState.viewportSize,
    ) {
        val layout = textLayout ?: return@LaunchedEffect
        val cursorRect = layout.getCursorRect(editorValue.selection.end)
        val cursorStart = cursorRect.left + editorHorizontalStartPaddingPx
        val cursorEnd = cursorRect.right + editorHorizontalStartPaddingPx
        val viewportWidth = horizontalScrollState.viewportSize.toFloat()
        if (viewportWidth <= 0f) return@LaunchedEffect

        val currentScroll = horizontalScrollState.value.toFloat()
        val targetScroll = when {
            cursorStart < currentScroll -> cursorStart
            cursorEnd > currentScroll + viewportWidth -> cursorEnd - viewportWidth
            else -> return@LaunchedEffect
        }
        horizontalScrollState.animateScrollTo(targetScroll.toInt().coerceAtLeast(0))
    }

    LaunchedEffect(caretRevealRequest, textLayout, scrollState.viewportSize) {
        if (caretRevealRequest == handledCaretRevealRequest) return@LaunchedEffect
        val layout = textLayout ?: return@LaunchedEffect
        val viewportHeight = scrollState.viewportSize
        if (viewportHeight <= 0 || layout.layoutInput.text.text != editorValue.text) return@LaunchedEffect
        handledCaretRevealRequest = caretRevealRequest

        val verticalPaddingPx = with(density) { EDITOR_VERTICAL_PADDING.toPx() }
        val cursorRect = layout.getCursorRect(editorValue.selection.end)
        val cursorTop = cursorRect.top + verticalPaddingPx
        val cursorBottom = cursorRect.bottom + verticalPaddingPx
        val currentScroll = scrollState.value.toFloat()
        val targetScroll = when {
            cursorTop < currentScroll -> cursorTop
            cursorBottom > currentScroll + viewportHeight -> cursorBottom - viewportHeight
            else -> return@LaunchedEffect
        }
        scrollState.scrollTo(targetScroll.toInt().coerceAtLeast(0))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor())
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                when (KeyMapManager.handleKeyEvent(event)) {
                    KeyMapManager.AppShortcut.SEARCH_IN_CHAT -> {
                        openSearch()
                        true
                    }

                    KeyMapManager.AppShortcut.CLOSE_SEARCH -> {
                        if (!isSearchVisible) return@onPreviewKeyEvent false
                        closeSearch()
                        true
                    }

                    KeyMapManager.AppShortcut.NEXT_SEARCH_RESULT -> {
                        if (!isSearchVisible || searchResults.matches.isEmpty()) return@onPreviewKeyEvent false
                        navigateSearch(1)
                        true
                    }

                    KeyMapManager.AppShortcut.PREVIOUS_SEARCH_RESULT -> {
                        if (!isSearchVisible || searchResults.matches.isEmpty()) return@onPreviewKeyEvent false
                        navigateSearch(-1)
                        true
                    }

                    else -> if (isSearchFieldFocused && event.key == Key.Enter) {
                        navigateSearch(if (event.isShiftPressed) -1 else 1)
                        searchResults.matches.isNotEmpty()
                    } else {
                        false
                    }
                }
            },
    ) {
        if (isSearchVisible) {
            val caseSensitiveLabel = stringResource("agents.editor.search.case.sensitive")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppColors.surfaceColor(AppColors.Elevation.RAISED))
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        currentSearchMatchIndex = 0
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(searchFocusRequester)
                        .onFocusChanged { isSearchFieldFocused = it.isFocused },
                    placeholder = { Text(stringResource("agents.editor.search.placeholder")) },
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                )
                Text(
                    text = when {
                        searchQuery.isEmpty() -> ""

                        searchResults.matches.isEmpty() -> stringResource("agents.editor.search.no.results")

                        else -> stringResource(
                            "agents.editor.search.result.count",
                            activeSearchMatchIndex + 1,
                            "${searchResults.matches.size}${if (searchResults.isCapped) "+" else ""}",
                        )
                    },
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = {
                        isSearchCaseSensitive = !isSearchCaseSensitive
                        currentSearchMatchIndex = 0
                    },
                    modifier = Modifier.background(
                        if (isSearchCaseSensitive) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            Color.Transparent
                        },
                        MaterialTheme.shapes.small,
                    ).semantics {
                        contentDescription = caseSensitiveLabel
                        selected = isSearchCaseSensitive
                    },
                ) {
                    Text(
                        text = "Aa",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = AppTextStyles.caption,
                    )
                }
                IconButton(
                    onClick = { navigateSearch(-1) },
                    enabled = searchResults.matches.isNotEmpty(),
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowUp,
                        contentDescription = stringResource("shortcut.previous.search.result"),
                    )
                }
                IconButton(
                    onClick = { navigateSearch(1) },
                    enabled = searchResults.matches.isNotEmpty(),
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource("shortcut.next.search.result"),
                    )
                }
                IconButton(onClick = ::closeSearch) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource("shortcut.close.search"),
                    )
                }
            }
        }

        if (document.hasExternalChanges) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppColors.surfaceColor(AppColors.Elevation.EMPHASIS))
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("agents.editor.changed.on.disk"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { scope.launch { session.reloadFromDisk() } }) {
                    Text(stringResource("agents.editor.reload"))
                }
                TextButton(onClick = { scope.launch { session.keepLocalChanges() } }) {
                    Text(stringResource("agents.editor.keep.mine"))
                }
            }
        }

        document.saveError?.let { error ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${stringResource("agents.editor.save.failed")} $error",
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { scope.launch { session.saveNow() } }) {
                    Text(stringResource("action.save"))
                }
            }
        }

        val contentColor = AppColors.codeBlockContentColor()
        val editorTextStyle = AppTextStyles.editor.copy(color = contentColor)
        val lineNumberColor = contentColor.copy(alpha = 0.4f)
        val activeLineNumberColor = contentColor.copy(alpha = 0.85f)
        val dividerColor = contentColor.copy(alpha = 0.15f)
        val addedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS)
        val modifiedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.WARNING)
        val deletedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.ERROR)
        val lineStarts = remember(editorValue.text) { lineStartOffsets(editorValue.text) }
        val lineMarkers = remember(lineChanges, lineStarts.size) {
            buildMap {
                lineChanges.forEach { change ->
                    when (change.type) {
                        LineChangeType.ADDED, LineChangeType.MODIFIED -> {
                            for (line in change.startLine until change.endLine) put(line, change.type)
                        }

                        LineChangeType.DELETED -> {
                            put(change.startLine.coerceAtMost(lineStarts.size - 1).coerceAtLeast(0), change.type)
                        }
                    }
                }
            }
        }
        val blameLines = remember(gitBlame, lineStarts.size) {
            when (gitBlame) {
                is VcsBlame.Lines -> gitBlame.lines.associateBy { it.lineNumber - 1 }

                VcsBlame.NotTracked -> lineStarts.indices.associateWith {
                    VcsBlameLine(it + 1, null, "Not Committed Yet", 0L, "", uncommitted = true)
                }

                VcsBlame.TooLarge, VcsBlame.Unavailable, null -> emptyMap()
            }
        }
        val blameStatusText = when (gitBlame) {
            VcsBlame.TooLarge -> stringResource("agents.editor.gitBlame.tooLarge")
            VcsBlame.Unavailable -> stringResource("agents.editor.gitBlame.unavailable")
            null -> if (gitBlameEnabled) stringResource("agents.editor.gitBlame.loading") else null
            else -> null
        }
        val lineNumberStyle = AppTextStyles.editor
        val blameTextStyle = AppTextStyles.codeStyle(AppTextStyles.caption)
        val blameTextColor = MaterialTheme.colorScheme.onSurfaceVariant
        val uncommittedBlameLabel = stringResource("agents.editor.gitBlame.uncommitted")
        val blameDisplayTexts = remember(blameLines, uncommittedBlameLabel) {
            blameLines.mapValues { (_, annotation) ->
                if (annotation.uncommitted) {
                    uncommittedBlameLabel
                } else {
                    "${GIT_BLAME_DATE_FORMAT.format(Instant.ofEpochSecond(annotation.authorTime))} ${annotation.author}"
                }
            }
        }
        val gutterHorizontalPadding = Spacing.medium + Spacing.small
        val gutterRightPaddingPx = with(density) { Spacing.small.toPx() }
        val blameColumnWidth = if (gitBlameEnabled) 160.dp else 0.dp
        val blameColumnWidthPx = with(density) { blameColumnWidth.toPx() }
        val blameLeftPaddingPx = with(density) { Spacing.small.toPx() }
        val blameTextMaxWidthPx = with(density) { (blameColumnWidth - Spacing.medium).toPx().toInt().coerceAtLeast(0) }
        val editorVerticalPaddingPx = with(density) { EDITOR_VERTICAL_PADDING.toPx() }
        val numberGutterWidth = remember(lineStarts.size, lineNumberStyle, density) {
            val label = "8".repeat(lineStarts.size.toString().length)
            with(density) {
                (textMeasurer.measure(label, lineNumberStyle).size.width.toDp() + gutterHorizontalPadding)
                    .coerceAtLeast(32.dp)
            }
        }
        val gutterWidth = blameColumnWidth + numberGutterWidth
        val blameMenuLabel = stringResource(
            if (gitBlameEnabled) "agents.editor.gitBlame.hide" else "agents.editor.gitBlame.annotate",
        )
        fun gutterLogicalLineAt(y: Float): Int? {
            val layout = textLayout ?: return null
            val textY = (y + scrollState.value - editorVerticalPaddingPx).coerceIn(0f, layout.size.height.toFloat())
            val lineOffset = layout.getLineStart(layout.getLineForVerticalPosition(textY))
            val logicalLine = logicalLineAt(lineStarts, lineOffset)
            return logicalLine.takeIf { lineStarts.getOrNull(it) == lineOffset }
        }
        LaunchedEffect(hoveredBlameLine, gitBlameEnabled) {
            isBlameTooltipVisible = false
            if (gitBlameEnabled && hoveredBlameLine != null) {
                delay(GIT_BLAME_TOOLTIP_DELAY_MILLIS.milliseconds)
                isBlameTooltipVisible = true
            }
        }
        val blameClickModifier = if (gitBlameEnabled && blameLines.isNotEmpty()) {
            Modifier
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(blameLines, textLayout, lineStarts, blameColumnWidthPx, gitBlame, onOpenGitCommit) {
                    awaitEachGesture {
                        var event = awaitPointerEvent(PointerEventPass.Initial)
                        while (event.type != PointerEventType.Press) {
                            event = awaitPointerEvent(PointerEventPass.Initial)
                        }
                        if (!event.buttons.isPrimaryPressed) return@awaitEachGesture
                        val down = event.changes.firstOrNull() ?: return@awaitEachGesture
                        var upEvent = awaitPointerEvent(PointerEventPass.Initial)
                        while (
                            upEvent.type != PointerEventType.Release &&
                            upEvent.changes.any { it.id == down.id && it.pressed }
                        ) {
                            upEvent = awaitPointerEvent(PointerEventPass.Initial)
                        }
                        if (upEvent.type != PointerEventType.Release) return@awaitEachGesture
                        val up = upEvent.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        if (up.position.x >= blameColumnWidthPx) return@awaitEachGesture
                        if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                        val logicalLine = gutterLogicalLineAt(up.position.y) ?: return@awaitEachGesture
                        val annotation = blameLines[logicalLine] ?: return@awaitEachGesture
                        val repoRoot = (gitBlame as? VcsBlame.Lines)?.repoRoot ?: return@awaitEachGesture
                        val commitId = annotation.commitId ?: return@awaitEachGesture
                        isBlameTooltipVisible = false
                        onOpenGitCommit(repoRoot, commitId)
                    }
                }
                .pointerInput(blameColumnWidthPx) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val position = event.changes.firstOrNull()?.position ?: continue
                            hoveredBlameLine = if (event.type == PointerEventType.Exit || position.x >= blameColumnWidthPx) {
                                null
                            } else {
                                gutterLogicalLineAt(position.y)
                            }
                            hoveredBlamePosition = IntOffset(position.x.roundToInt(), position.y.roundToInt())
                        }
                    }
                }
        } else {
            Modifier
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = Spacing.small),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .width(gutterWidth)
                                .fillMaxHeight()
                                .then(
                                    if (onToggleGitBlame != null) {
                                        Modifier.pointerInput(Unit) {
                                            awaitEachGesture {
                                                var event = awaitPointerEvent(PointerEventPass.Initial)
                                                while (event.type != PointerEventType.Press) {
                                                    event = awaitPointerEvent(PointerEventPass.Initial)
                                                }
                                                if (!event.buttons.isSecondaryPressed) return@awaitEachGesture
                                                val change = event.changes.firstOrNull() ?: return@awaitEachGesture
                                                gitBlameMenuPosition = IntOffset(
                                                    change.position.x.roundToInt(),
                                                    change.position.y.roundToInt(),
                                                )
                                                isGitBlameMenuExpanded = true
                                                change.consume()
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .then(blameClickModifier)
                                .drawBehind {
                                    drawLine(
                                        color = dividerColor,
                                        start = Offset(size.width, 0f),
                                        end = Offset(size.width, size.height),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                }
                                .clipToBounds()
                                .drawBehind {
                                    val gutterPx = size.width

                                    val layout = textLayout ?: return@drawBehind
                                    val visibleTop = (scrollState.value - EDITOR_VERTICAL_PADDING.toPx())
                                        .coerceIn(0f, layout.size.height.toFloat())
                                    val visibleBottom = (scrollState.value + size.height - EDITOR_VERTICAL_PADDING.toPx())
                                        .coerceIn(0f, layout.size.height.toFloat())
                                    val firstVisibleLine = layout.getLineForVerticalPosition(visibleTop)
                                    val lastVisibleLine = layout.getLineForVerticalPosition(visibleBottom)
                                    val activeLine = logicalLineAt(lineStarts, editorValue.selection.start)
                                    val labelRight = gutterPx - gutterRightPaddingPx

                                    for (visualLine in firstVisibleLine..lastVisibleLine) {
                                        val lineOffset = layout.getLineStart(visualLine)
                                        val logicalLine = logicalLineAt(lineStarts, lineOffset)
                                        if (lineStarts.getOrNull(logicalLine) != lineOffset) continue
                                        val lineTop = EDITOR_VERTICAL_PADDING.toPx() + layout.getLineTop(visualLine) -
                                            scrollState.value
                                        val marker = lineMarkers[logicalLine]
                                        if (marker != null) {
                                            val markerHeight = (layout.getLineBottom(visualLine) - layout.getLineTop(visualLine))
                                                .coerceAtLeast(2.dp.toPx())
                                            val markerWidth = 3.dp.toPx()
                                            val color = when (marker) {
                                                LineChangeType.ADDED -> addedLineColor
                                                LineChangeType.MODIFIED -> modifiedLineColor
                                                LineChangeType.DELETED -> deletedLineColor
                                            }
                                            if (marker == LineChangeType.DELETED) {
                                                val triangle = Path().apply {
                                                    moveTo(blameColumnWidthPx, lineTop)
                                                    lineTo(blameColumnWidthPx + markerWidth, lineTop + markerHeight / 2)
                                                    lineTo(blameColumnWidthPx, lineTop + markerHeight)
                                                    close()
                                                }
                                                drawPath(triangle, color)
                                            } else {
                                                drawRect(
                                                    color = color,
                                                    topLeft = Offset(blameColumnWidthPx, lineTop),
                                                    size = Size(markerWidth, markerHeight),
                                                )
                                            }
                                        }

                                        (blameDisplayTexts[logicalLine] ?: blameStatusText.takeIf { logicalLine == 0 })?.let { text ->
                                            val blameLayout = textMeasurer.measure(
                                                text = text,
                                                style = blameTextStyle,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                constraints = Constraints(maxWidth = blameTextMaxWidthPx),
                                            )
                                            translate(
                                                left = blameLeftPaddingPx,
                                                top = lineTop,
                                            ) {
                                                blameLayout.multiParagraph.paint(
                                                    drawContext.canvas,
                                                    blameTextColor,
                                                )
                                            }
                                        }

                                        val labelLayout = textMeasurer.measure(
                                            text = "${logicalLine + 1}",
                                            style = lineNumberStyle,
                                        )
                                        val labelColor =
                                            if (logicalLine == activeLine) activeLineNumberColor else lineNumberColor
                                        translate(
                                            left = labelRight - labelLayout.size.width,
                                            top = EDITOR_VERTICAL_PADDING.toPx() + layout.getLineTop(visualLine) -
                                                scrollState.value,
                                        ) {
                                            labelLayout.multiParagraph.paint(drawContext.canvas, labelColor)
                                        }
                                    }
                                },
                        ) {
                            Box(
                                modifier = Modifier
                                    .offset { gitBlameMenuPosition }
                                    .size(0.dp),
                            ) {
                                AppComponents.dropdownMenu(
                                    expanded = isGitBlameMenuExpanded,
                                    onDismissRequest = { isGitBlameMenuExpanded = false },
                                ) {
                                    onToggleGitBlame?.let { toggle ->
                                        AppComponents.menuItem(
                                            text = { Text(blameMenuLabel) },
                                            onClick = {
                                                isGitBlameMenuExpanded = false
                                                toggle()
                                            },
                                            colors = AppColors.menuItemColors(),
                                        )
                                    }
                                }
                            }

                            val hoveredAnnotation = hoveredBlameLine
                                ?.let(blameLines::get)
                                ?.takeIf { !it.uncommitted && it.commitId != null }
                            if (gitBlameEnabled && isBlameTooltipVisible && !isGitBlameMenuExpanded && hoveredAnnotation != null) {
                                gitBlameTooltip(
                                    annotation = hoveredAnnotation,
                                    offset = hoveredBlamePosition,
                                )
                            }
                        }

                        ContextMenuDataProvider(
                            items = {
                                buildList<ContextMenuItem> {
                                    if (onAddSelectionToAgent != null && currentSelection() != null) {
                                        add(
                                            AppContextMenuItem(
                                                label = addSelectionLabel,
                                                icon = Icons.Default.FormatQuote,
                                                shortcut = addSelectionShortcut,
                                                group = AGENT_CONTEXT_MENU_GROUP,
                                            ) { addSelectionToAgent() },
                                        )
                                    }
                                    addAll(fileMenuItems())
                                }
                            },
                        ) {
                            BasicTextField(
                                value = editorValue,
                                onValueChange = { value ->
                                    if (value.text != editorValue.text) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastEditTime > editorConfig.undoGroupingMillis.toLong()) {
                                            undoHistory = undoHistory.appendSnapshot(
                                                editorValue.toHistoryEntry(),
                                                editorConfig.undoHistoryLimit,
                                                editorConfig.undoHistoryMaxChars,
                                            )
                                        }
                                        lastEditTime = now
                                        lastChangeSelection = value.selection
                                        redoHistory = emptyList()
                                        currentSearchMatchIndex = 0
                                    }
                                    editorValue = value
                                    session.updateText(value.text)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .verticalScroll(scrollState)
                                    .horizontalScroll(horizontalScrollState)
                                    .padding(
                                        start = Spacing.small,
                                        end = Spacing.medium,
                                        top = EDITOR_VERTICAL_PADDING,
                                        bottom = EDITOR_VERTICAL_PADDING,
                                    )
                                    .focusRequester(editorFocusRequester)
                                    .onPreviewKeyEvent { event ->
                                        val hasShortcutModifier = event.isCtrlPressed || event.isMetaPressed
                                        if (event.type != KeyEventType.KeyDown || !hasShortcutModifier) {
                                            false
                                        } else {
                                            when {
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

                                                KeyMapManager.AppShortcut.ADD_SELECTION_TO_AGENT.matches(event) ->
                                                    addSelectionToAgent()

                                                else -> false
                                            }
                                        }
                                    },
                                textStyle = editorTextStyle,
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                visualTransformation = visualTransformation,
                                maxLines = Int.MAX_VALUE,
                                onTextLayout = { textLayout = it },
                            )
                        }
                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(scrollState),
                            modifier = Modifier.fillMaxHeight().width(6.dp),
                            style = AppComponents.scrollbarStyle(),
                        )
                    }
                }

                if (horizontalScrollState.maxValue > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                    ) {
                        Spacer(modifier = Modifier.width(gutterWidth))
                        HorizontalScrollbar(
                            adapter = rememberScrollbarAdapter(horizontalScrollState),
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            style = AppComponents.scrollbarStyle(),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
            }
        }
    }
}

internal suspend fun highlightEditorText(
    code: String,
    language: String,
    theme: CodeHighlighter.Theme,
    codeFontFamily: FontFamily,
    maxBytes: Long,
): AnnotatedString? = withContext(Dispatchers.Default) {
    if (code.toByteArray(StandardCharsets.UTF_8).size > maxBytes) {
        null
    } else {
        CodeHighlighter.highlight(code, language, theme, codeFontFamily)
    }
}

internal fun lineStartOffsets(text: String): IntArray {
    val starts = mutableListOf(0)
    text.forEachIndexed { index, char ->
        if (char == '\n') starts += index + 1
    }
    return starts.toIntArray()
}

@Composable
private fun gitBlameTooltip(annotation: VcsBlameLine, offset: IntOffset) {
    val density = LocalDensity.current
    val cursorGapPx = with(density) { 16.dp.roundToPx() }
    Popup(
        offset = offset + IntOffset(cursorGapPx, cursorGapPx),
        properties = PopupProperties(focusable = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.small,
            shadowElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .padding(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                Text(
                    text = "${annotation.commitId.orEmpty().take(8)}  ${annotation.author}",
                    style = AppTextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text = GIT_BLAME_TOOLTIP_DATE_FORMAT.format(Instant.ofEpochSecond(annotation.authorTime)),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (annotation.summary.isNotBlank()) {
                    Text(text = annotation.summary, style = AppTextStyles.caption)
                }
                Text(
                    text = stringResource("agents.editor.gitBlame.openCommitHint"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

internal fun logicalLineAt(lineStarts: IntArray, offset: Int): Int {
    val index = lineStarts.binarySearch(offset)
    return if (index >= 0) index else -index - 2
}

internal data class EditorSearchMatch(
    val start: Int,
    val end: Int,
)

internal data class EditorSearchResults(
    val matches: List<EditorSearchMatch>,
    val isCapped: Boolean,
)

internal fun findEditorSearchMatches(
    text: String,
    query: String,
    caseSensitive: Boolean = false,
    limit: Int,
): EditorSearchResults {
    if (query.isEmpty() || limit <= 0) return EditorSearchResults(emptyList(), isCapped = false)

    val matches = mutableListOf<EditorSearchMatch>()
    var index = 0
    while (index <= text.length - query.length) {
        if (text.regionMatches(index, query, 0, query.length, ignoreCase = !caseSensitive)) {
            if (matches.size == limit) return EditorSearchResults(matches, isCapped = true)
            matches += EditorSearchMatch(index, index + query.length)
            index += query.length
        } else {
            index++
        }
    }
    return EditorSearchResults(matches, isCapped = false)
}

private fun highlightEditorSearchMatches(
    text: AnnotatedString,
    matches: List<EditorSearchMatch>,
    activeIndex: Int,
): AnnotatedString = buildAnnotatedString {
    append(text)
    matches.forEachIndexed { index, match ->
        val background = if (index == activeIndex) ACTIVE_SEARCH_HIGHLIGHT_COLOR else SEARCH_HIGHLIGHT_COLOR
        addStyle(
            SpanStyle(
                background = background,
                color = if (background.luminance() > 0.3f) Color.Black else Color.White,
            ),
            start = match.start,
            end = match.end,
        )
    }
}
