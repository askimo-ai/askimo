/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.plan

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.plan.domain.PlanExecution
import io.askimo.core.util.TimeUtil
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.PanelLayoutPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Cursor

/**
 * Collapsible right-side panel for plan run history,
 */
@Composable
fun planHistorySidePanel(
    executions: List<PlanExecution>,
    onDeleteExecution: (String) -> Unit,
    onRestoreInputs: (PlanExecution) -> Unit,
    onPinExecution: ((PlanExecution) -> Unit)? = null,
    pinnedExecutionId: String? = null,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var panelWidth by remember {
        mutableStateOf(PanelLayoutPreferences.getPlanHistorySidePanelWidth().dp)
    }

    val targetWidth = if (isExpanded) panelWidth else PLAN_HISTORY_COLLAPSED_WIDTH
    val animatedWidth by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = tween(durationMillis = 300),
    )

    Card(
        modifier = modifier.width(animatedWidth).fillMaxHeight(),
        shape = RectangleShape,
        colors = AppColors.sidebarCardColors(),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (isExpanded) {
                planHistoryResizeHandle(
                    onResize = { dragDelta -> panelWidth = resizedPlanHistoryPanelWidth(panelWidth, dragDelta) },
                    onResizeEnd = { PanelLayoutPreferences.setPlanHistorySidePanelWidth(panelWidth.value.toInt()) },
                )
                planHistoryContent(
                    executions = executions,
                    pinnedExecutionId = pinnedExecutionId,
                    onDeleteExecution = onDeleteExecution,
                    onRestoreInputs = onRestoreInputs,
                    onPinExecution = onPinExecution,
                    onCollapse = { onExpandedChange(false) },
                    modifier = Modifier.weight(1f),
                )
            }

            planHistoryRail(isExpanded = isExpanded, onExpandedChange = onExpandedChange)
        }
    }
}

/** Thin draggable strip on the panel's left edge; [onResize] gets the horizontal drag distance. */
@Composable
private fun planHistoryResizeHandle(
    onResize: (Dp) -> Unit,
    onResizeEnd: () -> Unit,
) {
    val currentOnResize by rememberUpdatedState(onResize)
    val currentOnResizeEnd by rememberUpdatedState(onResizeEnd)

    Box(
        modifier = Modifier
            .width(4.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.W_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        currentOnResize(dragAmount.x.toDp())
                    },
                    onDragEnd = { currentOnResizeEnd() },
                )
            },
    )
}

@Composable
private fun planHistoryContent(
    executions: List<PlanExecution>,
    pinnedExecutionId: String?,
    onDeleteExecution: (String) -> Unit,
    onRestoreInputs: (PlanExecution) -> Unit,
    onPinExecution: ((PlanExecution) -> Unit)?,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(Spacing.large),
    ) {
        planHistoryHeader(count = executions.size, onCollapse = onCollapse)

        Spacer(modifier = Modifier.height(Spacing.medium))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(Spacing.medium))

        planHistoryList(
            executions = executions,
            pinnedExecutionId = pinnedExecutionId,
            onDeleteExecution = onDeleteExecution,
            onRestoreInputs = onRestoreInputs,
            onPinExecution = onPinExecution,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

@Composable
private fun planHistoryHeader(
    count: Int,
    onCollapse: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                Icons.Default.History,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource("plans.history.title"),
                style = AppTextStyles.sectionTitle,
                fontWeight = FontWeight.Bold,
            )
            if (count > 0) {
                planHistoryCountBadge(count)
            }
        }
        IconButton(
            onClick = onCollapse,
            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                imageVector = Icons.Default.Remove,
                contentDescription = stringResource("panel.collapse"),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun planHistoryCountBadge(count: Int) {
    Box(
        modifier = Modifier
            .background(
                AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                shape = MaterialTheme.shapes.extraSmall,
            )
            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
    ) {
        Text(
            text = "$count",
            style = AppTextStyles.hint,
        )
    }
}

@Composable
private fun planHistoryList(
    executions: List<PlanExecution>,
    pinnedExecutionId: String?,
    onDeleteExecution: (String) -> Unit,
    onRestoreInputs: (PlanExecution) -> Unit,
    onPinExecution: ((PlanExecution) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        val scrollState = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(end = Spacing.small) // room for scrollbar
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            if (executions.isEmpty()) {
                Text(
                    text = stringResource("plans.history.empty"),
                    style = AppTextStyles.bodySecondary,
                    modifier = Modifier.padding(top = Spacing.small),
                )
            } else {
                executions.forEach { execution ->
                    planHistoryItem(
                        execution = execution,
                        isPinned = execution.id == pinnedExecutionId,
                        onDelete = { onDeleteExecution(execution.id) },
                        onRestoreInputs = { onRestoreInputs(execution) },
                        onPin = planHistoryPinAction(execution, onPinExecution),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

/** Always-visible narrow column holding the button that expands or collapses the panel. */
@Composable
private fun planHistoryRail(
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(PLAN_HISTORY_COLLAPSED_WIDTH)
            .fillMaxHeight()
            .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED))
            .padding(vertical = Spacing.large, horizontal = Spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.large),
    ) {
        themedTooltip(text = stringResource("plans.history.title")) {
            IconButton(
                onClick = { onExpandedChange(!isExpanded) },
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        color = if (isExpanded) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = MaterialTheme.shapes.small,
                    )
                    .pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = stringResource("plans.history.title"),
                    tint = if (isExpanded) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun planHistoryItem(
    execution: PlanExecution,
    isPinned: Boolean = false,
    onDelete: () -> Unit,
    onRestoreInputs: () -> Unit,
    onPin: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    themedTooltip(text = planHistoryTooltip(stringResource("plans.history.restore"), execution)) {
        Surface(
            modifier = modifier
                .hoverable(interactionSource)
                .clickable(onClick = onRestoreInputs)
                .pointerHoverIcon(PointerIcon.Hand),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 1.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                planHistoryItemSummary(execution = execution, modifier = Modifier.weight(1f))
                planHistoryItemActions(
                    isHovered = isHovered,
                    isPinned = isPinned,
                    onPin = onPin,
                    onDelete = onDelete,
                )
            }
        }
    }
}

@Composable
private fun planHistoryItemSummary(
    execution: PlanExecution,
    modifier: Modifier = Modifier,
) {
    val statusColor = planHistoryStatusColor(
        status = execution.status,
        error = MaterialTheme.colorScheme.error,
        outline = MaterialTheme.colorScheme.outline,
        idle = AppColors.tertiaryIconColor(),
    )
    val runsLabel = planHistoryRunsLabel(execution.runCount)

    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(statusColor, MaterialTheme.shapes.extraSmall),
        )
        Column {
            Text(
                text = planHistoryStatusLabel(execution.status),
                style = AppTextStyles.caption,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = TimeUtil.formatDisplay(execution.createdAt),
                style = AppTextStyles.hint,
                color = AppColors.secondaryIconColor(),
            )
            if (runsLabel != null) {
                Text(
                    text = runsLabel,
                    style = AppTextStyles.hint,
                    color = AppColors.secondaryIconColor(),
                )
            }
            planHistoryInputs(execution.inputs)
        }
    }
}

@Composable
private fun planHistoryInputs(inputs: Map<String, String>) {
    if (inputs.isEmpty()) return

    Spacer(modifier = Modifier.height(Spacing.extraSmall))
    planHistoryInputPreviews(inputs).forEach { preview ->
        Text(
            text = preview,
            style = AppTextStyles.hint,
            color = AppColors.tertiaryIconColor(),
            maxLines = 1,
        )
    }
}

/** Pin and delete buttons, shown only while the item is hovered. */
@Composable
private fun planHistoryItemActions(
    isHovered: Boolean,
    isPinned: Boolean,
    onPin: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (isHovered) {
            if (onPin != null) {
                planHistoryPinButton(isPinned = isPinned, onPin = onPin)
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource("action.delete"),
                    tint = AppColors.destructiveIconColor(),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun planHistoryPinButton(
    isPinned: Boolean,
    onPin: () -> Unit,
) {
    val label = stringResource(if (isPinned) "plans.result.unpin" else "plans.result.pin")

    themedTooltip(text = label) {
        IconButton(
            onClick = onPin,
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.PushPin,
                contentDescription = label,
                tint = if (isPinned) MaterialTheme.colorScheme.onSurface else AppColors.tertiaryIconColor(),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
