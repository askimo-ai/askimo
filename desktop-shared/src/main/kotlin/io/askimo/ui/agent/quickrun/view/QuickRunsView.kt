/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.state.QuickRunSession
import io.askimo.ui.agent.quickrun.state.QuickRunStatus
import io.askimo.ui.agent.quickrun.state.recentQuickRuns
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.terminal.TerminalFreeze
import io.askimo.ui.common.terminal.freezableContent
import io.askimo.ui.common.terminal.snapshot
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.panelAction
import io.askimo.ui.common.ui.panelHeader
import io.askimo.ui.common.ui.panelTab
import io.askimo.ui.common.ui.panelTabRow
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.window.LocalAskimoWindowId
import java.awt.Cursor
import java.awt.Color as AwtColor

@Composable
internal fun quickRunsView(
    state: QuickRunPanelState,
    backgroundColor: AwtColor,
    foregroundColor: AwtColor,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    hasSessionDetail: (sessionId: String) -> Boolean = { false },
    sessionDetail: @Composable (sessionId: String) -> Unit = {},
) {
    val quickRuns = state.recentQuickRuns()
    val areQuickRunsReady by state.quickRunsReady.collectAsState()
    val workspace by state.workspace.collectAsState()
    val selectedSession = state.selectedSession
    val backgroundComposeColor = Color(
        backgroundColor.red / 255f,
        backgroundColor.green / 255f,
        backgroundColor.blue / 255f,
        backgroundColor.alpha / 255f,
    )

    Column(
        modifier = modifier.background(MaterialTheme.colorScheme.surface),
    ) {
        quickRunsHeader(
            state = state,
            backgroundColor = backgroundColor,
            foregroundColor = foregroundColor,
            onClose = onClose,
        )

        if (selectedSession != null) {
            val detailSessionId = selectedSession.quickRun.id.takeIf(hasSessionDetail)
            // The detail sits beside the terminal and never over it: the terminal is a Swing component, which draws above Compose.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
                var detailWidth by remember { mutableStateOf(DEFAULT_SESSION_DETAIL_WIDTH) }
                val maxDetailWidth = (maxWidth - MIN_TERMINAL_WIDTH).coerceAtLeast(MIN_SESSION_DETAIL_WIDTH)
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(backgroundComposeColor)
                            .testTag("quick-run-output"),
                    ) {
                        val widget = selectedSession.widget
                        if (widget != null) {
                            androidx.compose.runtime.key(selectedSession.quickRun.id, selectedSession.runCount) {
                                freezableContent(
                                    frozen = TerminalFreeze.isActive(LocalAskimoWindowId.current),
                                    snapshot = { widget.component.snapshot() },
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    SwingPanel(
                                        factory = {
                                            widget.component.apply { background = backgroundColor }
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = statusText(selectedSession),
                                style = AppTextStyles.bodySecondary,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                    if (detailSessionId != null) {
                        splitHandle(onDrag = { delta -> detailWidth = (detailWidth - delta).coerceIn(MIN_SESSION_DETAIL_WIDTH, maxDetailWidth) })
                        Box(modifier = Modifier.width(detailWidth.coerceIn(MIN_SESSION_DETAIL_WIDTH, maxDetailWidth)).fillMaxHeight()) {
                            sessionDetail(detailSessionId)
                        }
                    }
                }
            }
            quickRunStatusLine(selectedSession)
        } else {
            quickRunsEmptyState(
                quickRuns = quickRuns,
                isReady = areQuickRunsReady,
                hasWorkspace = workspace != null,
                onRun = { quickRun -> state.start(quickRun.id, backgroundColor, foregroundColor) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(Spacing.large),
            )
        }
    }
}

private val DEFAULT_SESSION_DETAIL_WIDTH = 520.dp
private val MIN_SESSION_DETAIL_WIDTH = 280.dp
private val MIN_TERMINAL_WIDTH = 240.dp

/** The drag handle between the terminal and the detail beside it; [onDrag] gets how far it moved to the right. */
@Composable
private fun splitHandle(onDrag: (Dp) -> Unit) {
    val density = LocalDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var isDragging by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .width(4.dp)
            .fillMaxHeight()
            .background(if (isHovered || isDragging) AppColors.resizeHandleHoverColor() else MaterialTheme.colorScheme.outlineVariant)
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onDrag = { change, amount ->
                        change.consume()
                        onDrag(with(density) { amount.x.toDp() })
                    },
                )
            }
            .testTag("quick-run-split-handle"),
    )
}

/**
 * Tab strip for the open Quick Run sessions. It uses the same tab chrome as the Terminal header:
 * the tabs come first, then restart and stop for the selected session, a menu to run a saved
 * Quick Run, and the close button. Quick Runs are added, edited and deleted from the agent header.
 */
@Composable
internal fun quickRunsHeader(
    state: QuickRunPanelState,
    backgroundColor: AwtColor,
    foregroundColor: AwtColor,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val quickRuns = state.recentQuickRuns()
    val areQuickRunsReady by state.quickRunsReady.collectAsState()
    val sessions = state.sessions
    val selectedSession = state.selectedSession
    val canRun = areQuickRunsReady && quickRuns.isNotEmpty()
    var isRunMenuVisible by remember { mutableStateOf(false) }

    panelHeader(
        modifier = modifier,
        tabs = {
            panelTabRow(
                selectedIndex = sessions.indexOfFirst { it.quickRun.id == selectedSession?.run { quickRun.id } },
                tabCount = sessions.size,
            ) {
                sessions.forEach { session ->
                    val id = session.quickRun.id
                    panelTab(
                        title = session.quickRun.name,
                        selected = selectedSession?.run { quickRun.id } == id,
                        onSelect = { state.selectSession(id) },
                        onClose = { state.closeSession(id) },
                        modifier = Modifier.testTag("quick-run-tab-$id"),
                        leading = { sessionLeading(session.status, isDebug = state.isDebugSession(id)) },
                        closeModifier = Modifier.testTag("quick-run-close-$id"),
                    )
                }
            }
        },
        actions = {
            if (selectedSession != null) {
                val canStop = selectedSession.status == QuickRunStatus.Starting ||
                    selectedSession.status == QuickRunStatus.Running
                val selectedId = selectedSession.quickRun.id
                if (selectedId in state.transientSessionIds && !state.isDebugSession(selectedId) && selectedSession.quickRun.command.isNotBlank()) {
                    panelAction(
                        icon = Icons.Default.Save,
                        contentDescription = stringResource("quickRun.action.saveAs"),
                        onClick = { state.requestAddQuickRun(fromSessionId = selectedId) },
                        modifier = Modifier.testTag("quick-run-save-as"),
                        enabled = areQuickRunsReady,
                    )
                }
                panelAction(
                    icon = Icons.Default.Refresh,
                    contentDescription = stringResource("quickRun.action.restart"),
                    onClick = {
                        state.restart(selectedSession.quickRun.id, backgroundColor, foregroundColor)
                    },
                    modifier = Modifier.testTag("quick-run-restart"),
                    colors = AppColors.primaryIconButtonColors(),
                )
                panelAction(
                    icon = Icons.Default.Stop,
                    contentDescription = stringResource("quickRun.action.stop"),
                    onClick = { state.stop(selectedSession.quickRun.id) },
                    modifier = Modifier.testTag("quick-run-stop"),
                    enabled = canStop,
                    colors = AppColors.stopIconButtonColors(),
                )
            }

            Box {
                panelAction(
                    icon = Icons.Default.Add,
                    contentDescription = stringResource("quickRun.action.run"),
                    onClick = { isRunMenuVisible = true },
                    modifier = Modifier.testTag("quick-run-run-menu"),
                    enabled = canRun,
                )
                if (isRunMenuVisible) {
                    AppComponents.dropdownMenu(
                        expanded = true,
                        onDismissRequest = { isRunMenuVisible = false },
                    ) {
                        quickRuns.forEach { quickRun ->
                            AppComponents.menuItem(
                                text = { AppComponents.menuItemLabel(quickRun.name) },
                                leadingIcon = {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    isRunMenuVisible = false
                                    state.start(quickRun.id, backgroundColor, foregroundColor)
                                },
                                colors = AppColors.menuItemColors(),
                            )
                        }
                    }
                }
            }

            panelAction(
                icon = Icons.Default.Close,
                contentDescription = stringResource("action.close"),
                onClick = onClose,
                modifier = Modifier.testTag("bottom-panel-close"),
            )
        },
    )
}

@Composable
internal fun quickRunsEmptyState(
    quickRuns: List<QuickRun>,
    isReady: Boolean,
    onRun: (QuickRun) -> Unit,
    modifier: Modifier = Modifier,
    hasWorkspace: Boolean = true,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            !hasWorkspace -> Text(stringResource("quickRun.noWorkspace"), style = AppTextStyles.bodySecondary)

            !isReady -> CircularProgressIndicator()

            quickRuns.isEmpty() -> Text(stringResource("quickRun.empty"), style = AppTextStyles.bodySecondary)

            else -> Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
                Text(stringResource("quickRun.empty.start"), style = AppTextStyles.bodySecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    quickRuns.forEach { quickRun ->
                        quickRunStartChip(quickRun = quickRun, onClick = { onRun(quickRun) })
                    }
                }
            }
        }
    }
}

/** A compact launcher for one saved Quick Run; a long name is cut off and shown in full in a tooltip. */
@Composable
private fun quickRunStartChip(quickRun: QuickRun, onClick: () -> Unit) {
    var isTruncated by remember(quickRun.name) { mutableStateOf(false) }
    themedTooltip(text = if (isTruncated) quickRun.name else "") {
        AssistChip(
            onClick = onClick,
            label = {
                Text(
                    text = quickRun.name,
                    style = AppTextStyles.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { isTruncated = it.hasVisualOverflow },
                    modifier = Modifier.widthIn(max = QuickRunChipLabelMaxWidth),
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = stringResource("quickRun.action.run"),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(AssistChipDefaults.IconSize),
                )
            },
            modifier = Modifier
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag("quick-run-start-${quickRun.id}"),
        )
    }
}

private val QuickRunChipLabelMaxWidth = 200.dp

@Composable
private fun sessionLeading(status: QuickRunStatus, isDebug: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
        if (isDebug) {
            Icon(
                imageVector = Icons.Default.BugReport,
                contentDescription = null,
                modifier = Modifier.size(14.dp).testTag("quick-run-debug-icon"),
            )
        }
        statusDot(statusColor(status))
    }
}

@Composable
private fun statusDot(color: Color) {
    Canvas(Modifier.size(8.dp)) {
        drawCircle(color)
    }
}

@Composable
private fun quickRunStatusLine(session: QuickRunSession) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Spacing.small),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(statusText(session), style = AppTextStyles.caption, maxLines = 1)
        Text(
            text = session.resolvedWorkingDirectory?.absolutePath
                ?: session.quickRun.workingDirectory.ifBlank { stringResource("quickRun.workingDirectory.workspace") },
            style = AppTextStyles.caption,
            maxLines = 1,
        )
        session.fallbackNotice?.let { notice ->
            Text(notice, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.error, maxLines = 1)
        }
    }
}

@Composable
private fun statusText(session: QuickRunSession): String = when (val status = session.status) {
    QuickRunStatus.Starting -> stringResource("quickRun.status.starting")
    QuickRunStatus.Running -> stringResource("quickRun.status.running")
    is QuickRunStatus.Exited -> stringResource("quickRun.status.exited", status.code)
    QuickRunStatus.Stopped -> stringResource("quickRun.status.stopped")
    is QuickRunStatus.Failed -> status.message
}

@Composable
private fun statusColor(status: QuickRunStatus): Color = when (status) {
    QuickRunStatus.Starting -> MaterialTheme.colorScheme.tertiary
    QuickRunStatus.Running -> MaterialTheme.colorScheme.primary
    is QuickRunStatus.Exited -> MaterialTheme.colorScheme.onSurfaceVariant
    QuickRunStatus.Stopped -> MaterialTheme.colorScheme.outline
    is QuickRunStatus.Failed -> MaterialTheme.colorScheme.error
}
