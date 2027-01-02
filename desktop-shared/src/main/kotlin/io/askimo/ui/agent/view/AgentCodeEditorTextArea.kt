/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.run.RunService
import io.askimo.core.run.RunTarget
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.ui.agent.common.model.logicalLineAt
import io.askimo.ui.agent.debug.model.BreakpointMarker
import io.askimo.ui.agent.debug.state.BreakpointGutterState
import io.askimo.ui.agent.debug.view.drawExecutionLineBackground
import io.askimo.ui.agent.model.editorUnderlineSegments
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.Spacing
import java.io.File
import kotlin.math.roundToInt

private const val NAVIGATION_CONTEXT_MENU_GROUP = "navigation"
private const val FORMAT_CONTEXT_MENU_GROUP = "format"
private const val RUN_CONTEXT_MENU_GROUP = "run"

/** Callbacks of the editor's context menu, besides the file items. */
internal class EditorTextMenuActions(
    val onRunTarget: ((File, Int?) -> Unit)?,
    val onDebugTarget: ((File, Int?) -> Unit)?,
    val canAddSelectionToAgent: Boolean,
    val fileMenuItems: () -> List<ContextMenuItem>,
)

/** The context menu's labels, read in composition so the menu can be built when it opens. */
private class EditorMenuLabels(
    val addSelection: String,
    val addSelectionShortcut: String,
    val goToDefinition: String,
    val goToDefinitionShortcut: String,
    val findUsages: String,
    val findUsagesShortcut: String,
    val formatDocument: String,
    val formatDocumentShortcut: String,
    val runAtCaretShortcut: String,
    val toggleBreakpoint: String,
    val disableBreakpoint: String,
    val enableBreakpoint: String,
)

@Composable
private fun editorMenuLabels() = EditorMenuLabels(
    addSelection = stringResource("agents.attach.selection.add"),
    addSelectionShortcut = KeyMapManager.AppShortcut.ADD_SELECTION_TO_AGENT.getDisplayString(),
    goToDefinition = stringResource("menu.go.to.definition"),
    goToDefinitionShortcut = KeyMapManager.AppShortcut.GO_TO_DEFINITION.getDisplayString(),
    findUsages = stringResource("menu.find.usages"),
    findUsagesShortcut = KeyMapManager.AppShortcut.FIND_USAGES.getDisplayString(),
    formatDocument = stringResource("menu.format.document"),
    formatDocumentShortcut = KeyMapManager.AppShortcut.FORMAT_DOCUMENT.getDisplayString(),
    runAtCaretShortcut = KeyMapManager.AppShortcut.RUN_AT_CARET.getDisplayString(),
    toggleBreakpoint = stringResource("menu.breakpoint.toggle"),
    disableBreakpoint = stringResource("menu.breakpoint.disable"),
    enableBreakpoint = stringResource("menu.breakpoint.enable"),
)

/** The editable text with its context menu, ⌘/Ctrl-click navigation, fold placeholders and hover hint. */
@Composable
internal fun editorTextArea(
    editor: AgentEditorController,
    debug: EditorDebugMarkers,
    menuActions: EditorTextMenuActions,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    changedLines: Map<Int, LineChangeType> = emptyMap(),
) {
    val labels = editorMenuLabels()
    val addedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS).copy(alpha = CHANGED_LINE_ALPHA)
    val modifiedLineColor = AppColors.eventSeverityAccentColor(EventSeverity.WARNING).copy(alpha = CHANGED_LINE_ALPHA)
    Box(
        modifier = modifier
            .fillMaxHeight()
            .drawBehind {
                drawChangedLines(editor, changedLines, addedLineColor, modifiedLineColor)
                drawExecutionLine(editor, debug)
            },
    ) {
        ContextMenuDataProvider(items = { editorContextMenuItems(editor, debug, menuActions, labels) }) {
            editorTextField(editor, textStyle, canTrackContextClick = editor.isNavigationEnabled || menuActions.onRunTarget != null)
        }
        foldPlaceholders(editor)
        val navigationHint = editor.state.navigationHover.hint
        val navigationPointer = editor.state.navigationHover.pointerInWindow
        if (editor.state.isNavigationHintVisible && navigationHint != null && navigationPointer != null) {
            navigationHintTooltip(
                hint = navigationHint,
                pointerInWindow = IntOffset(navigationPointer.x.roundToInt(), navigationPointer.y.roundToInt()),
                definitionPreview = editor.state.definitionPreview,
            )
        }
    }
}

private const val CHANGED_LINE_ALPHA = 0.12f

/** Tints the 0-based lines an agent added or changed; a deletion has no line of its own, only its gutter marker. */
private fun DrawScope.drawChangedLines(
    editor: AgentEditorController,
    changedLines: Map<Int, LineChangeType>,
    addedColor: Color,
    modifiedColor: Color,
) {
    if (changedLines.isEmpty()) return
    val (layout, folding) = editor.currentLayout() ?: return
    val state = editor.state
    val shift = EDITOR_VERTICAL_PADDING.toPx() - state.scrollState.value
    changedLines.filterValues { it != LineChangeType.DELETED }.forEach { (line, type) ->
        val color = if (type == LineChangeType.ADDED) addedColor else modifiedColor
        executionLineSpan(layout, folding, editor.editorLineStarts, state.editorText.length, line + 1)?.let { (top, bottom) ->
            drawRect(color, topLeft = Offset(0f, top + shift), size = Size(size.width, bottom - top))
        }
    }
}

private fun DrawScope.drawExecutionLine(editor: AgentEditorController, debug: EditorDebugMarkers) {
    val line = debug.executionLine ?: return
    val (layout, folding) = editor.currentLayout() ?: return
    val state = editor.state
    executionLineSpan(layout, folding, editor.editorLineStarts, state.editorText.length, line)?.let { (top, bottom) ->
        val shift = EDITOR_VERTICAL_PADDING.toPx() - state.scrollState.value
        drawExecutionLineBackground(top + shift, bottom + shift, debug.executionLineColors.line)
    }
}

@Composable
private fun editorTextField(editor: AgentEditorController, textStyle: TextStyle, canTrackContextClick: Boolean) {
    val state = editor.state
    val view = state.view
    val currentFoldingTransformation by rememberUpdatedState(editor.foldingTransformation)
    val outputTransformation = remember { editorFoldOutputTransformation { currentFoldingTransformation } }
    val currentUserEditHandler by rememberUpdatedState<(TextFieldBuffer) -> Unit>(editor::handleUserEdit)
    val inputTransformation = remember { InputTransformation { currentUserEditHandler(this) } }
    val navigationUnderlineColor = MaterialTheme.colorScheme.primary
    BasicTextField(
        state = state.textState,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(state.scrollState)
            .then(if (state.isSoftWrapEnabled) Modifier else Modifier.horizontalScroll(state.horizontalScrollState))
            .padding(
                start = Spacing.small,
                end = Spacing.medium,
                top = EDITOR_VERTICAL_PADDING,
                bottom = EDITOR_VERTICAL_PADDING,
            )
            .onGloballyPositioned { coordinates ->
                view.textCoordinates = coordinates
                // Scrolling moves the text under a pointer that stands still.
                editor.updateNavigationHover()
            }
            // Drawn over the text rather than styled into it, so hovering never re-lays out the document.
            .drawWithContent { drawNavigationUnderline(editor, navigationUnderlineColor) }
            .then(if (editor.isNavigationEnabled) Modifier.navigationHoverInput(editor) else Modifier)
            // Remembers where a right-click landed, for the menu's navigation and Run items.
            .then(if (canTrackContextClick) Modifier.contextClickInput(editor) else Modifier)
            .focusRequester(view.editorFocusRequester)
            .onFocusChanged { editor.onTextFocusChanged(it.isFocused) }
            .testTag("agent-editor-text")
            .onPreviewKeyEvent(editor::onTextPreviewKey),
        inputTransformation = inputTransformation,
        textStyle = textStyle,
        onTextLayout = { getResult ->
            val layout = getResult()
            view.textLayout = layout
            view.layoutFolding = currentFoldingTransformation.takeIf {
                layout?.run { layoutInput.text.text } == it.text.text
            }
            editor.updateNavigationHover()
        },
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        outputTransformation = outputTransformation,
    )
}

private fun ContentDrawScope.drawNavigationUnderline(editor: AgentEditorController, color: Color) {
    drawContent()
    val symbol = editor.state.navigationHover.hint?.symbol ?: return
    val (layout, folding) = editor.currentLayout() ?: return
    val mapping = folding.offsetMapping
    editorUnderlineSegments(
        layout,
        mapping.originalToTransformed(symbol.start),
        mapping.originalToTransformed(symbol.end),
        gap = 2.dp.toPx(),
    ).forEach { segment ->
        drawLine(
            color = color,
            start = Offset(segment.left, segment.y),
            end = Offset(segment.right, segment.y),
            strokeWidth = 1.dp.toPx(),
        )
    }
}

/** Tracks the pointer for the ⌘/Ctrl-hover hint and shows the hand over the symbol a click would open. */
private fun Modifier.navigationHoverInput(editor: AgentEditorController): Modifier {
    val navigationHover = editor.state.navigationHover
    return pointerHoverIcon(
        if (navigationHover.hint != null) PointerIcon.Hand else PointerIcon.Text,
        overrideDescendants = true,
    ).pointerInput(editor.path) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val position = event.changes.firstOrNull()?.position
                val coordinates = editor.state.view.textCoordinates?.takeIf { it.isAttached }
                navigationHover.onPointer(
                    positionInWindow = position
                        ?.takeIf { event.type != PointerEventType.Exit }
                        ?.let { coordinates?.localToWindow(it) },
                    isButtonPressed = event.buttons.areAnyPressed,
                )
                editor.updateNavigationHover()
            }
        }
    }
}

private fun Modifier.contextClickInput(editor: AgentEditorController): Modifier = pointerInput(editor.path) {
    awaitEachGesture {
        var event = awaitPointerEvent(PointerEventPass.Initial)
        while (event.type != PointerEventType.Press) {
            event = awaitPointerEvent(PointerEventPass.Initial)
        }
        event.changes.firstOrNull()?.let { change -> onTextPress(editor, event, change) }
    }
}

/** A right-click remembers where the menu opened; a ⌘/Ctrl-click on a symbol goes to its definition. */
private fun onTextPress(editor: AgentEditorController, event: PointerEvent, change: PointerInputChange) {
    val state = editor.state
    val offset = editor.offsetAt(change.position)
    val anchor = state.view.textCoordinates?.takeIf { it.isAttached }?.run {
        val point = localToWindow(change.position)
        IntOffset(point.x.roundToInt(), point.y.roundToInt())
    }
    val isNavigationClick = editor.isNavigationEnabled &&
        event.buttons.isPrimaryPressed &&
        event.keyboardModifiers.isNavigationClick() &&
        offset != null &&
        editor.isSymbolAt(offset)
    when {
        event.buttons.isSecondaryPressed -> {
            state.contextMenuOffset = offset
            state.contextMenuAnchor = anchor
        }

        isNavigationClick && offset != null -> {
            state.contextMenuOffset = null
            change.consume()
            editor.navigate(AgentEditorNavigationAction.GO_TO_DEFINITION, offset, anchor)
        }

        else -> state.contextMenuOffset = null
    }
}

/** ⌘-click on macOS and Ctrl-click elsewhere goes to the definition, as in IntelliJ and VS Code. */
private fun PointerKeyboardModifiers.isNavigationClick(): Boolean = KeyMapManager.modifierScheme.isPrimaryPressed(this)

private fun editorContextMenuItems(
    editor: AgentEditorController,
    debug: EditorDebugMarkers,
    actions: EditorTextMenuActions,
    labels: EditorMenuLabels,
): List<ContextMenuItem> = buildList {
    val state = editor.state
    val menuOffset = state.contextMenuOffset ?: state.textState.selection.start
    val runTarget = RunService.shared.targetAt(editor.runTargets, menuOffset)
    if (runTarget != null) addAll(runMenuItems(editor.path, runTarget, menuOffset, actions, labels))
    debug.gutter?.let { gutter ->
        addAll(breakpointMenuItems(gutter, debug, logicalLineAt(editor.editorLineStarts, menuOffset) + 1, labels))
    }
    if (editor.isNavigationEnabled && editor.isSymbolAt(menuOffset)) {
        addAll(navigationMenuItems(editor, menuOffset, state.contextMenuAnchor.takeIf { state.contextMenuOffset != null }, labels))
    }
    if (editor.language?.isFormattable == true) {
        add(
            AppContextMenuItem(
                label = labels.formatDocument,
                icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                shortcut = labels.formatDocumentShortcut,
                group = FORMAT_CONTEXT_MENU_GROUP,
            ) { editor.formatEditorText() },
        )
    }
    if (actions.canAddSelectionToAgent && editor.currentSelection() != null) {
        add(
            AppContextMenuItem(
                label = labels.addSelection,
                icon = Icons.Default.FormatQuote,
                shortcut = labels.addSelectionShortcut,
                group = AGENT_CONTEXT_MENU_GROUP,
            ) { editor.addSelectionToAgent() },
        )
    }
    addAll(actions.fileMenuItems())
}

private fun runMenuItems(
    path: String,
    runTarget: RunTarget,
    menuOffset: Int,
    actions: EditorTextMenuActions,
    labels: EditorMenuLabels,
): List<ContextMenuItem> = buildList {
    actions.onRunTarget?.let { run ->
        add(
            AppContextMenuItem(
                label = LocalizationManager.getString("menu.run.target", runTarget.displayName),
                icon = Icons.Default.PlayArrow,
                shortcut = labels.runAtCaretShortcut,
                group = RUN_CONTEXT_MENU_GROUP,
            ) { run(File(path), menuOffset) },
        )
    }
    val debugTarget = actions.onDebugTarget
    if (debugTarget != null && RunService.shared.supportsDebug(runTarget.language)) {
        add(
            AppContextMenuItem(
                label = LocalizationManager.getString("menu.debug.target", runTarget.displayName),
                icon = Icons.Default.BugReport,
                group = RUN_CONTEXT_MENU_GROUP,
            ) { debugTarget(File(path), menuOffset) },
        )
    }
}

private fun breakpointMenuItems(
    gutter: BreakpointGutterState,
    debug: EditorDebugMarkers,
    menuLine: Int,
    labels: EditorMenuLabels,
): List<ContextMenuItem> = buildList {
    add(
        AppContextMenuItem(
            label = labels.toggleBreakpoint,
            icon = Icons.Default.FiberManualRecord,
            group = RUN_CONTEXT_MENU_GROUP,
        ) { gutter.toggle(menuLine) },
    )
    val marker = debug.breakpointLines[menuLine]
    if (marker != null) {
        val isDisabled = marker == BreakpointMarker.DISABLED
        add(
            AppContextMenuItem(
                label = if (isDisabled) labels.enableBreakpoint else labels.disableBreakpoint,
                icon = if (isDisabled) Icons.Default.CheckCircle else Icons.Default.Block,
                group = RUN_CONTEXT_MENU_GROUP,
            ) { gutter.setEnabled(menuLine, isEnabled = isDisabled) },
        )
    }
}

private fun navigationMenuItems(
    editor: AgentEditorController,
    menuOffset: Int,
    anchor: IntOffset?,
    labels: EditorMenuLabels,
): List<ContextMenuItem> = listOf(
    AppContextMenuItem(
        label = labels.goToDefinition,
        icon = Icons.AutoMirrored.Filled.CallMade,
        shortcut = labels.goToDefinitionShortcut,
        group = NAVIGATION_CONTEXT_MENU_GROUP,
    ) { editor.navigate(AgentEditorNavigationAction.GO_TO_DEFINITION, menuOffset, anchor) },
    AppContextMenuItem(
        label = labels.findUsages,
        icon = Icons.AutoMirrored.Filled.ManageSearch,
        shortcut = labels.findUsagesShortcut,
        group = NAVIGATION_CONTEXT_MENU_GROUP,
    ) { editor.navigate(AgentEditorNavigationAction.FIND_USAGES, menuOffset, anchor) },
)

/** A clickable area over each fold placeholder that opens the block. */
@Composable
private fun foldPlaceholders(editor: AgentEditorController) {
    val folding = editor.foldingTransformation
    val layout = editor.state.view.textLayout ?: return
    if (layout.layoutInput.text.text != folding.text.text) return
    for ((regionId, placeholderOffset) in folding.placeholderOffsets) {
        val region = folding.visibleRegions.firstOrNull { it.id == regionId } ?: continue
        val bounds = layout.getBoundingBox(placeholderOffset)
        val expandLabel = stringResource("agents.editor.fold.expand")
        val density = LocalDensity.current
        val state = editor.state
        Box(
            modifier = Modifier
                .offset {
                    val horizontalScroll = if (state.isSoftWrapEnabled) 0 else state.horizontalScrollState.value
                    IntOffset(
                        (editor.editorHorizontalStartPaddingPx + bounds.left - horizontalScroll).roundToInt(),
                        (EDITOR_VERTICAL_PADDING.toPx() + bounds.top - state.scrollState.value).roundToInt(),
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
                .clickable(interactionSource = null, indication = null) { editor.expandFoldFromPlaceholder(region) },
        )
    }
}
