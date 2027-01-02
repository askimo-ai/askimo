/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import io.askimo.core.config.AppConfig
import io.askimo.core.language.CodeLanguage
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.diff.LineChange
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.model.lineStartOffsets
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.format.view.formatProblemBar
import io.askimo.ui.agent.git.model.GitCommitRef
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.EditorFoldRegion
import io.askimo.ui.agent.model.EditorFoldingTransformation
import io.askimo.ui.agent.model.EditorSearchMatch
import io.askimo.ui.agent.model.EditorSearchResults
import io.askimo.ui.agent.model.findEditorFoldRegions
import io.askimo.ui.agent.model.findEditorSearchMatches
import io.askimo.ui.agent.model.foldEditorText
import io.askimo.ui.agent.model.highlightEditorText
import io.askimo.ui.agent.model.reanchorEditorHighlight
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalCodeFontFamily
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.CodeHighlighter
import io.askimo.ui.common.ui.filePreviewPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

private const val LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_MILLIS = 100L
private const val LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_CHARS = 32 * 1024
internal val EDITOR_VERTICAL_PADDING = 8.dp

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
    shouldHighlightLineChanges: Boolean = false,
    agentHunkActions: AgentHunkActions? = null,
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
            shouldHighlightLineChanges = shouldHighlightLineChanges,
            agentHunkActions = agentHunkActions,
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

@Composable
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
    shouldHighlightLineChanges: Boolean,
    agentHunkActions: AgentHunkActions?,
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
    val editor = rememberAgentEditorController(
        path = path,
        session = session,
        initialText = document.text,
        onAddSelectionToAgent = onAddSelectionToAgent,
        onRunTarget = onRunTarget,
        onNavigate = onNavigate,
        onPreviewDefinition = onPreviewDefinition,
    )
    val debug = rememberEditorDebugMarkers(path, editor.language, editor, breakpointStore, executionPoint)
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
    editorDocumentEffects(editor, document, onCursorChange)
    editorRequestEffects(
        editor = editor,
        document = document,
        revealRequest = revealRequest,
        onRevealHandled = onRevealHandled,
        openSearchRequest = openSearchRequest,
        onSearchRequestHandled = onSearchRequestHandled,
        navigationCommand = navigationCommand,
        onNavigationCommandHandled = onNavigationCommandHandled,
        formatRequest = formatRequest,
        onFormatRequestHandled = onFormatRequestHandled,
    )
    editorNavigationHoverEffects(editor, isNavigationAvailable = onNavigate != null)
    editorScrollEffects(editor)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor())
            .onPreviewKeyEvent(editor::onEditorPreviewKey),
    ) {
        if (editor.state.isSearchVisible) editorSearchBar(editor)
        editorNotices(editor, session, document)
        editorBody(
            editor = editor,
            gutterModel = rememberEditorGutterModel(editor, lineChanges, gitBlame, gitBlameEnabled),
            shouldHighlightLineChanges = shouldHighlightLineChanges,
            agentHunkActions = agentHunkActions,
            debug = debug,
            blame = EditorGitBlameActions(
                isEnabled = gitBlameEnabled,
                gitBlame = gitBlame,
                onToggle = onToggleGitBlame,
                onOpenCommit = onOpenGitCommit,
                onCompareWithHead = onCompareWithHead,
            ),
            menuActions = EditorTextMenuActions(
                onRunTarget = onRunTarget,
                onDebugTarget = onDebugTarget,
                canAddSelectionToAgent = onAddSelectionToAgent != null,
                fileMenuItems = fileMenuItems,
            ),
        )
    }
}

/** Builds the editor's controller from its remembered state and the values derived from the current text. */
@Composable
private fun rememberAgentEditorController(
    path: String,
    session: AgentWorkspaceDocumentSession,
    initialText: String,
    onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)?,
    onRunTarget: ((File, Int?) -> Unit)?,
    onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)?,
    onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)?,
): AgentEditorController {
    val editorConfig = AppConfig.editor
    val state = rememberAgentEditorState(path, initialText, editorConfig.isSoftWrapDefault(path))
    val language = remember(path) { CodeLanguage.fromFileName(File(path).name) }
    val editorText = state.editorText
    val editorLineStarts = remember(editorText) { lineStartOffsets(editorText) }
    val foldRegions = remember(editorText, language) { findEditorFoldRegions(editorText, language) }
    val searchResults = remember(
        editorText,
        state.searchQuery,
        state.isSearchCaseSensitive,
        state.isSearchVisible,
        editorConfig.maxSearchMatches,
    ) {
        editorSearchResults(state, editorConfig.maxSearchMatches)
    }
    val activeSearchMatchIndex = state.currentSearchMatchIndex.coerceIn(
        minimumValue = 0,
        maximumValue = (searchResults.matches.size - 1).coerceAtLeast(0),
    )
    val density = LocalDensity.current
    return AgentEditorController(
        path = path,
        state = state,
        session = session,
        language = language,
        editorConfig = editorConfig,
        scope = rememberCoroutineScope(),
        density = density,
        editorLineStarts = editorLineStarts,
        runTargets = rememberRunTargets(path, editorText, language, isEnabled = onRunTarget != null),
        foldRegions = foldRegions,
        searchResults = searchResults,
        activeSearchMatchIndex = activeSearchMatchIndex,
        foldingTransformation = rememberEditorFolding(state, language, foldRegions, searchResults, activeSearchMatchIndex),
        editorHorizontalStartPaddingPx = with(density) { Spacing.small.toPx() },
        currentOnNavigate = rememberUpdatedState(onNavigate),
        currentOnPreviewDefinition = rememberUpdatedState(onPreviewDefinition),
        onAddSelectionToAgent = onAddSelectionToAgent,
        onRunTarget = onRunTarget,
    )
}

private fun editorSearchResults(state: AgentEditorState, maxSearchMatches: Int): EditorSearchResults = if (state.isSearchVisible) {
    findEditorSearchMatches(
        text = state.editorText,
        query = state.searchQuery,
        caseSensitive = state.isSearchCaseSensitive,
        limit = maxSearchMatches,
    )
} else {
    EditorSearchResults(emptyList(), isCapped = false)
}

/** Highlights the text off the UI thread, marks the find matches and folds the collapsed blocks. */
@Composable
private fun rememberEditorFolding(
    state: AgentEditorState,
    language: CodeLanguage?,
    foldRegions: List<EditorFoldRegion>,
    searchResults: EditorSearchResults,
    activeSearchMatchIndex: Int,
): EditorFoldingTransformation {
    val highlightTheme = if (AppColors.isCodeBlockDark()) CodeHighlighter.darkTheme() else CodeHighlighter.lightTheme()
    val codeFontFamily = LocalCodeFontFamily.current
    val maxHighlightBytes = AppConfig.editor.maxSyntaxHighlightFileSizeKb * 1024L
    val editorText = state.editorText
    LaunchedEffect(editorText, language, highlightTheme, codeFontFamily, maxHighlightBytes) {
        val source = editorText
        if (source.length > LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_CHARS) {
            delay(LARGE_DOCUMENT_HIGHLIGHT_DEBOUNCE_MILLIS.milliseconds)
        }
        state.syntaxHighlight = withContext(Dispatchers.Default) {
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
    val activeSearchMatchColor = AppColors.searchActiveMatchHighlightColor()
    val syntaxHighlight = state.syntaxHighlight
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
        highlightEditorSearchMatches(base, searchResults.matches, activeSearchMatchIndex, searchMatchColor, activeSearchMatchColor)
    }
    val foldPlaceholderStyle = SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val foldedRegionIds = state.foldedRegionIds
    return remember(visualSource, foldRegions, foldedRegionIds, foldPlaceholderStyle) {
        foldEditorText(
            source = visualSource,
            regions = foldRegions,
            foldedRegionIds = foldedRegionIds,
            placeholderStyle = foldPlaceholderStyle,
        )
    }
}

/** Bars above the text: the file changed on disk, saving failed, or formatting found a problem. */
@Composable
private fun editorNotices(
    editor: AgentEditorController,
    session: AgentWorkspaceDocumentSession,
    document: AgentWorkspaceDocumentState,
) {
    val scope = rememberCoroutineScope()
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

    val state = editor.state
    state.shownFormatFailure?.takeIf { it.text == state.editorText }?.let { shown ->
        formatProblemBar(
            failure = shown.failure,
            onGoToLine = editor::goToFormatProblem,
            onDismiss = { state.shownFormatFailure = null },
        )
    }
}

/** The gutter, the text and the scrollbars. */
@Composable
private fun ColumnScope.editorBody(
    editor: AgentEditorController,
    gutterModel: EditorGutterModel,
    shouldHighlightLineChanges: Boolean,
    agentHunkActions: AgentHunkActions?,
    debug: EditorDebugMarkers,
    blame: EditorGitBlameActions,
    menuActions: EditorTextMenuActions,
) {
    val state = editor.state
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
                    editorGutter(editor, gutterModel, debug, blame, agentHunkActions)
                    editorTextArea(
                        editor = editor,
                        debug = debug,
                        changedLines = if (shouldHighlightLineChanges) gutterModel.lineMarkers else emptyMap(),
                        menuActions = menuActions,
                        textStyle = AppTextStyles.editor.copy(color = AppColors.codeBlockContentColor()),
                        modifier = Modifier.weight(1f),
                    )
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(state.scrollState),
                        modifier = Modifier.fillMaxHeight().width(6.dp),
                        style = AppComponents.scrollbarStyle(),
                    )
                }
            }

            if (!state.isSoftWrapEnabled && state.horizontalScrollState.maxValue > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                ) {
                    Spacer(modifier = Modifier.width(gutterModel.gutterWidth))
                    HorizontalScrollbar(
                        adapter = rememberScrollbarAdapter(state.horizontalScrollState),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        style = AppComponents.scrollbarStyle(),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
            }
        }
    }
}

private fun highlightEditorSearchMatches(
    text: AnnotatedString,
    matches: List<EditorSearchMatch>,
    activeIndex: Int,
    matchColor: Color,
    activeMatchColor: Color,
): AnnotatedString = if (matches.isEmpty()) {
    text
} else {
    buildAnnotatedString {
        append(text)
        matches.forEachIndexed { index, match ->
            // Translucent backgrounds keep the syntax colors of the matched text readable.
            val background = if (index == activeIndex) activeMatchColor else matchColor
            addStyle(SpanStyle(background = background), start = match.start, end = match.end)
        }
    }
}
