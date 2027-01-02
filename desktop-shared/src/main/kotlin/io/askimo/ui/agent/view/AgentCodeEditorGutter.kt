/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.event.EventSeverity
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunService
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.VcsBlameLine
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.ui.agent.common.model.logicalLineAt
import io.askimo.ui.agent.common.view.awaitPrimaryClickPosition
import io.askimo.ui.agent.debug.model.BreakpointEntry
import io.askimo.ui.agent.debug.model.BreakpointMarker
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.debug.model.breakpointMarkers
import io.askimo.ui.agent.debug.state.BreakpointGutterState
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.state.rememberBreakpointGutterState
import io.askimo.ui.agent.debug.view.BreakpointDot
import io.askimo.ui.agent.debug.view.BreakpointDotColors
import io.askimo.ui.agent.debug.view.ExecutionLineColors
import io.askimo.ui.agent.debug.view.breakpointGutterCursor
import io.askimo.ui.agent.debug.view.breakpointGutterInput
import io.askimo.ui.agent.debug.view.breakpointGutterTooltips
import io.askimo.ui.agent.debug.view.dot
import io.askimo.ui.agent.debug.view.drawBreakpointDot
import io.askimo.ui.agent.debug.view.drawExecutionArrow
import io.askimo.ui.agent.debug.view.rememberBreakpointDotColors
import io.askimo.ui.agent.debug.view.rememberExecutionLineColors
import io.askimo.ui.agent.git.model.GitCommitRef
import io.askimo.ui.agent.git.model.gitCommitRef
import io.askimo.ui.agent.model.EditorFoldRegion
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

internal const val AGENT_EDITOR_GUTTER_TEST_TAG = "agent-editor-gutter"
private val NO_BREAKPOINT_ENTRIES: StateFlow<List<BreakpointEntry>> = MutableStateFlow(emptyList())
private val NO_BREAKPOINT_STATUSES: StateFlow<Map<Breakpoint, BreakpointStatus>> = MutableStateFlow(emptyMap())
private val NO_EXECUTION_POINT: StateFlow<ExecutionPoint?> = MutableStateFlow(null)
private val GIT_BLAME_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
private val GIT_BLAME_TOOLTIP_DATE_FORMAT =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
private val GIT_BLAME_COLUMN_WIDTH = 160.dp
private val FOLD_INDICATOR_WIDTH = 16.dp

/** The change marker of each 0-based line; a deletion is shown on the line after it, or the last line. */
internal fun editorLineMarkers(lineChanges: List<LineChange>, lineCount: Int): Map<Int, LineChangeType> = buildMap {
    lineChanges.forEach { change ->
        when (change.type) {
            LineChangeType.ADDED, LineChangeType.MODIFIED -> {
                for (line in change.startLine until change.endLine) put(line, change.type)
            }

            LineChangeType.DELETED -> put(change.startLine.coerceAtMost(lineCount - 1).coerceAtLeast(0), change.type)
        }
    }
}

/** The blame annotation of each 0-based line; every line of an untracked file is uncommitted. */
internal fun editorBlameLines(gitBlame: VcsBlame?, lineCount: Int): Map<Int, VcsBlameLine> = when (gitBlame) {
    is VcsBlame.Lines -> gitBlame.lines.associateBy { it.lineNumber - 1 }

    VcsBlame.NotTracked -> (0 until lineCount).associateWith {
        VcsBlameLine(it + 1, null, "Not Committed Yet", 0L, "", isUncommitted = true)
    }

    VcsBlame.TooLarge, VcsBlame.Unavailable, null -> emptyMap()
}

/** The gutter text of each blamed line: its date and author, or [uncommittedLabel]. */
internal fun editorBlameDisplayTexts(blameLines: Map<Int, VcsBlameLine>, uncommittedLabel: String): Map<Int, String> = blameLines.mapValues { (_, annotation) ->
    if (annotation.isUncommitted) {
        uncommittedLabel
    } else {
        "${GIT_BLAME_DATE_FORMAT.format(Instant.ofEpochSecond(annotation.authorTime))} ${annotation.author}"
    }
}

@Composable
private fun blameStatusText(gitBlame: VcsBlame?, isEnabled: Boolean): String? = when (gitBlame) {
    VcsBlame.TooLarge -> stringResource("agents.editor.gitBlame.tooLarge")
    VcsBlame.Unavailable -> stringResource("agents.editor.gitBlame.unavailable")
    null -> if (isEnabled) stringResource("agents.editor.gitBlame.loading") else null
    is VcsBlame.Lines, VcsBlame.NotTracked -> null
}

/** What the gutter shows for the current text: change markers, Git blame and its widths. */
internal class EditorGutterModel(
    val lineMarkers: Map<Int, LineChangeType>,
    val blameLines: Map<Int, VcsBlameLine>,
    val blameDisplayTexts: Map<Int, String>,
    val blameStatusText: String?,
    val blameColumnWidth: Dp,
    val foldIndicatorWidth: Dp,
    val gutterWidth: Dp,
)

@Composable
internal fun rememberEditorGutterModel(
    editor: AgentEditorController,
    lineChanges: List<LineChange>,
    gitBlame: VcsBlame?,
    isGitBlameEnabled: Boolean,
): EditorGutterModel {
    val lineCount = editor.editorLineStarts.size
    val lineMarkers = remember(lineChanges, lineCount) { editorLineMarkers(lineChanges, lineCount) }
    val blameLines = remember(gitBlame, lineCount) { editorBlameLines(gitBlame, lineCount) }
    val uncommittedBlameLabel = stringResource("agents.editor.gitBlame.uncommitted")
    val blameDisplayTexts = remember(blameLines, uncommittedBlameLabel) { editorBlameDisplayTexts(blameLines, uncommittedBlameLabel) }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val lineNumberStyle = AppTextStyles.editorGutter
    val gutterHorizontalPadding = Spacing.medium + Spacing.small
    val blameColumnWidth = if (isGitBlameEnabled) GIT_BLAME_COLUMN_WIDTH else 0.dp
    val foldIndicatorWidth = if (editor.foldingTransformation.visibleRegions.isNotEmpty()) FOLD_INDICATOR_WIDTH else 0.dp
    val numberGutterWidth = remember(lineCount, lineNumberStyle, density, foldIndicatorWidth) {
        val label = "8".repeat(lineCount.toString().length)
        with(density) {
            (textMeasurer.measure(label, lineNumberStyle).size.width.toDp() + gutterHorizontalPadding + foldIndicatorWidth)
                .coerceAtLeast(if (foldIndicatorWidth > 0.dp) 48.dp else 32.dp)
        }
    }
    return EditorGutterModel(
        lineMarkers = lineMarkers,
        blameLines = blameLines,
        blameDisplayTexts = blameDisplayTexts,
        blameStatusText = blameStatusText(gitBlame, isGitBlameEnabled),
        blameColumnWidth = blameColumnWidth,
        foldIndicatorWidth = foldIndicatorWidth,
        gutterWidth = blameColumnWidth + numberGutterWidth,
    )
}

/** Breakpoints and the line the debugger is stopped on, for the gutter and the text. */
internal class EditorDebugMarkers(
    val gutter: BreakpointGutterState?,
    val breakpointLines: Map<Int, BreakpointMarker>,
    val executionLine: Int?,
    val executionLineColors: ExecutionLineColors,
)

@Composable
internal fun rememberEditorDebugMarkers(
    path: String,
    language: CodeLanguage?,
    editor: AgentEditorController,
    breakpointStore: BreakpointStore?,
    executionPoint: StateFlow<ExecutionPoint?>?,
): EditorDebugMarkers {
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
    // Keeps each breakpoint on its statement as lines are added or removed above it, whatever made the edit.
    val state = editor.state
    LaunchedEffect(path) {
        var previous = state.editorText
        snapshotFlow { state.editorText }.collect { current ->
            if (current != previous) currentBreakpointStore?.onTextChanged(breakpointFile, previous, current)
            previous = current
        }
    }
    return EditorDebugMarkers(
        gutter = breakpointGutter,
        breakpointLines = breakpointLines,
        // The 1-based line the program is stopped on in this file, if it is stopped here.
        executionLine = shownExecutionPoint?.takeIf { it.file == executionFile }?.line,
        executionLineColors = rememberExecutionLineColors(),
    )
}

/** Git blame actions the gutter offers. */
internal class EditorGitBlameActions(
    val isEnabled: Boolean,
    val gitBlame: VcsBlame?,
    val onToggle: (() -> Unit)?,
    val onOpenCommit: (GitCommitRef) -> Unit,
    val onCompareWithHead: (() -> Unit)?,
)

private class GutterColors(
    val lineNumber: Color,
    val activeLineNumber: Color,
    val added: Color,
    val modified: Color,
    val deleted: Color,
    val blameText: Color,
    val breakpointDots: BreakpointDotColors,
)

/** Everything the gutter drawing needs besides the scroll position and layout, which it reads while drawing. */
private class GutterPainter(
    val editor: AgentEditorController,
    val model: EditorGutterModel,
    val debug: EditorDebugMarkers,
    val colors: GutterColors,
    val textMeasurer: TextMeasurer,
    val lineNumberStyle: TextStyle,
    val blameTextMaxWidthPx: Int,
    val blameLeftPaddingPx: Float,
    val gutterRightPaddingPx: Float,
    val numberAreaStartPx: Float,
)

/** The gutter left of the text: change markers, Git blame, line numbers, breakpoints and fold arrows. */
@Composable
internal fun editorGutter(
    editor: AgentEditorController,
    model: EditorGutterModel,
    debug: EditorDebugMarkers,
    blame: EditorGitBlameActions,
    hunkActions: AgentHunkActions? = null,
) {
    val state = editor.state
    val density = LocalDensity.current
    val agentHunks = hunkActions?.takeIf { it.hunks.isNotEmpty() }
    val gutterWidthPx = with(density) { model.gutterWidth.toPx() }
    val markerStripStartPx = if (agentHunks != null) gutterWidthPx - with(density) { AGENT_MARKER_STRIP_WIDTH.toPx() } else Float.POSITIVE_INFINITY
    var openHunk by remember { mutableStateOf<OpenAgentHunk?>(null) }
    val contentColor = AppColors.codeBlockContentColor()
    val colors = GutterColors(
        lineNumber = contentColor.copy(alpha = 0.4f),
        activeLineNumber = contentColor.copy(alpha = 0.85f),
        added = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS),
        modified = AppColors.eventSeverityAccentColor(EventSeverity.WARNING),
        deleted = AppColors.eventSeverityAccentColor(EventSeverity.ERROR),
        blameText = MaterialTheme.colorScheme.onSurfaceVariant,
        breakpointDots = rememberBreakpointDotColors(),
    )
    val dividerColor = contentColor.copy(alpha = 0.15f)
    val blameColumnWidthPx = with(density) { model.blameColumnWidth.toPx() }
    // Where the line-number area starts: right of the Git blame column and the fold arrows.
    val numberAreaStartPx = blameColumnWidthPx + with(density) { model.foldIndicatorWidth.toPx() }
    val painter = GutterPainter(
        editor = editor,
        model = model,
        debug = debug,
        colors = colors,
        textMeasurer = rememberTextMeasurer(),
        lineNumberStyle = AppTextStyles.editorGutter,
        blameTextMaxWidthPx = with(density) { (model.blameColumnWidth - Spacing.medium).toPx().toInt().coerceAtLeast(0) },
        blameLeftPaddingPx = with(density) { Spacing.small.toPx() },
        gutterRightPaddingPx = with(density) { Spacing.small.toPx() },
        numberAreaStartPx = numberAreaStartPx,
    )
    LaunchedEffect(state.hoveredBlameLine, blame.isEnabled) {
        state.isBlameTooltipVisible = false
        if (blame.isEnabled && state.hoveredBlameLine != null) {
            delay(EDITOR_TOOLTIP_DELAY_MILLIS.milliseconds)
            state.isBlameTooltipVisible = true
        }
    }
    Box(
        modifier = Modifier
            .width(model.gutterWidth)
            .fillMaxHeight()
            .testTag(AGENT_EDITOR_GUTTER_TEST_TAG)
            .breakpointGutterInput(debug.gutter, numberAreaStartPx, markerStripStartPx) { y -> editor.gutterLogicalLineAt(y) }
            .then(
                if (agentHunks != null) {
                    Modifier.agentHunkMarkerInput(editor, agentHunks.hunks, markerStripStartPx) { openHunk = it }
                } else {
                    Modifier
                },
            )
            .gutterMenuInput(state)
            .then(if (blame.isEnabled && model.blameLines.isNotEmpty()) Modifier.blameGutterInput(editor, model, blame, blameColumnWidthPx) else Modifier)
            .drawBehind {
                drawLine(
                    color = dividerColor,
                    start = Offset(size.width, 0f),
                    end = Offset(size.width, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .clipToBounds()
            .drawBehind { drawGutter(painter) },
    ) {
        if (debug.gutter != null) breakpointGutterCursor(debug.gutter, numberAreaStartPx)
        gutterMenu(state, blame)
        val hoveredAnnotation = state.hoveredBlameLine
            ?.let(model.blameLines::get)
            ?.takeIf { !it.isUncommitted && it.commitId != null }
        if (blame.isEnabled && state.isBlameTooltipVisible && !state.isGutterMenuExpanded && hoveredAnnotation != null) {
            gitBlameTooltip(annotation = hoveredAnnotation, offset = state.hoveredBlamePosition)
        }
        if (debug.gutter != null) breakpointGutterTooltips(debug.gutter, debug.breakpointLines)
        foldArrows(editor, offsetX = blameColumnWidthPx, width = model.foldIndicatorWidth, tint = colors.lineNumber)
        if (agentHunks != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .width(AGENT_MARKER_STRIP_WIDTH)
                    .fillMaxHeight()
                    .pointerHoverIcon(PointerIcon.Hand),
            )
            openHunk?.takeIf { it.hunk in agentHunks.hunks }?.let { open ->
                agentHunkPopup(
                    hunk = open.hunk,
                    actions = agentHunks,
                    offset = IntOffset(gutterWidthPx.roundToInt(), open.y.roundToInt()),
                    onUndo = {
                        editor.undoAgentHunk(open.hunk)
                        agentHunks.onUndone()
                    },
                    onDismiss = { openHunk = null },
                )
            }
        }
    }
}

/** The width at the gutter's right edge where a click on an agent change marker opens its popup. */
private val AGENT_MARKER_STRIP_WIDTH = 10.dp

private class OpenAgentHunk(val hunk: LineHunk, val y: Float)

/** The part of an agent's change whose gutter marker is on 0-based [line]; a deletion's is on the line after it. */
internal fun agentHunkAtLine(hunks: List<LineHunk>, line: Int, lineCount: Int): LineHunk? = hunks.firstOrNull { hunk ->
    val change = hunk.change
    if (change.type == LineChangeType.DELETED) {
        change.startLine.coerceAtMost(lineCount - 1).coerceAtLeast(0) == line
    } else {
        line in change.startLine until change.endLine
    }
}

/** A click on a change marker, right of [stripStart], opens that part of the agent's change. */
private fun Modifier.agentHunkMarkerInput(
    editor: AgentEditorController,
    hunks: List<LineHunk>,
    stripStart: Float,
    onOpen: (OpenAgentHunk) -> Unit,
): Modifier = pointerInput(hunks, stripStart) {
    fun lineAt(click: Offset): Int? = editor.gutterLogicalLineAt(click.y)
    awaitEachGesture {
        val click = awaitPrimaryClickPosition()?.takeIf { it.x >= stripStart }
        val hunk = click?.let(::lineAt)?.let { line -> agentHunkAtLine(hunks, line, editor.editorLineStarts.size) }
        if (click != null && hunk != null) onOpen(OpenAgentHunk(hunk, click.y))
    }
}

/** A right-click in the gutter opens the editor's gutter menu. */
private fun Modifier.gutterMenuInput(state: AgentEditorState): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        var event = awaitPointerEvent(PointerEventPass.Initial)
        while (event.type != PointerEventType.Press) {
            event = awaitPointerEvent(PointerEventPass.Initial)
        }
        val change = event.changes.firstOrNull()
        if (event.buttons.isSecondaryPressed && change != null) {
            state.gutterMenuPosition = IntOffset(change.position.x.roundToInt(), change.position.y.roundToInt())
            state.isGutterMenuExpanded = true
            change.consume()
        }
    }
}

/** Clicking a blame annotation opens its commit, or the diff with HEAD when uncommitted; hovering tracks the line. */
private fun Modifier.blameGutterInput(
    editor: AgentEditorController,
    model: EditorGutterModel,
    blame: EditorGitBlameActions,
    blameColumnWidthPx: Float,
): Modifier {
    val state = editor.state
    return pointerHoverIcon(PointerIcon.Hand)
        .pointerInput(
            model.blameLines,
            state.view.textLayout,
            editor.editorLineStarts,
            blameColumnWidthPx,
            blame.gitBlame,
            blame.onOpenCommit,
            blame.onCompareWithHead,
        ) {
            awaitEachGesture {
                val annotation = awaitPrimaryClickPosition()?.let { editor.blameAnnotationAt(it, blameColumnWidthPx, model.blameLines) }
                if (annotation != null) openBlameAnnotation(state, annotation, blame)
            }
        }
        .pointerInput(blameColumnWidthPx) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val position = event.changes.firstOrNull()?.position ?: continue
                    state.hoveredBlameLine = if (event.type == PointerEventType.Exit || position.x >= blameColumnWidthPx) {
                        null
                    } else {
                        editor.gutterLogicalLineAt(position.y)
                    }
                    state.hoveredBlamePosition = IntOffset(position.x.roundToInt(), position.y.roundToInt())
                }
            }
        }
}

private fun openBlameAnnotation(state: AgentEditorState, annotation: VcsBlameLine, blame: EditorGitBlameActions) {
    state.isBlameTooltipVisible = false
    if (annotation.isUncommitted) {
        blame.onCompareWithHead?.invoke()
    } else {
        gitCommitRef((blame.gitBlame as? VcsBlame.Lines)?.repoRoot, annotation)?.let(blame.onOpenCommit)
    }
}

@Composable
private fun gutterMenu(state: AgentEditorState, blame: EditorGitBlameActions) {
    val label = stringResource(if (blame.isEnabled) "agents.editor.gitBlame.hide" else "agents.editor.gitBlame.annotate")
    Box(modifier = Modifier.offset { state.gutterMenuPosition }.size(0.dp)) {
        AppComponents.dropdownMenu(
            expanded = state.isGutterMenuExpanded,
            onDismissRequest = { state.isGutterMenuExpanded = false },
        ) {
            AppComponents.menuItem(
                text = { Text(stringResource("agents.editor.softWrap")) },
                modifier = Modifier.semantics {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(state.isSoftWrapEnabled)
                },
                leadingIcon = {
                    if (state.isSoftWrapEnabled) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    } else {
                        Spacer(Modifier.size(16.dp))
                    }
                },
                onClick = {
                    state.isGutterMenuExpanded = false
                    state.isSoftWrapEnabled = !state.isSoftWrapEnabled
                },
                colors = AppColors.menuItemColors(),
            )
            blame.onToggle?.let { toggle ->
                AppComponents.menuItem(
                    text = { Text(label) },
                    leadingIcon = { Spacer(Modifier.size(16.dp)) },
                    onClick = {
                        state.isGutterMenuExpanded = false
                        toggle()
                    },
                    colors = AppColors.menuItemColors(),
                )
            }
        }
    }
}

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

/** Draws the gutter row of every visible line that starts a logical line. */
private fun DrawScope.drawGutter(painter: GutterPainter) {
    val state = painter.editor.state
    val layout = state.view.textLayout ?: return
    val scroll = state.scrollState.value
    val verticalPaddingPx = EDITOR_VERTICAL_PADDING.toPx()
    val visibleTop = (scroll - verticalPaddingPx).coerceIn(0f, layout.size.height.toFloat())
    val visibleBottom = (scroll + size.height - verticalPaddingPx).coerceIn(0f, layout.size.height.toFloat())
    val activeLine = logicalLineAt(painter.editor.editorLineStarts, state.textState.selection.start)
    for (visualLine in layout.getLineForVerticalPosition(visibleTop)..layout.getLineForVerticalPosition(visibleBottom)) {
        drawGutterLine(painter, layout, visualLine, activeLine)
    }
}

private fun DrawScope.drawGutterLine(painter: GutterPainter, layout: TextLayoutResult, visualLine: Int, activeLine: Int) {
    val editor = painter.editor
    val lineStarts = editor.editorLineStarts
    val lineOffset = editor.foldingTransformation.offsetMapping.transformedToOriginal(layout.getLineStart(visualLine))
    val logicalLine = logicalLineAt(lineStarts, lineOffset)
    if (lineStarts.getOrNull(logicalLine) != lineOffset) return
    val shift = EDITOR_VERTICAL_PADDING.toPx() - editor.state.scrollState.value
    val lineTop = shift + layout.getLineTop(visualLine)
    val lineBottom = shift + layout.getLineBottom(visualLine)
    val lineBaseline = shift + layout.getLineBaseline(visualLine)
    painter.model.lineMarkers[logicalLine]?.let { drawLineChangeMarker(it, painter.colors, lineTop, lineBottom) }
    val model = painter.model
    (model.blameDisplayTexts[logicalLine] ?: model.blameStatusText.takeIf { logicalLine == 0 })?.let { text ->
        drawGutterText(painter, text, left = painter.blameLeftPaddingPx, baseline = lineBaseline, color = painter.colors.blameText)
    }
    drawLineNumber(painter, logicalLine, isActive = logicalLine == activeLine, baseline = lineBaseline)
    drawDebugMarkers(painter, logicalLine + 1, lineMiddle = (lineTop + lineBottom) / 2)
}

private fun DrawScope.drawLineChangeMarker(marker: LineChangeType, colors: GutterColors, lineTop: Float, lineBottom: Float) {
    val gutterPx = size.width
    val markerHeight = (lineBottom - lineTop).coerceAtLeast(2.dp.toPx())
    val markerWidth = 3.dp.toPx()
    val color = when (marker) {
        LineChangeType.ADDED -> colors.added
        LineChangeType.MODIFIED -> colors.modified
        LineChangeType.DELETED -> colors.deleted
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
        drawRect(color = color, topLeft = Offset(markerLeft, lineTop), size = Size(markerWidth, markerHeight))
    }
}

private fun DrawScope.drawGutterText(painter: GutterPainter, text: String, left: Float, baseline: Float, color: Color) {
    val blameLayout = painter.textMeasurer.measure(
        text = text,
        style = painter.lineNumberStyle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = painter.blameTextMaxWidthPx),
    )
    translate(left = left, top = baseline - blameLayout.firstBaseline) {
        blameLayout.multiParagraph.paint(drawContext.canvas, color)
    }
}

private fun DrawScope.drawLineNumber(painter: GutterPainter, logicalLine: Int, isActive: Boolean, baseline: Float) {
    val labelLayout = painter.textMeasurer.measure(text = "${logicalLine + 1}", style = painter.lineNumberStyle)
    val labelColor = if (isActive) painter.colors.activeLineNumber else painter.colors.lineNumber
    val labelRight = size.width - painter.gutterRightPaddingPx
    translate(left = labelRight - labelLayout.size.width, top = baseline - labelLayout.firstBaseline) {
        labelLayout.multiParagraph.paint(drawContext.canvas, labelColor)
    }
}

private fun DrawScope.drawDebugMarkers(painter: GutterPainter, line: Int, lineMiddle: Float) {
    val debug = painter.debug
    val breakpointDot = debug.breakpointLines[line].dot()
        ?: BreakpointDot.HOVER.takeIf { debug.gutter?.hoveredLine == line }
    val markerLeft = painter.numberAreaStartPx + 1.dp.toPx()
    if (breakpointDot != null) {
        drawBreakpointDot(left = markerLeft, centerY = lineMiddle, dot = breakpointDot, colors = painter.colors.breakpointDots)
    }
    if (debug.executionLine == line) {
        drawExecutionArrow(left = markerLeft, centerY = lineMiddle, color = debug.executionLineColors.arrow)
    }
}

/** The collapse/expand arrow beside the first line of every foldable block that is on screen. */
@Composable
private fun foldArrows(editor: AgentEditorController, offsetX: Float, width: Dp, tint: Color) {
    val view = editor.state.view
    val arrowLayout = view.textLayout ?: return
    val arrowFolding = view.layoutFolding ?: return
    val laidOutRegions = arrowFolding.visibleRegions.associateBy(EditorFoldRegion::id)
    val laidOutRegionsByLine = arrowFolding.visibleRegions.associateBy(EditorFoldRegion::startLine)
    for (region in editor.foldingTransformation.visibleRegions) {
        // Editing a block's header line changes its id, so fall back to its line.
        val laidOutRegion = laidOutRegions[region.id] ?: laidOutRegionsByLine[region.startLine] ?: continue
        val visualLine = arrowLayout.getLineForOffset(arrowFolding.offsetMapping.originalToTransformed(laidOutRegion.startOffset))
        foldArrow(editor, region, arrowLayout, visualLine, offsetX, width, tint)
    }
}

@Composable
private fun foldArrow(
    editor: AgentEditorController,
    region: EditorFoldRegion,
    layout: TextLayoutResult,
    visualLine: Int,
    offsetX: Float,
    width: Dp,
    tint: Color,
) {
    val state = editor.state
    val density = LocalDensity.current
    val lineTop = with(density) { EDITOR_VERTICAL_PADDING.toPx() } + layout.getLineTop(visualLine) - state.scrollState.value
    val lineHeight = layout.getLineBottom(visualLine) - layout.getLineTop(visualLine)
    if (lineTop + lineHeight < 0f || lineTop > state.scrollState.viewportSize.toFloat()) return
    val isCollapsed = region.id in state.foldedRegionIds
    val actionLabel = stringResource(if (isCollapsed) "agents.editor.fold.expand" else "agents.editor.fold.collapse")
    Box(
        modifier = Modifier
            .offset { IntOffset(offsetX.roundToInt(), lineTop.roundToInt()) }
            .size(width = width, height = with(density) { lineHeight.toDp().coerceAtLeast(width) })
            .semantics {
                contentDescription = actionLabel
                role = Role.Button
            }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = null, indication = null) { editor.toggleFoldAtLine(region.startLine) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isCollapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = tint,
        )
    }
}

/** The 0-based logical line whose first visual row is at gutter height [y], or null for wrapped rows. */
internal fun AgentEditorController.gutterLogicalLineAt(y: Float): Int? {
    val layout = state.view.textLayout ?: return null
    val verticalPaddingPx = with(density) { EDITOR_VERTICAL_PADDING.toPx() }
    val textY = (y + state.scrollState.value - verticalPaddingPx).coerceIn(0f, layout.size.height.toFloat())
    val displayOffset = layout.getLineStart(layout.getLineForVerticalPosition(textY))
    val sourceOffset = foldingTransformation.offsetMapping.transformedToOriginal(displayOffset)
    val logicalLine = logicalLineAt(editorLineStarts, sourceOffset)
    return logicalLine.takeIf { editorLineStarts.getOrNull(it) == sourceOffset }
}

internal fun AgentEditorController.blameAnnotationAt(position: Offset, blameColumnWidthPx: Float, blameLines: Map<Int, VcsBlameLine>): VcsBlameLine? {
    if (position.x >= blameColumnWidthPx) return null
    val logicalLine = gutterLogicalLineAt(position.y) ?: return null
    return blameLines[logicalLine]
}
