/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.state.QuickRunStartRequest
import io.askimo.ui.agent.quickrun.state.QuickRunStatus
import io.askimo.ui.agent.quickrun.state.recentQuickRuns
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Color as AwtColor

@Composable
internal fun quickRunControl(
    state: QuickRunPanelState,
    onShowQuickRuns: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The header hosts the dialog; drop a pending request when it leaves, so it does not reappear later.
    DisposableEffect(state) {
        onDispose {
            state.dismissQuickRunDialog()
            state.dismissManageQuickRuns()
            state.dismissStartRequest()
        }
    }

    val isReady by state.quickRunsReady.collectAsState()
    val readyCursor = if (isReady) PointerIcon.Hand else PointerIcon.Default
    val dialogRequest = state.dialogRequest
    val isManageDialogRequested = state.isManageDialogRequested
    val sessions = state.sessions
    val quickRuns = state.recentQuickRuns()
    val runQuickRun = quickRuns.firstOrNull()
    val background = MaterialTheme.colorScheme.surface.toAwtColor()
    val foreground = MaterialTheme.colorScheme.onSurface.toAwtColor()
    val activeColor = MaterialTheme.colorScheme.primary
    var isMenuExpanded by remember { mutableStateOf(false) }

    // Run menu, editor and file tree requests land here, so they start with the same terminal colors and show the
    // panel, as the dropdown does.
    val startRequest = state.startRequest
    LaunchedEffect(startRequest, isReady) {
        if (startRequest != null && isReady) {
            state.consumeStartRequest(startRequest)
            if (state.startFrom(startRequest, quickRuns, background, foreground)) onShowQuickRuns()
        }
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (runQuickRun == null) {
            Button(
                onClick = state::requestAddQuickRun,
                enabled = isReady,
                modifier = Modifier.pointerHoverIcon(readyCursor).testTag("quick-run-header-add"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.extraSmall))
                Text(stringResource("quickRun.action.add"))
            }
        } else {
            val runLabel = stringResource("quickRun.action.runNamed", runQuickRun.name)
            var isRunLabelTruncated by remember(runQuickRun.name) { mutableStateOf(false) }
            themedTooltip(text = if (isRunLabelTruncated) runLabel else "") {
                Button(
                    onClick = {
                        state.start(runQuickRun.id, background, foreground)
                        onShowQuickRuns()
                    },
                    enabled = isReady,
                    modifier = Modifier.pointerHoverIcon(readyCursor).testTag("quick-run-header-run"),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.extraSmall))
                    Text(
                        text = runLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { isRunLabelTruncated = it.hasVisualOverflow },
                        modifier = Modifier.widthIn(max = 160.dp),
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { isMenuExpanded = true },
                    enabled = isReady,
                    modifier = Modifier.size(36.dp).pointerHoverIcon(readyCursor).testTag("quick-run-header-menu"),
                ) {
                    Icon(
                        Icons.Default.ArrowDropDown,
                        contentDescription = stringResource("quickRun.action.menu"),
                    )
                }
                AppComponents.dropdownMenu(
                    expanded = isMenuExpanded,
                    onDismissRequest = { isMenuExpanded = false },
                ) {
                    quickRuns.forEach { quickRun ->
                        val isRunning = sessions.any { session ->
                            session.quickRun.id == quickRun.id &&
                                (session.status == QuickRunStatus.Starting || session.status == QuickRunStatus.Running)
                        }
                        AppComponents.menuItem(
                            text = { AppComponents.menuItemLabel(quickRun.name) },
                            leadingIcon = {
                                if (isRunning) {
                                    Canvas(Modifier.size(8.dp)) {
                                        drawCircle(activeColor)
                                    }
                                } else {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            },
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            isMenuExpanded = false
                                            state.requestEditQuickRun(quickRun.id)
                                        },
                                        modifier = Modifier
                                            .size(32.dp)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .testTag("quick-run-edit-${quickRun.id}"),
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = stringResource("action.edit"),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            isMenuExpanded = false
                                            state.requestDeleteQuickRun(quickRun.id)
                                        },
                                        modifier = Modifier
                                            .size(32.dp)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .testTag("quick-run-delete-${quickRun.id}"),
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = stringResource("action.delete"),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                            onClick = {
                                isMenuExpanded = false
                                state.start(quickRun.id, background, foreground)
                                onShowQuickRuns()
                            },
                            modifier = Modifier.testTag("quick-run-menu-item-${quickRun.id}"),
                            colors = AppColors.menuItemColors(),
                        )
                    }
                    HorizontalDivider()
                    AppComponents.menuItem(
                        text = { Text(stringResource("quickRun.action.add")) },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            isMenuExpanded = false
                            state.requestAddQuickRun()
                        },
                        colors = AppColors.menuItemColors(),
                    )
                }
            }
        }
    }

    if (dialogRequest != null && isReady) {
        quickRunDialog(state, dialogRequest, onShowQuickRuns)
    }
    if (isManageDialogRequested && dialogRequest == null && isReady) {
        quickRunManagerDialog(
            state = state,
            onDismiss = state::dismissManageQuickRuns,
        )
    }
}

private fun Color.toAwtColor(): AwtColor = AwtColor(toArgb(), true)

/** Starts [request] with the panel's terminal colors. False when it names a Quick Run that no longer exists. */
private fun QuickRunPanelState.startFrom(
    request: QuickRunStartRequest,
    quickRuns: List<QuickRun>,
    background: AwtColor,
    foreground: AwtColor,
): Boolean = when (request) {
    is QuickRunStartRequest.Saved -> quickRuns.any { it.id == request.quickRunId }.also { exists ->
        if (exists) start(request.quickRunId, background, foreground)
    }

    is QuickRunStartRequest.Target -> {
        runTarget(request, background, foreground)
        true
    }
}
