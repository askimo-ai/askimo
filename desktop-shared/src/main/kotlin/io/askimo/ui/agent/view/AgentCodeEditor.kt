/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.translate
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
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.config.AppConfig
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.event.EventSeverity
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.language.CodeLanguage
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.navigation.CodeSymbols
import io.askimo.core.navigation.SymbolHint
import io.askimo.core.run.RunService
import io.askimo.core.search.workspace.TextEdit
import io.askimo.core.search.workspace.WorkspaceReplaceEdits
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.VcsBlameLine
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.model.agentEditorLineRange
import io.askimo.ui.agent.common.model.agentEditorRevealRange
import io.askimo.ui.agent.common.model.lineStartOffsets
import io.askimo.ui.agent.common.model.logicalLineAt
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.agent.common.view.awaitPrimaryClickPosition
import io.askimo.ui.agent.debug.model.BreakpointEntry
import io.askimo.ui.agent.debug.model.BreakpointMarker
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.debug.model.breakpointMarkers
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.state.rememberBreakpointGutterState
import io.askimo.ui.agent.debug.view.BreakpointDot
import io.askimo.ui.agent.debug.view.breakpointGutterCursor
import io.askimo.ui.agent.debug.view.breakpointGutterInput
import io.askimo.ui.agent.debug.view.breakpointGutterTooltips
import io.askimo.ui.agent.debug.view.dot
import io.askimo.ui.agent.debug.view.drawBreakpointDot
import io.askimo.ui.agent.debug.view.drawExecutionArrow
import io.askimo.ui.agent.debug.view.drawExecutionLineBackground
import io.askimo.ui.agent.debug.view.rememberBreakpointDotColors
import io.askimo.ui.agent.debug.view.rememberExecutionLineColors
import io.askimo.ui.agent.format.model.FormatResult
import io.askimo.ui.agent.format.model.ShownFormatFailure
import io.askimo.ui.agent.format.model.formatDocument
import io.askimo.ui.agent.format.model.mapSelectionThroughWhitespaceChange
import io.askimo.ui.agent.format.view.formatProblemBar
import io.askimo.ui.agent.git.model.GitCommitRef
import io.askimo.ui.agent.git.model.gitCommitRef
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.EditorFoldRegion
import io.askimo.ui.agent.model.EditorFoldingTransformation
import io.askimo.ui.agent.model.EditorHistoryEntry
import io.askimo.ui.agent.model.EditorHistoryStep
import io.askimo.ui.agent.model.EditorSearchMatch
import io.askimo.ui.agent.model.EditorSearchResults
import io.askimo.ui.agent.model.appendSnapshot
import io.askimo.ui.agent.model.editorReplaceAllEdits
import io.askimo.ui.agent.model.editorUnderlineSegments
import io.askimo.ui.agent.model.findEditorFoldRegions
import io.askimo.ui.agent.model.findEditorSearchMatches
import io.askimo.ui.agent.model.foldEditImpact
import io.askimo.ui.agent.model.foldEditorText
import io.askimo.ui.agent.model.foldedRegionsContainingSelection
import io.askimo.ui.agent.model.highlightEditorText
import io.askimo.ui.agent.model.mapOffsetThroughEdits
import io.askimo.ui.agent.model.reanchorEditorHighlight
import io.askimo.ui.agent.model.recordEditsInHistory
import io.askimo.ui.agent.model.redoEditorHistory
import io.askimo.ui.agent.model.undoEditorHistory
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.agent.run.model.editorSelectionOf
import io.askimo.ui.agent.state.EditorNavigationHover
import io.askimo.ui.common.AppMode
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

private const val LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_MILLIS = 100L
private const val LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_CHARS = 32 * 1024
private val EDITOR_VERTICAL_PADDING = 8.dp
private val NO_BREAKPOINT_ENTRIES: StateFlow<List<BreakpointEntry>> = MutableStateFlow(emptyList())
private val NO_BREAKPOINT_STATUSES: StateFlow<Map<Breakpoint, BreakpointStatus>> = MutableStateFlow(emptyMap())
private val NO_EXECUTION_POINT: StateFlow<ExecutionPoint?> = MutableStateFlow(null)
internal const val AGENT_EDITOR_GUTTER_TEST_TAG = "agent-editor-gutter"
private val SEARCH_BAR_BUTTON_SIZE = 28.dp
private val SEARCH_BAR_ICON_SIZE = 18.dp
private val GIT_BLAME_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
private val GIT_BLAME_TOOLTIP_DATE_FORMAT =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

@Composable
internal fun agentCodeEditor(
    path: String,
    displayName: String,
    session: AgentWorkspaceDocumentSession,
    openSearchRequest: AgentEditorSearchRequest? = null,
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
    onOpenGitCommit: (GitCommitRef) -> Unit = {},
    onShowGitHistory: (() -> Unit)? = null,
    onCompareWithHead: (() -> Unit)? = null,
    onRevertToHead: (() -> Unit)? = null,
    onAddDiffToAgent: (() -> Unit)? = null,
    canAddDiffToAgent: Boolean = true,
    revealRequest: AgentEditorRevealRequest? = null,
    onRevealHandled: (Long, Boolean) -> Unit = { _, _ -> },
    navigationCommand: AgentEditorNavigationCommand? = null,
    onNavigationCommandHandled: (Long) -> Unit = {},
    formatRequest: Long? = null,
    onFormatRequestHandled: (Long) -> Unit = {},
    onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)? = null,
    onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)? = null,
    onRunTarget: ((File, Int?) -> Unit)? = null,
    onDebugTarget: ((File, Int?) -> Unit)? = null,
    breakpointStore: BreakpointStore? = null,
    executionPoint: StateFlow<ExecutionPoint?>? = null,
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

        !document.isEditable -> {
            // Nothing can be selected in the read-only preview.
            LaunchedEffect(revealRequest?.id) {
                revealRequest?.takeIf { it.path == path }?.let { onRevealHandled(it.id, false) }
            }
            LaunchedEffect(navigationCommand?.id) {
                navigationCommand?.let { onNavigationCommandHandled(it.id) }
            }
            LaunchedEffect(formatRequest) {
                formatRequest?.let(onFormatRequestHandled)
            }
            filePreviewPane(
                path = path,
                displayName = displayName,
                onClose = null,
                modifier = modifier.fillMaxSize(),
            )
        }

        else -> editableDocument(
            path = path,
            session = session,
            document = document,
            openSearchRequest = openSearchRequest,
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
            revealRequest = revealRequest,
            onRevealHandled = onRevealHandled,
            navigationCommand = navigationCommand,
            onNavigationCommandHandled = onNavigationCommandHandled,
            formatRequest = formatRequest,
            onFormatRequestHandled = onFormatRequestHandled,
            onNavigate = onNavigate,
            onPreviewDefinition = onPreviewDefinition,
            onRunTarget = onRunTarget,
            onDebugTarget = onDebugTarget,
            breakpointStore = breakpointStore,
            executionPoint = executionPoint,
            modifier = modifier,
        )
    }
}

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

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun editableDocument(
    path: String,
    session: AgentWorkspaceDocumentSession,
    document: AgentWorkspaceDocumentState,
    openSearchRequest: AgentEditorSearchRequest?,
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
    onOpenGitCommit: (GitCommitRef) -> Unit,
    onShowGitHistory: (() -> Unit)?,
    onCompareWithHead: (() -> Unit)?,
    onRevertToHead: (() -> Unit)?,
    onAddDiffToAgent: (() -> Unit)?,
    canAddDiffToAgent: Boolean,
    revealRequest: AgentEditorRevealRequest?,
    onRevealHandled: (Long, Boolean) -> Unit,
    navigationCommand: AgentEditorNavigationCommand?,
    onNavigationCommandHandled: (Long) -> Unit,
    formatRequest: Long?,
    onFormatRequestHandled: (Long) -> Unit,
    onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)?,
    onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)?,
    onRunTarget: ((File, Int?) -> Unit)?,
    onDebugTarget: ((File, Int?) -> Unit)?,
    breakpointStore: BreakpointStore?,
    executionPoint: StateFlow<ExecutionPoint?>?,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val textState = rememberSaveable(path, saver = TextFieldState.Saver) {
        TextFieldState(document.text, TextRange.Zero)
    }
    var editorText by remember(path) { mutableStateOf(textState.text.toString()) }
    val editorSelection = textState.selection
    val editorLineStarts = remember(editorText) { lineStartOffsets(editorText) }
    var undoHistory by rememberSaveable(path, stateSaver = EDITOR_HISTORY_SAVER) {
        mutableStateOf(emptyList<EditorHistoryEntry>())
    }
    var redoHistory by rememberSaveable(path, stateSaver = EDITOR_HISTORY_SAVER) {
        mutableStateOf(emptyList<EditorHistoryEntry>())
    }
    var isSearchVisible by rememberSaveable(path) { mutableStateOf(false) }
    val searchQueryState = rememberSaveable(path, saver = TextFieldState.Saver) { TextFieldState() }
    val searchQuery = searchQueryState.text.toString()
    var isSearchCaseSensitive by rememberSaveable(path) { mutableStateOf(false) }
    var currentSearchMatchIndex by rememberSaveable(path) { mutableStateOf(0) }
    var isReplaceVisible by rememberSaveable(path) { mutableStateOf(false) }
    val replaceTextState = rememberSaveable(path, saver = TextFieldState.Saver) { TextFieldState() }
    // Any query edit, including undo, starts again from the first match.
    LaunchedEffect(searchQueryState) {
        snapshotFlow { searchQueryState.text.toString() }.drop(1).collect { currentSearchMatchIndex = 0 }
    }
    var lastEditTime by remember(path) { mutableLongStateOf(0L) }
    var lastChangeSelection by remember(path) { mutableStateOf(textState.selection) }
    val editorFocusRequester = remember { FocusRequester() }
    var isGitBlameMenuExpanded by remember(path) { mutableStateOf(false) }
    var gitBlameMenuPosition by remember(path) { mutableStateOf(IntOffset.Zero) }
    var hoveredBlameLine by remember(path) { mutableStateOf<Int?>(null) }
    var hoveredBlamePosition by remember(path) { mutableStateOf(IntOffset.Zero) }
    var isBlameTooltipVisible by remember(path) { mutableStateOf(false) }
    val editorConfig = AppConfig.editor
    val searchFocusRequester = remember { FocusRequester() }
    val replaceFocusRequester = remember { FocusRequester() }
    val language = remember(path) { CodeLanguage.fromFileName(File(path).name) }
    var shownFormatFailure by remember(path) { mutableStateOf<ShownFormatFailure?>(null) }
    var isFormatting by remember(path) { mutableStateOf(false) }
    var shouldSwallowTypedFormatKey by remember { mutableStateOf(false) }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    var isReplaceFieldFocused by remember { mutableStateOf(false) }
    var searchBarFocusRequest by remember(path) { mutableIntStateOf(0) }
    var shouldFocusReplaceField by remember(path) { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val editorHorizontalStartPaddingPx = with(density) { Spacing.small.toPx() }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var textCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // Read through state: the pointer handler below outlives the composition that created it.
    val currentOnNavigate by rememberUpdatedState(onNavigate)
    val navigationLanguage = language?.takeIf { it.isNavigable }
    // Where the context menu was opened, so its navigation items act on the clicked symbol.
    var contextMenuOffset by remember(path) { mutableStateOf<Int?>(null) }
    var contextMenuAnchor by remember(path) { mutableStateOf<IntOffset?>(null) }
    // ⌘/Ctrl-hover underlines the symbol a click would act on and explains the shortcuts.
    val navigationHover = remember(path) { EditorNavigationHover() }
    var isNavigationHintVisible by remember(path) { mutableStateOf(false) }
    var definitionPreview by remember(path) { mutableStateOf<DefinitionPreview?>(null) }
    val currentOnPreviewDefinition by rememberUpdatedState(onPreviewDefinition)
    // Fold plan that produced [textLayout]; composition can briefly be one plan ahead of the layout.
    var layoutFolding by remember {
        mutableStateOf<EditorFoldingTransformation?>(null, referentialEqualityPolicy())
    }
    val foldRegions = remember(editorText, language) {
        findEditorFoldRegions(editorText, language)
    }
    var foldedRegionIds by rememberSaveable(path, stateSaver = FOLDED_REGION_IDS_SAVER) {
        mutableStateOf(emptySet())
    }

    LaunchedEffect(foldRegions) {
        val validRegionIds = foldRegions.mapTo(mutableSetOf(), EditorFoldRegion::id)
        foldedRegionIds = foldedRegionIds.intersect(validRegionIds)
    }

    fun currentSelection(): AgentEditorSelection? = editorSelectionOf(
        path = path,
        text = textState.text.toString(),
        start = textState.selection.start,
        end = textState.selection.end,
    )

    val addSelectionLabel = stringResource("agents.attach.selection.add")
    val addSelectionShortcut = KeyMapManager.AppShortcut.ADD_SELECTION_TO_AGENT.getDisplayString()
    val goToDefinitionLabel = stringResource("menu.go.to.definition")
    val goToDefinitionShortcut = KeyMapManager.AppShortcut.GO_TO_DEFINITION.getDisplayString()
    val findUsagesLabel = stringResource("menu.find.usages")
    val findUsagesShortcut = KeyMapManager.AppShortcut.FIND_USAGES.getDisplayString()
    val formatDocumentLabel = stringResource("menu.format.document")
    val formatDocumentShortcut = KeyMapManager.AppShortcut.FORMAT_DOCUMENT.getDisplayString()
    val runTargets = rememberRunTargets(path, editorText, language, isEnabled = onRunTarget != null)
    val runAtCaretShortcut = KeyMapManager.AppShortcut.RUN_AT_CARET.getDisplayString()
    val toggleBreakpointLabel = stringResource("menu.breakpoint.toggle")
    val disableBreakpointLabel = stringResource("menu.breakpoint.disable")
    val enableBreakpointLabel = stringResource("menu.breakpoint.enable")
    val breakpointFile = remember(path) { File(path) }
    val breakpointGutter = rememberBreakpointGutterState(
        store = breakpointStore.takeIf { RunService.shared.supportsDebug(language) },
        file = breakpointFile,
    )
    val storedBreakpoints by (breakpointStore?.entries ?: NO_BREAKPOINT_ENTRIES).collectAsState()
    val breakpointStatuses by (breakpointStore?.statuses ?: NO_BREAKPOINT_STATUSES).collectAsState()
    val breakpointLines = remember(path, storedBreakpoints, breakpointStatuses, breakpointGutter) {
        if (breakpointGutter == null) {
            emptyMap()
        } else {
            breakpointMarkers(breakpointFile.toPath().toAbsolutePath().normalize(), storedBreakpoints, breakpointStatuses)
        }
    }
    val currentBreakpointStore by rememberUpdatedState(breakpointStore)
    val shownExecutionPoint by (executionPoint ?: NO_EXECUTION_POINT).collectAsState()
    val executionFile = remember(path) { breakpointFile.toPath().toAbsolutePath().normalize() }
    // The 1-based line the program is stopped on in this file, if it is stopped here.
    val executionLine = shownExecutionPoint?.takeIf { it.file == executionFile }?.line
    val executionLineColors = rememberExecutionLineColors()
    // Keeps each breakpoint on its statement as lines are added or removed above it, whatever made the edit.
    LaunchedEffect(path) {
        var previous = editorText
        snapshotFlow { editorText }.collect { current ->
            if (current != previous) currentBreakpointStore?.onTextChanged(breakpointFile, previous, current)
            previous = current
        }
    }
    val fileMenuItems = rememberAgentFileContextMenuItems(
        onAddFileToAgent = onAddFileToAgent,
        canAddFileToAgent = canAddFileToAgent,
        onOpenTerminal = onOpenTerminal,
        file = remember(path) { File(path) },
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

    LaunchedEffect(path, editorText, editorSelection, runTargets) {
        val offset = editorSelection.start.coerceIn(0, editorText.length)
        val lineIndex = logicalLineAt(editorLineStarts, offset).coerceIn(0, editorLineStarts.lastIndex)
        onCursorChange(
            AgentEditorCursor(
                path = path,
                line = lineIndex + 1,
                column = offset - editorLineStarts[lineIndex] + 1,
                selection = currentSelection(),
                offset = offset,
                runTarget = RunService.shared.targetAt(runTargets, offset),
            ),
        )
    }

    fun runAtCaret(): Boolean {
        val run = onRunTarget ?: return false
        val offset = textState.selection.start
        if (RunService.shared.targetAt(runTargets, offset) == null) return false
        run(File(path), offset)
        return true
    }

    LaunchedEffect(document.text, document.isLoaded) {
        if (document.isLoaded && !textState.text.contentEquals(document.text)) {
            val recorded = session.recordedEditChain(textState.text.toString(), document.text)
            if (recorded != null) {
                // Changes such as Replace in Files become undo steps; the caret stays where it was.
                val (history, selection) = recordEditsInHistory(
                    edits = recorded,
                    selection = textState.selection,
                    undoHistory = undoHistory,
                    limit = editorConfig.undoHistoryLimit,
                    maxChars = editorConfig.undoHistoryMaxChars,
                )
                textState.edit {
                    replace(0, length, document.text)
                    this.selection = selection
                }
                undoHistory = history
                lastChangeSelection = selection
                lastEditTime = 0L
                currentSearchMatchIndex = 0
            } else {
                textState.setTextAndPlaceCursorAtEnd(document.text)
                lastChangeSelection = textState.selection
                undoHistory = emptyList()
            }
            editorText = document.text
            redoHistory = emptyList()
        }
    }

    var caretRevealRequest by remember(path) { mutableIntStateOf(0) }
    var handledCaretRevealRequest by remember(path) { mutableIntStateOf(0) }
    var shouldCenterCaretOnReveal by remember(path) { mutableStateOf(false) }

    fun applyHistory(step: EditorHistoryStep) {
        undoHistory = step.undoHistory
        redoHistory = step.redoHistory
        textState.edit {
            replace(0, length, step.value.text)
            selection = step.value.selection
        }
        editorText = step.value.text
        lastChangeSelection = step.value.selection
        session.updateText(step.value.text)
        currentSearchMatchIndex = 0
        lastEditTime = 0L
        caretRevealRequest++
    }

    fun undo() {
        undoEditorHistory(
            current = EditorHistoryEntry(textState.text.toString(), lastChangeSelection),
            undoHistory = undoHistory,
            redoHistory = redoHistory,
            limit = editorConfig.undoHistoryLimit,
            maxChars = editorConfig.undoHistoryMaxChars,
        )?.let { step -> applyHistory(step) }
    }

    fun redo() {
        redoEditorHistory(
            current = EditorHistoryEntry(textState.text.toString(), lastChangeSelection),
            undoHistory = undoHistory,
            redoHistory = redoHistory,
            limit = editorConfig.undoHistoryLimit,
            maxChars = editorConfig.undoHistoryMaxChars,
        )?.let { step -> applyHistory(step) }
    }

    val isDark = AppColors.isCodeBlockDark()
    val highlightTheme = if (isDark) CodeHighlighter.darkTheme() else CodeHighlighter.lightTheme()
    val codeFontFamily = LocalCodeFontFamily.current
    val searchResults = remember(
        editorText,
        searchQuery,
        isSearchCaseSensitive,
        isSearchVisible,
        editorConfig.maxSearchMatches,
    ) {
        if (isSearchVisible) {
            findEditorSearchMatches(
                text = editorText,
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
    LaunchedEffect(editorText, language, highlightTheme, codeFontFamily, maxHighlightBytes) {
        val source = editorText
        if (source.length > LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_CHARS) {
            delay(LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_MILLIS.milliseconds)
        }
        syntaxHighlight = withContext(Dispatchers.Default) {
            highlightEditorText(
                code = source,
                language = language,
                theme = highlightTheme,
                codeFontFamily = codeFontFamily,
                maxBytes = maxHighlightBytes,
            )
        }
    }

    val searchMatchColor = AppColors.searchMatchHighlightColor()
    val navigationUnderlineColor = MaterialTheme.colorScheme.primary
    val activeSearchMatchColor = AppColors.searchActiveMatchHighlightColor()
    val visualSource = remember(
        editorText,
        syntaxHighlight,
        searchResults,
        activeSearchMatchIndex,
        searchMatchColor,
        activeSearchMatchColor,
    ) {
        // Keep the previous highlight (shifted to the edited text) until the fresh one arrives,
        // so typing never briefly renders the document without colors.
        val base = syntaxHighlight
            ?.let { reanchorEditorHighlight(it, editorText) }
            ?: AnnotatedString(editorText)
        if (searchResults.matches.isEmpty()) {
            base
        } else {
            highlightEditorSearchMatches(base, searchResults.matches, activeSearchMatchIndex, searchMatchColor, activeSearchMatchColor)
        }
    }
    val foldPlaceholderStyle = SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val foldingTransformation = remember(visualSource, foldRegions, foldedRegionIds, foldPlaceholderStyle) {
        foldEditorText(
            source = visualSource,
            regions = foldRegions,
            foldedRegionIds = foldedRegionIds,
            placeholderStyle = foldPlaceholderStyle,
        )
    }
    val currentFoldingTransformation by rememberUpdatedState(foldingTransformation)
    val outputTransformation = remember { editorFoldOutputTransformation { currentFoldingTransformation } }

    fun handleUserEdit(buffer: TextFieldBuffer) {
        val changes = buffer.changes
        if (changes.changeCount == 0) return
        val updatedText = buffer.asCharSequence().toString()
        val hasTextChanged = !buffer.originalText.contentEquals(updatedText)
        if (foldingTransformation.replacements.isNotEmpty() && foldingTransformation.sourceText.contentEquals(buffer.originalText)) {
            val (revertEdit, regionIdsToExpand) = foldEditImpact(
                replacements = foldingTransformation.replacements,
                originalSelection = buffer.originalSelection,
                changedRanges = List(changes.changeCount, changes::getOriginalRange),
            )
            if (regionIdsToExpand.isNotEmpty()) foldedRegionIds = foldedRegionIds - regionIdsToExpand
            if (revertEdit) {
                buffer.revertAllChanges()
                return
            }
        }

        if (hasTextChanged) {
            val now = System.currentTimeMillis()
            if (now - lastEditTime > editorConfig.undoGroupingMillis.toLong()) {
                undoHistory = undoHistory.appendSnapshot(
                    EditorHistoryEntry(buffer.originalText.toString(), buffer.originalSelection),
                    editorConfig.undoHistoryLimit,
                    editorConfig.undoHistoryMaxChars,
                )
            }
            lastEditTime = now
            lastChangeSelection = buffer.selection
            editorText = updatedText
            redoHistory = emptyList()
            currentSearchMatchIndex = 0
            session.updateText(updatedText)
        }
    }

    val currentUserEditHandler by rememberUpdatedState<(TextFieldBuffer) -> Unit>(::handleUserEdit)
    val inputTransformation = remember { InputTransformation { currentUserEditHandler(this) } }

    fun expandFoldsForSelection(selection: TextRange) {
        val expandedIds = foldedRegionsContainingSelection(foldRegions, foldedRegionIds, selection)
        if (expandedIds.isNotEmpty()) foldedRegionIds = foldedRegionIds - expandedIds
    }

    /** Selects [range], opening any fold around it, and scrolls it to the middle of the focused editor. */
    fun selectAndReveal(range: TextRange) {
        expandFoldsForSelection(range)
        textState.edit { selection = range }
        shouldCenterCaretOnReveal = true
        caretRevealRequest++
        val _ = runCatching { editorFocusRequester.requestFocus() }
    }

    // Find in Files result: select the match once the editor shows the document's current text.
    LaunchedEffect(revealRequest?.id, editorText, document.text) {
        val request = revealRequest?.takeIf { it.path == path }
        if (request != null && textState.text.contentEquals(document.text)) {
            val endLine = request.endLine
            val range = if (endLine != null) {
                agentEditorLineRange(editorText, startLine = request.line, endLine = endLine)
            } else {
                agentEditorRevealRange(
                    text = editorText,
                    line = request.line,
                    startColumn = request.startColumn,
                    endColumn = request.endColumn,
                    matchedText = request.matchedText,
                )
            }
            if (range != null) selectAndReveal(range)
            onRevealHandled(request.id, range != null)
        }
    }

    // The caret cannot rest inside folded text, so programmatic selections there (undo, reload) open the fold.
    LaunchedEffect(editorSelection, foldRegions, foldedRegionIds) {
        expandFoldsForSelection(editorSelection)
    }

    fun toggleFoldAtLine(line: Int) {
        val region = foldingTransformation.visibleRegions.firstOrNull { it.startLine == line } ?: return
        if (region.id in foldedRegionIds) {
            foldedRegionIds = foldedRegionIds - region.id
            return
        }
        foldedRegionIds = foldedRegionIds + region.id
        if (foldedRegionsContainingSelection(listOf(region), setOf(region.id), textState.selection).isNotEmpty()) {
            textState.edit { selection = TextRange(region.replaceStartOffset) }
        }
    }

    // Like VS Code: Find opens the bar without the replace row unless the bar is already open.
    fun openSearch(replace: Boolean = false) {
        if (!isSearchFieldFocused && !isReplaceFieldFocused) {
            val selection = textState.selection
            val selectedText = textState.text.substring(selection.min, selection.max)
            if (selectedText.isNotEmpty() && '\n' !in selectedText) {
                searchQueryState.setTextAndPlaceCursorAtEnd(selectedText)
                currentSearchMatchIndex = 0
            }
        }
        if (replace) {
            isReplaceVisible = true
        } else if (!isSearchVisible) {
            isReplaceVisible = false
        }
        shouldFocusReplaceField = replace && searchQueryState.text.isNotEmpty()
        isSearchVisible = true
        searchBarFocusRequest++
    }

    LaunchedEffect(openSearchRequest) {
        if (openSearchRequest != null) {
            openSearch(replace = openSearchRequest == AgentEditorSearchRequest.REPLACE)
            onSearchRequestHandled()
        }
    }

    /** The text layout and the fold plan that produced it, or null while the two disagree. */
    fun currentLayout(): Pair<TextLayoutResult, EditorFoldingTransformation>? {
        val layout = textLayout ?: return null
        val folding = layoutFolding ?: return null
        return (layout to folding).takeIf { layout.layoutInput.text.text == folding.text.text }
    }

    /** The bottom-left of the caret at [offset] in window coordinates, where a chooser can open. */
    fun anchorInWindow(offset: Int): IntOffset? {
        val coordinates = textCoordinates?.takeIf { it.isAttached } ?: return null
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
    fun navigationHintAt(pointerInWindow: Offset): SymbolHint? {
        val coordinates = textCoordinates?.takeIf { it.isAttached } ?: return null
        val offset = offsetAt(coordinates.windowToLocal(pointerInWindow)) ?: return null
        return CodeSymbols.hintAt(textState.text, offset, navigationLanguage)
    }

    fun updateNavigationHover() {
        if (currentOnNavigate == null) navigationHover.clear() else navigationHover.update(::navigationHintAt)
    }

    val windowInfo = LocalWindowInfo.current
    // The window's modifiers also change while focus is elsewhere, e.g. ⌘ pressed in the chat input.
    LaunchedEffect(path, windowInfo) {
        snapshotFlow { windowInfo.keyboardModifiers }.collect { modifiers ->
            navigationHover.onModifiers(isPrimaryDown = KeyMapManager.modifierScheme.isPrimaryPressed(modifiers))
            updateNavigationHover()
        }
    }
    val isWindowFocused = windowInfo.isWindowFocused
    LaunchedEffect(isWindowFocused, onNavigate != null) {
        if (!isWindowFocused || onNavigate == null) navigationHover.clear()
    }
    val hoveredSymbol = navigationHover.hint?.symbol
    LaunchedEffect(hoveredSymbol) {
        isNavigationHintVisible = false
        definitionPreview = null
        if (hoveredSymbol != null) {
            delay(EDITOR_TOOLTIP_DELAY_MILLIS.milliseconds)
            isNavigationHintVisible = true
            val hint = navigationHover.hint?.takeIf { it.symbol == hoveredSymbol && it.canGoToDefinition && !it.isDeclaration }
            val preview = currentOnPreviewDefinition
            if (hint != null && preview != null) {
                // A cached answer returns without suspending, so "Searching" is never drawn for it.
                definitionPreview = DefinitionPreview.Searching
                definitionPreview = preview(AgentEditorNavigationTarget(path, textState.text.toString(), hoveredSymbol.start))
            }
        }
    }

    /** Asks for [action] at [offset]; true when navigation is available, even if there is no symbol there. */
    fun navigate(
        action: AgentEditorNavigationAction,
        offset: Int = textState.selection.start,
        anchor: IntOffset? = null,
    ): Boolean {
        val callback = currentOnNavigate ?: return false
        if (isSymbolAt(offset)) {
            callback(action, AgentEditorNavigationTarget(path, textState.text.toString(), offset, anchor ?: anchorInWindow(offset)))
        }
        return true
    }

    LaunchedEffect(navigationCommand?.id) {
        if (navigationCommand != null) {
            onNavigationCommandHandled(navigationCommand.id)
            navigate(navigationCommand.action)
        }
    }

    fun closeSearch() {
        isSearchVisible = false
        isSearchFieldFocused = false
        isReplaceFieldFocused = false
        editorFocusRequester.requestFocus()
    }

    fun toggleReplace() {
        isReplaceVisible = !isReplaceVisible
        if (!isReplaceVisible) isReplaceFieldFocused = false
        shouldFocusReplaceField = isReplaceVisible
        searchBarFocusRequest++
    }

    fun navigateSearch(direction: Int) {
        val matchCount = searchResults.matches.size
        if (matchCount == 0) return
        currentSearchMatchIndex = (activeSearchMatchIndex + direction + matchCount) % matchCount
    }

    /** Replaces the whole text in one undo step, which restores the current text and selection. */
    fun replaceTextAsOneEdit(after: String, selection: TextRange) {
        undoHistory = undoHistory.appendSnapshot(
            EditorHistoryEntry(textState.text.toString(), textState.selection),
            editorConfig.undoHistoryLimit,
            editorConfig.undoHistoryMaxChars,
        )
        redoHistory = emptyList()
        textState.edit {
            replace(0, length, after)
            this.selection = selection
        }
        editorText = after
        lastChangeSelection = selection
        lastEditTime = 0L
        session.updateText(after)
    }

    // Replacing is one undo step, like a single typed edit. Returns the new text, or null when nothing changed.
    fun applySearchReplace(edits: List<TextEdit>, selectionAfter: (String) -> TextRange): String? {
        val before = textState.text.toString()
        val after = WorkspaceReplaceEdits.apply(before, edits)
        if (after == before) return null
        replaceTextAsOneEdit(after, selectionAfter(after))
        return after
    }

    fun applyFormatResult(before: String, result: FormatResult) {
        when (result) {
            is FormatResult.Formatted -> {
                replaceTextAsOneEdit(result.text, mapSelectionThroughWhitespaceChange(before, result.text, textState.selection))
                shownFormatFailure = null
                caretRevealRequest++
            }

            FormatResult.Unchanged -> shownFormatFailure = null

            is FormatResult.Problem -> shownFormatFailure = ShownFormatFailure(before, result)

            FormatResult.Unsafe -> {
                log.warn("Format Document left {} unchanged: the formatter changed more than whitespace", path)
                shownFormatFailure = ShownFormatFailure(before, FormatResult.Unsafe)
            }
        }
    }

    /**
     * Formats the text off the UI thread. Returns false when the language has no formatter, so the key types as usual.
     * A second request while one runs is ignored, and a result is dropped if the text changed in the meantime.
     */
    fun formatEditorText(): Boolean {
        val formatLanguage = language?.takeIf { it.isFormattable } ?: return false
        if (isFormatting) return true
        isFormatting = true
        val before = textState.text.toString()
        scope.launch {
            val result = try {
                withContext(Dispatchers.Default) {
                    try {
                        formatDocument(before, formatLanguage)
                    } catch (e: Exception) {
                        log.warn("Format Document failed for $path", e)
                        FormatResult.Unsafe
                    }
                }
            } finally {
                isFormatting = false
            }
            if (textState.text.contentEquals(before)) applyFormatResult(before, result)
        }
        return true
    }

    LaunchedEffect(formatRequest) {
        if (formatRequest != null) {
            onFormatRequestHandled(formatRequest)
            formatEditorText()
        }
    }

    fun goToFormatProblem(problem: FormatResult.Problem) {
        selectAndReveal(TextRange(problem.offset.coerceIn(0, textState.text.length)))
    }

    fun replaceCurrentMatch() {
        val match = searchResults.matches.getOrNull(activeSearchMatchIndex) ?: return
        val replacement = replaceTextState.text.toString()
        val caret = match.start + replacement.length
        val after = applySearchReplace(listOf(TextEdit(match.start, match.end, replacement))) { TextRange(caret) }
        val nextFrom = if (after == null) match.end else caret
        val matches = findEditorSearchMatches(
            text = after ?: editorText,
            query = searchQueryState.text.toString(),
            caseSensitive = isSearchCaseSensitive,
            limit = editorConfig.maxSearchMatches,
        ).matches
        currentSearchMatchIndex = matches.indexOfFirst { it.start >= nextFrom }.coerceAtLeast(0)
    }

    // Replaces every occurrence, including those past the find bar's match limit.
    fun replaceAllMatches() {
        val edits = editorReplaceAllEdits(
            editorText,
            searchQueryState.text.toString(),
            replaceTextState.text.toString(),
            isSearchCaseSensitive,
        )
        val selection = textState.selection
        applySearchReplace(edits) { after ->
            TextRange(
                mapOffsetThroughEdits(selection.start, edits).coerceIn(0, after.length),
                mapOffsetThroughEdits(selection.end, edits).coerceIn(0, after.length),
            )
        } ?: return
        currentSearchMatchIndex = 0
    }

    LaunchedEffect(isSearchVisible, searchBarFocusRequest) {
        if (isSearchVisible) {
            val target = if (shouldFocusReplaceField && isReplaceVisible) replaceFocusRequester else searchFocusRequester
            shouldFocusReplaceField = false
            val _ = runCatching { target.requestFocus() }
        }
    }

    suspend fun revealActiveSearchMatch() {
        if (!isSearchVisible) return
        val match = searchResults.matches.getOrNull(activeSearchMatchIndex) ?: return

        val hiddenRegionIds = foldedRegionsContainingSelection(
            foldRegions,
            foldedRegionIds,
            TextRange(match.start, match.end),
        )
        if (hiddenRegionIds.isNotEmpty()) {
            foldedRegionIds = foldedRegionIds - hiddenRegionIds
            return
        }

        textState.edit {
            selection = TextRange(match.start.coerceAtMost(length), match.end.coerceAtMost(length))
        }
        val layout = textLayout ?: return
        if (layout.layoutInput.text.text != foldingTransformation.text.text) return
        val displayedOffset = foldingTransformation.offsetMapping.originalToTransformed(match.start)
        val visualLine = layout.getLineForOffset(displayedOffset)
        val scrollTarget = (with(density) { EDITOR_VERTICAL_PADDING.toPx() } + layout.getLineTop(visualLine)).toInt()
        scrollState.animateScrollTo(scrollTarget.coerceAtLeast(0))
    }

    LaunchedEffect(
        isSearchVisible,
        searchQuery,
        isSearchCaseSensitive,
        editorText,
        activeSearchMatchIndex,
        foldedRegionIds,
        foldingTransformation,
    ) {
        revealActiveSearchMatch()
    }

    suspend fun scrollCaretIntoHorizontalView() {
        val layout = textLayout ?: return
        if (layout.layoutInput.text.text != foldingTransformation.text.text) return
        val displayedOffset = foldingTransformation.offsetMapping.originalToTransformed(editorSelection.end)
        val cursorRect = layout.getCursorRect(displayedOffset)
        val cursorStart = cursorRect.left + editorHorizontalStartPaddingPx
        val cursorEnd = cursorRect.right + editorHorizontalStartPaddingPx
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

    LaunchedEffect(
        editorSelection,
        textLayout,
        horizontalScrollState.maxValue,
        horizontalScrollState.viewportSize,
    ) {
        scrollCaretIntoHorizontalView()
    }

    suspend fun revealCaretIfRequested() {
        if (caretRevealRequest == handledCaretRevealRequest) return
        val layout = textLayout ?: return
        val viewportHeight = scrollState.viewportSize
        if (viewportHeight <= 0 || layout.layoutInput.text.text != foldingTransformation.text.text) return
        handledCaretRevealRequest = caretRevealRequest

        val verticalPaddingPx = with(density) { EDITOR_VERTICAL_PADDING.toPx() }
        val displayedOffset = foldingTransformation.offsetMapping.originalToTransformed(textState.selection.end)
        val cursorRect = layout.getCursorRect(displayedOffset)
        val cursorTop = cursorRect.top + verticalPaddingPx
        val cursorBottom = cursorRect.bottom + verticalPaddingPx
        val currentScroll = scrollState.value.toFloat()
        val isCentered = shouldCenterCaretOnReveal
        shouldCenterCaretOnReveal = false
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

    LaunchedEffect(caretRevealRequest, textLayout, scrollState.viewportSize, foldingTransformation) {
        revealCaretIfRequested()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor())
            .onPreviewKeyEvent { event ->
                // On macOS ⇧⌥F also types Ï: AWT sends the character as a separate typed event after the key press.
                val isTypedFormatKey = shouldSwallowTypedFormatKey && event.type == KeyEventType.Unknown
                shouldSwallowTypedFormatKey = false
                if (isTypedFormatKey) {
                    true
                } else if (event.type != KeyEventType.KeyDown) {
                    false
                } else {
                    val shortcut = KeyMapManager.handleKeyEvent(event, AppMode.AGENT)
                    when {
                        shortcut == KeyMapManager.AppShortcut.SEARCH_IN_CHAT -> {
                            openSearch()
                            true
                        }

                        shortcut == KeyMapManager.AppShortcut.REPLACE_IN_EDITOR -> {
                            openSearch(replace = true)
                            true
                        }

                        shortcut == KeyMapManager.AppShortcut.GO_TO_DEFINITION ->
                            !isSearchFieldFocused && !isReplaceFieldFocused && navigate(AgentEditorNavigationAction.GO_TO_DEFINITION)

                        shortcut == KeyMapManager.AppShortcut.FIND_USAGES ->
                            !isSearchFieldFocused && !isReplaceFieldFocused && navigate(AgentEditorNavigationAction.FIND_USAGES)

                        shortcut == KeyMapManager.AppShortcut.FORMAT_DOCUMENT -> {
                            shouldSwallowTypedFormatKey = !isSearchFieldFocused && !isReplaceFieldFocused && formatEditorText()
                            shouldSwallowTypedFormatKey
                        }

                        shortcut == KeyMapManager.AppShortcut.RUN_AT_CARET ->
                            !isSearchFieldFocused && !isReplaceFieldFocused && runAtCaret()

                        shortcut == KeyMapManager.AppShortcut.CLOSE_SEARCH -> if (isSearchVisible) {
                            closeSearch()
                            true
                        } else {
                            false
                        }

                        shortcut == KeyMapManager.AppShortcut.NEXT_SEARCH_RESULT -> if (isSearchVisible && searchResults.matches.isNotEmpty()) {
                            navigateSearch(1)
                            true
                        } else {
                            false
                        }

                        shortcut == KeyMapManager.AppShortcut.PREVIOUS_SEARCH_RESULT -> if (isSearchVisible && searchResults.matches.isNotEmpty()) {
                            navigateSearch(-1)
                            true
                        } else {
                            false
                        }

                        event.key != Key.Enter || !isSearchVisible -> false

                        isSearchFieldFocused -> {
                            navigateSearch(if (event.isShiftPressed) -1 else 1)
                            searchResults.matches.isNotEmpty()
                        }

                        isReplaceVisible && isReplaceFieldFocused -> {
                            val hasMatch = searchResults.matches.isNotEmpty()
                            replaceCurrentMatch()
                            hasMatch
                        }

                        else -> false
                    }
                }
            },
    ) {
        if (isSearchVisible) {
            val caseSensitiveLabel = stringResource("agents.editor.search.case.sensitive")
            // Both fields share one weighted column, so they always have the same width.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .background(AppColors.surfaceColor(AppColors.Elevation.RAISED))
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = ::toggleReplace,
                    modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand).testTag("agent-editor-replace-toggle"),
                ) {
                    Icon(
                        if (isReplaceVisible) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(
                            if (isReplaceVisible) "agents.editor.replace.hide" else "agents.editor.replace.show",
                        ),
                        modifier = Modifier.size(SEARCH_BAR_ICON_SIZE),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                ) {
                    editorSearchField(
                        state = searchQueryState,
                        placeholder = stringResource("agents.editor.search.placeholder"),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(searchFocusRequester)
                            .onFocusChanged { isSearchFieldFocused = it.isFocused }
                            .testTag("agent-editor-search-query"),
                    )
                    if (isReplaceVisible) {
                        editorSearchField(
                            state = replaceTextState,
                            placeholder = stringResource("agents.editor.replace.placeholder"),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(replaceFocusRequester)
                                .onFocusChanged { isReplaceFieldFocused = it.isFocused }
                                .testTag("agent-editor-replace-query"),
                        )
                    }
                }
                // Each control row takes the height of the field beside it.
                Column(
                    modifier = Modifier.fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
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
                            modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand).background(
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
                            modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = stringResource("shortcut.previous.search.result"),
                                modifier = Modifier.size(SEARCH_BAR_ICON_SIZE),
                            )
                        }
                        IconButton(
                            onClick = { navigateSearch(1) },
                            enabled = searchResults.matches.isNotEmpty(),
                            modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = stringResource("shortcut.next.search.result"),
                                modifier = Modifier.size(SEARCH_BAR_ICON_SIZE),
                            )
                        }
                        IconButton(
                            onClick = ::closeSearch,
                            modifier = Modifier.size(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource("shortcut.close.search"),
                                modifier = Modifier.size(SEARCH_BAR_ICON_SIZE),
                            )
                        }
                    }
                    if (isReplaceVisible) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = ::replaceCurrentMatch,
                                enabled = searchResults.matches.isNotEmpty(),
                                modifier = Modifier.height(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand).testTag("agent-editor-replace-one"),
                                contentPadding = PaddingValues(horizontal = Spacing.small),
                            ) {
                                Text(stringResource("agents.editor.replace.one"))
                            }
                            TextButton(
                                onClick = ::replaceAllMatches,
                                enabled = searchResults.matches.isNotEmpty(),
                                modifier = Modifier.height(SEARCH_BAR_BUTTON_SIZE).pointerHoverIcon(PointerIcon.Hand).testTag("agent-editor-replace-all"),
                                contentPadding = PaddingValues(horizontal = Spacing.small),
                            ) {
                                Text(stringResource("agents.editor.replace.all"))
                            }
                        }
                    }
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

        shownFormatFailure?.takeIf { it.text == editorText }?.let { shown ->
            formatProblemBar(
                failure = shown.failure,
                onGoToLine = ::goToFormatProblem,
                onDismiss = { shownFormatFailure = null },
            )
        }

        val contentColor = AppColors.codeBlockContentColor()
        val editorTextStyle = AppTextStyles.editor.copy(color = contentColor)
        val lineNumberColor = contentColor.copy(alpha = 0.4f)
        val activeLineNumberColor = contentColor.copy(alpha = 0.85f)
        val dividerColor = contentColor.copy(alpha = 0.15f)
        val addedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS)
        val modifiedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.WARNING)
        val deletedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.ERROR)
        val lineStarts = editorLineStarts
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
                    VcsBlameLine(it + 1, null, "Not Committed Yet", 0L, "", isUncommitted = true)
                }

                VcsBlame.TooLarge, VcsBlame.Unavailable, null -> emptyMap()
            }
        }
        val blameStatusText = when (gitBlame) {
            VcsBlame.TooLarge -> stringResource("agents.editor.gitBlame.tooLarge")
            VcsBlame.Unavailable -> stringResource("agents.editor.gitBlame.unavailable")
            null -> if (gitBlameEnabled) stringResource("agents.editor.gitBlame.loading") else null
            is VcsBlame.Lines, VcsBlame.NotTracked -> null
        }
        val lineNumberStyle = AppTextStyles.editorGutter
        val blameTextStyle = AppTextStyles.editorGutter
        val blameTextColor = MaterialTheme.colorScheme.onSurfaceVariant
        val uncommittedBlameLabel = stringResource("agents.editor.gitBlame.uncommitted")
        val blameDisplayTexts = remember(blameLines, uncommittedBlameLabel) {
            blameLines.mapValues { (_, annotation) ->
                if (annotation.isUncommitted) {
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
        val foldIndicatorWidth = if (foldingTransformation.visibleRegions.isNotEmpty()) 16.dp else 0.dp
        val numberGutterWidth = remember(lineStarts.size, lineNumberStyle, density, foldIndicatorWidth) {
            val label = "8".repeat(lineStarts.size.toString().length)
            with(density) {
                (
                    textMeasurer.measure(label, lineNumberStyle).size.width.toDp() +
                        gutterHorizontalPadding +
                        foldIndicatorWidth
                    ).coerceAtLeast(if (foldIndicatorWidth > 0.dp) 48.dp else 32.dp)
            }
        }
        val gutterWidth = blameColumnWidth + numberGutterWidth
        // Where the line-number area starts: right of the Git blame column and the fold arrows.
        val numberAreaStartPx = blameColumnWidthPx + with(density) { foldIndicatorWidth.toPx() }
        val breakpointDotColors = rememberBreakpointDotColors()
        val blameMenuLabel = stringResource(
            if (gitBlameEnabled) "agents.editor.gitBlame.hide" else "agents.editor.gitBlame.annotate",
        )
        fun gutterLogicalLineAt(y: Float): Int? {
            val layout = textLayout ?: return null
            val textY = (y + scrollState.value - editorVerticalPaddingPx).coerceIn(0f, layout.size.height.toFloat())
            val displayOffset = layout.getLineStart(layout.getLineForVerticalPosition(textY))
            val sourceOffset = foldingTransformation.offsetMapping.transformedToOriginal(displayOffset)
            val logicalLine = logicalLineAt(lineStarts, sourceOffset)
            return logicalLine.takeIf { lineStarts.getOrNull(it) == sourceOffset }
        }
        fun blameAnnotationAt(position: Offset): VcsBlameLine? {
            if (position.x >= blameColumnWidthPx) return null
            val logicalLine = gutterLogicalLineAt(position.y) ?: return null
            return blameLines[logicalLine]
        }
        LaunchedEffect(hoveredBlameLine, gitBlameEnabled) {
            isBlameTooltipVisible = false
            if (gitBlameEnabled && hoveredBlameLine != null) {
                delay(EDITOR_TOOLTIP_DELAY_MILLIS.milliseconds)
                isBlameTooltipVisible = true
            }
        }
        val blameClickModifier = if (gitBlameEnabled && blameLines.isNotEmpty()) {
            Modifier
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(blameLines, textLayout, lineStarts, blameColumnWidthPx, gitBlame, onOpenGitCommit, onCompareWithHead) {
                    awaitEachGesture {
                        val annotation = awaitPrimaryClickPosition()?.let(::blameAnnotationAt)
                        if (annotation != null) {
                            isBlameTooltipVisible = false
                            if (annotation.isUncommitted) {
                                onCompareWithHead?.invoke()
                            } else {
                                gitCommitRef((gitBlame as? VcsBlame.Lines)?.repoRoot, annotation)?.let(onOpenGitCommit)
                            }
                        }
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
                                .testTag(AGENT_EDITOR_GUTTER_TEST_TAG)
                                .breakpointGutterInput(breakpointGutter, numberAreaStartPx) { y -> gutterLogicalLineAt(y) }
                                .then(
                                    if (onToggleGitBlame != null) {
                                        Modifier.pointerInput(Unit) {
                                            awaitEachGesture {
                                                var event = awaitPointerEvent(PointerEventPass.Initial)
                                                while (event.type != PointerEventType.Press) {
                                                    event = awaitPointerEvent(PointerEventPass.Initial)
                                                }
                                                val change = event.changes.firstOrNull()
                                                if (event.buttons.isSecondaryPressed && change != null) {
                                                    gitBlameMenuPosition = IntOffset(
                                                        change.position.x.roundToInt(),
                                                        change.position.y.roundToInt(),
                                                    )
                                                    isGitBlameMenuExpanded = true
                                                    change.consume()
                                                }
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

                                    val layout = textLayout
                                    if (layout != null) {
                                        val visibleTop = (scrollState.value - EDITOR_VERTICAL_PADDING.toPx())
                                            .coerceIn(0f, layout.size.height.toFloat())
                                        val visibleBottom = (scrollState.value + size.height - EDITOR_VERTICAL_PADDING.toPx())
                                            .coerceIn(0f, layout.size.height.toFloat())
                                        val firstVisibleLine = layout.getLineForVerticalPosition(visibleTop)
                                        val lastVisibleLine = layout.getLineForVerticalPosition(visibleBottom)
                                        val activeLine = logicalLineAt(lineStarts, textState.selection.start)
                                        val labelRight = gutterPx - gutterRightPaddingPx

                                        for (visualLine in firstVisibleLine..lastVisibleLine) {
                                            val displayLineOffset = layout.getLineStart(visualLine)
                                            val lineOffset = foldingTransformation.offsetMapping
                                                .transformedToOriginal(displayLineOffset)
                                            val logicalLine = logicalLineAt(lineStarts, lineOffset)
                                            if (lineStarts.getOrNull(logicalLine) != lineOffset) continue
                                            val lineTop = EDITOR_VERTICAL_PADDING.toPx() + layout.getLineTop(visualLine) -
                                                scrollState.value
                                            val lineBaseline = EDITOR_VERTICAL_PADDING.toPx() +
                                                layout.getLineBaseline(visualLine) - scrollState.value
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
                                                // On the gutter's right border, clear of the line numbers and fold arrows.
                                                val markerLeft = gutterPx - markerWidth
                                                if (marker == LineChangeType.DELETED) {
                                                    val triangle = Path().apply {
                                                        moveTo(markerLeft, lineTop)
                                                        lineTo(gutterPx, lineTop + markerHeight / 2)
                                                        lineTo(markerLeft, lineTop + markerHeight)
                                                        close()
                                                    }
                                                    drawPath(triangle, color)
                                                } else {
                                                    drawRect(
                                                        color = color,
                                                        topLeft = Offset(markerLeft, lineTop),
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
                                                    top = lineBaseline - blameLayout.firstBaseline,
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
                                                top = lineBaseline - labelLayout.firstBaseline,
                                            ) {
                                                labelLayout.multiParagraph.paint(drawContext.canvas, labelColor)
                                            }

                                            val breakpointDot = breakpointLines[logicalLine + 1].dot()
                                                ?: BreakpointDot.HOVER.takeIf { breakpointGutter?.hoveredLine == logicalLine + 1 }
                                            val isExecutionLine = executionLine == logicalLine + 1
                                            if (breakpointDot != null || isExecutionLine) {
                                                val lineMiddle = EDITOR_VERTICAL_PADDING.toPx() +
                                                    (layout.getLineTop(visualLine) + layout.getLineBottom(visualLine)) / 2 -
                                                    scrollState.value
                                                val markerLeft = numberAreaStartPx + 1.dp.toPx()
                                                if (breakpointDot != null) {
                                                    drawBreakpointDot(
                                                        left = markerLeft,
                                                        centerY = lineMiddle,
                                                        dot = breakpointDot,
                                                        colors = breakpointDotColors,
                                                    )
                                                }
                                                if (isExecutionLine) {
                                                    drawExecutionArrow(left = markerLeft, centerY = lineMiddle, color = executionLineColors.arrow)
                                                }
                                            }
                                        }
                                    }
                                },
                        ) {
                            if (breakpointGutter != null) breakpointGutterCursor(breakpointGutter, numberAreaStartPx)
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
                                ?.takeIf { !it.isUncommitted && it.commitId != null }
                            if (gitBlameEnabled && isBlameTooltipVisible && !isGitBlameMenuExpanded && hoveredAnnotation != null) {
                                gitBlameTooltip(
                                    annotation = hoveredAnnotation,
                                    offset = hoveredBlamePosition,
                                )
                            }
                            if (breakpointGutter != null) breakpointGutterTooltips(breakpointGutter, breakpointLines)

                            val arrowLayout = textLayout
                            val arrowFolding = layoutFolding
                            val laidOutRegions = arrowFolding?.run { visibleRegions.associateBy(EditorFoldRegion::id) }.orEmpty()
                            val laidOutRegionsByLine = arrowFolding?.run { visibleRegions.associateBy(EditorFoldRegion::startLine) }.orEmpty()
                            for (region in foldingTransformation.visibleRegions) {
                                // Editing a block's header line changes its id, so fall back to its line.
                                val laidOutRegion = laidOutRegions[region.id] ?: laidOutRegionsByLine[region.startLine]
                                if (arrowLayout == null || arrowFolding == null || laidOutRegion == null) continue
                                val displayedOffset = arrowFolding.offsetMapping
                                    .originalToTransformed(laidOutRegion.startOffset)
                                val visualLine = arrowLayout.getLineForOffset(displayedOffset)
                                val lineTop = editorVerticalPaddingPx + arrowLayout.getLineTop(visualLine) -
                                    scrollState.value
                                val lineHeight = arrowLayout.getLineBottom(visualLine) - arrowLayout.getLineTop(visualLine)
                                val isOffscreen = lineTop + lineHeight < 0f || lineTop > scrollState.viewportSize.toFloat()
                                if (!isOffscreen) {
                                    val isCollapsed = region.id in foldedRegionIds
                                    val actionLabel = stringResource(
                                        if (isCollapsed) {
                                            "agents.editor.fold.expand"
                                        } else {
                                            "agents.editor.fold.collapse"
                                        },
                                    )
                                    Box(
                                        modifier = Modifier
                                            .offset {
                                                IntOffset(
                                                    blameColumnWidthPx.roundToInt(),
                                                    lineTop.roundToInt(),
                                                )
                                            }
                                            .size(
                                                width = foldIndicatorWidth,
                                                height = with(density) {
                                                    lineHeight.toDp().coerceAtLeast(foldIndicatorWidth)
                                                },
                                            )
                                            .semantics {
                                                contentDescription = actionLabel
                                                role = Role.Button
                                            }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(interactionSource = null, indication = null) {
                                                toggleFoldAtLine(region.startLine)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (isCollapsed) {
                                                Icons.AutoMirrored.Filled.KeyboardArrowRight
                                            } else {
                                                Icons.Default.KeyboardArrowDown
                                            },
                                            contentDescription = null,
                                            tint = lineNumberColor,
                                        )
                                    }
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .drawBehind {
                                    val line = executionLine
                                    val current = if (line == null) null else currentLayout()
                                    if (line != null && current != null) {
                                        executionLineSpan(current.first, current.second, editorLineStarts, editorText.length, line)
                                            ?.let { (top, bottom) ->
                                                val shift = EDITOR_VERTICAL_PADDING.toPx() - scrollState.value
                                                drawExecutionLineBackground(top + shift, bottom + shift, executionLineColors.line)
                                            }
                                    }
                                },
                        ) {
                            ContextMenuDataProvider(
                                items = {
                                    buildList<ContextMenuItem> {
                                        val menuOffset = contextMenuOffset ?: textState.selection.start
                                        val runTarget = RunService.shared.targetAt(runTargets, menuOffset)
                                        if (onRunTarget != null && runTarget != null) {
                                            add(
                                                AppContextMenuItem(
                                                    label = LocalizationManager.getString("menu.run.target", runTarget.displayName),
                                                    icon = Icons.Default.PlayArrow,
                                                    shortcut = runAtCaretShortcut,
                                                    group = RUN_CONTEXT_MENU_GROUP,
                                                ) { onRunTarget(File(path), menuOffset) },
                                            )
                                        }
                                        if (onDebugTarget != null && runTarget != null && RunService.shared.supportsDebug(runTarget.language)) {
                                            add(
                                                AppContextMenuItem(
                                                    label = LocalizationManager.getString("menu.debug.target", runTarget.displayName),
                                                    icon = Icons.Default.BugReport,
                                                    group = RUN_CONTEXT_MENU_GROUP,
                                                ) { onDebugTarget(File(path), menuOffset) },
                                            )
                                        }
                                        if (breakpointGutter != null) {
                                            val menuLine = logicalLineAt(editorLineStarts, menuOffset) + 1
                                            add(
                                                AppContextMenuItem(
                                                    label = toggleBreakpointLabel,
                                                    icon = Icons.Default.FiberManualRecord,
                                                    group = RUN_CONTEXT_MENU_GROUP,
                                                ) { breakpointGutter.toggle(menuLine) },
                                            )
                                            val marker = breakpointLines[menuLine]
                                            if (marker != null) {
                                                val isDisabled = marker == BreakpointMarker.DISABLED
                                                add(
                                                    AppContextMenuItem(
                                                        label = if (isDisabled) enableBreakpointLabel else disableBreakpointLabel,
                                                        icon = if (isDisabled) Icons.Default.CheckCircle else Icons.Default.Block,
                                                        group = RUN_CONTEXT_MENU_GROUP,
                                                    ) { breakpointGutter.setEnabled(menuLine, isEnabled = isDisabled) },
                                                )
                                            }
                                        }
                                        if (onNavigate != null && isSymbolAt(menuOffset)) {
                                            val anchor = contextMenuAnchor.takeIf { contextMenuOffset != null }
                                            add(
                                                AppContextMenuItem(
                                                    label = goToDefinitionLabel,
                                                    icon = Icons.AutoMirrored.Filled.CallMade,
                                                    shortcut = goToDefinitionShortcut,
                                                    group = NAVIGATION_CONTEXT_MENU_GROUP,
                                                ) { navigate(AgentEditorNavigationAction.GO_TO_DEFINITION, menuOffset, anchor) },
                                            )
                                            add(
                                                AppContextMenuItem(
                                                    label = findUsagesLabel,
                                                    icon = Icons.AutoMirrored.Filled.ManageSearch,
                                                    shortcut = findUsagesShortcut,
                                                    group = NAVIGATION_CONTEXT_MENU_GROUP,
                                                ) { navigate(AgentEditorNavigationAction.FIND_USAGES, menuOffset, anchor) },
                                            )
                                        }
                                        if (language?.isFormattable == true) {
                                            add(
                                                AppContextMenuItem(
                                                    label = formatDocumentLabel,
                                                    icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                                                    shortcut = formatDocumentShortcut,
                                                    group = FORMAT_CONTEXT_MENU_GROUP,
                                                ) { formatEditorText() },
                                            )
                                        }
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
                                    state = textState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(scrollState)
                                        .horizontalScroll(horizontalScrollState)
                                        .padding(
                                            start = Spacing.small,
                                            end = Spacing.medium,
                                            top = EDITOR_VERTICAL_PADDING,
                                            bottom = EDITOR_VERTICAL_PADDING,
                                        )
                                        .onGloballyPositioned { coordinates ->
                                            textCoordinates = coordinates
                                            // Scrolling moves the text under a pointer that stands still.
                                            updateNavigationHover()
                                        }
                                        .drawWithContent {
                                            drawContent()
                                            // Drawn over the text rather than styled into it, so hovering never re-lays out the document.
                                            val symbol = navigationHover.hint?.symbol
                                            val symbolLayout = if (symbol == null) null else currentLayout()
                                            if (symbol != null && symbolLayout != null) {
                                                val (layout, folding) = symbolLayout
                                                val mapping = folding.offsetMapping
                                                editorUnderlineSegments(
                                                    layout,
                                                    mapping.originalToTransformed(symbol.start),
                                                    mapping.originalToTransformed(symbol.end),
                                                    gap = 2.dp.toPx(),
                                                ).forEach { segment ->
                                                    drawLine(
                                                        color = navigationUnderlineColor,
                                                        start = Offset(segment.left, segment.y),
                                                        end = Offset(segment.right, segment.y),
                                                        strokeWidth = 1.dp.toPx(),
                                                    )
                                                }
                                            }
                                        }
                                        .then(
                                            if (onNavigate != null) {
                                                Modifier
                                                    .pointerHoverIcon(
                                                        if (navigationHover.hint != null) PointerIcon.Hand else PointerIcon.Text,
                                                        overrideDescendants = true,
                                                    )
                                                    .pointerInput(path) {
                                                        awaitPointerEventScope {
                                                            while (true) {
                                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                                val position = event.changes.firstOrNull()?.position
                                                                val coordinates = textCoordinates?.takeIf { it.isAttached }
                                                                navigationHover.onPointer(
                                                                    positionInWindow = position
                                                                        ?.takeIf { event.type != PointerEventType.Exit }
                                                                        ?.let { coordinates?.localToWindow(it) },
                                                                    isButtonPressed = event.buttons.areAnyPressed,
                                                                )
                                                                updateNavigationHover()
                                                            }
                                                        }
                                                    }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        // Remembers where a right-click landed, for the menu's navigation and Run items.
                                        .then(
                                            if (onNavigate != null || onRunTarget != null) {
                                                Modifier
                                                    .pointerInput(path) {
                                                        awaitEachGesture {
                                                            var event = awaitPointerEvent(PointerEventPass.Initial)
                                                            while (event.type != PointerEventType.Press) {
                                                                event = awaitPointerEvent(PointerEventPass.Initial)
                                                            }
                                                            val change = event.changes.firstOrNull()
                                                            if (change != null) {
                                                                val offset = offsetAt(change.position)
                                                                val anchor = textCoordinates?.takeIf { it.isAttached }?.run {
                                                                    val point = localToWindow(change.position)
                                                                    IntOffset(point.x.roundToInt(), point.y.roundToInt())
                                                                }
                                                                when {
                                                                    event.buttons.isSecondaryPressed -> {
                                                                        contextMenuOffset = offset
                                                                        contextMenuAnchor = anchor
                                                                    }

                                                                    currentOnNavigate != null &&
                                                                        event.buttons.isPrimaryPressed &&
                                                                        event.keyboardModifiers.isNavigationClick() &&
                                                                        offset != null &&
                                                                        isSymbolAt(offset) -> {
                                                                        contextMenuOffset = null
                                                                        change.consume()
                                                                        navigate(AgentEditorNavigationAction.GO_TO_DEFINITION, offset, anchor)
                                                                    }

                                                                    else -> contextMenuOffset = null
                                                                }
                                                            }
                                                        }
                                                    }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .focusRequester(editorFocusRequester)
                                        .testTag("agent-editor-text")
                                        .onPreviewKeyEvent { event ->
                                            navigationHover.onKey(
                                                isPrimaryModifierKey = event.key in KeyMapManager.modifierScheme.primaryModifierKeys,
                                                isKeyDown = event.type == KeyEventType.KeyDown,
                                            )
                                            updateNavigationHover()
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
                                    inputTransformation = inputTransformation,
                                    textStyle = editorTextStyle,
                                    onTextLayout = { getResult ->
                                        val layout = getResult()
                                        textLayout = layout
                                        layoutFolding = currentFoldingTransformation.takeIf {
                                            layout?.run { layoutInput.text.text } == it.text.text
                                        }
                                        updateNavigationHover()
                                    },
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    outputTransformation = outputTransformation,
                                )
                            }

                            for ((regionId, placeholderOffset) in foldingTransformation.placeholderOffsets) {
                                val region = foldingTransformation.visibleRegions.firstOrNull { it.id == regionId }
                                val layout = textLayout
                                if (region == null || layout == null || layout.layoutInput.text.text != foldingTransformation.text.text) continue
                                val bounds = layout.getBoundingBox(placeholderOffset)
                                val expandLabel = stringResource("agents.editor.fold.expand")
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                (
                                                    editorHorizontalStartPaddingPx + bounds.left -
                                                        horizontalScrollState.value
                                                    ).roundToInt(),
                                                (
                                                    editorVerticalPaddingPx + bounds.top -
                                                        scrollState.value
                                                    ).roundToInt(),
                                            )
                                        }
                                        .size(
                                            width = with(density) { bounds.width.toDp().coerceAtLeast(8.dp) },
                                            height = with(density) { bounds.height.toDp().coerceAtLeast(16.dp) },
                                        )
                                        .semantics {
                                            contentDescription = expandLabel
                                            role = Role.Button
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(interactionSource = null, indication = null) {
                                            foldedRegionIds = foldedRegionIds - region.id
                                            textState.edit {
                                                selection = TextRange(region.hiddenStartOffset.coerceAtMost(length))
                                            }
                                            editorFocusRequester.requestFocus()
                                        },
                                )
                            }

                            val navigationHint = navigationHover.hint
                            val navigationPointer = navigationHover.pointerInWindow
                            if (isNavigationHintVisible && navigationHint != null && navigationPointer != null) {
                                navigationHintTooltip(
                                    hint = navigationHint,
                                    pointerInWindow = IntOffset(navigationPointer.x.roundToInt(), navigationPointer.y.roundToInt()),
                                    definitionPreview = definitionPreview,
                                )
                            }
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

private const val NAVIGATION_CONTEXT_MENU_GROUP = "navigation"
private const val FORMAT_CONTEXT_MENU_GROUP = "format"
private const val RUN_CONTEXT_MENU_GROUP = "run"

/** ⌘-click on macOS and Ctrl-click elsewhere goes to the definition, as in IntelliJ and VS Code. */
private fun PointerKeyboardModifiers.isNavigationClick(): Boolean = KeyMapManager.modifierScheme.isPrimaryPressed(this)

@Composable
private fun gitBlameTooltip(annotation: VcsBlameLine, offset: IntOffset) {
    val density = LocalDensity.current
    val cursorGapPx = with(density) { 16.dp.roundToPx() }
    Popup(
        offset = offset + IntOffset(cursorGapPx, cursorGapPx),
        properties = PopupProperties(focusable = false),
    ) {
        editorTooltipSurface {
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

private fun highlightEditorSearchMatches(
    text: AnnotatedString,
    matches: List<EditorSearchMatch>,
    activeIndex: Int,
    matchColor: Color,
    activeMatchColor: Color,
): AnnotatedString = buildAnnotatedString {
    append(text)
    matches.forEachIndexed { index, match ->
        // Translucent backgrounds keep the syntax colors of the matched text readable.
        val background = if (index == activeIndex) activeMatchColor else matchColor
        addStyle(SpanStyle(background = background), start = match.start, end = match.end)
    }
}

/** A single-line outlined field, shorter than Material's 56dp OutlinedTextField, for the search bar. */
@Composable
private fun editorSearchField(
    state: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val colors = AppColors.outlinedTextFieldColors()
    BasicTextField(
        state = state,
        modifier = modifier,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = AppTextStyles.body.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(colors.cursorColor),
        interactionSource = interactionSource,
        decorator = OutlinedTextFieldDefaults.decorator(
            state = state,
            enabled = true,
            lineLimits = TextFieldLineLimits.SingleLine,
            outputTransformation = null,
            interactionSource = interactionSource,
            placeholder = { Text(placeholder, style = AppTextStyles.body) },
            colors = colors,
            contentPadding = PaddingValues(horizontal = Spacing.small, vertical = 6.dp),
            container = {
                OutlinedTextFieldDefaults.Container(
                    enabled = true,
                    isError = false,
                    interactionSource = interactionSource,
                    colors = colors,
                )
            },
        ),
    )
}
