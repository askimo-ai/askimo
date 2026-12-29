/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.debug.DebugFrame
import io.askimo.core.debug.DebugState
import io.askimo.ui.agent.debug.model.VariableRow
import io.askimo.ui.agent.debug.model.locationLabel
import io.askimo.ui.agent.debug.model.sourcePosition
import io.askimo.ui.agent.debug.model.title
import io.askimo.ui.agent.debug.state.DebugRun
import io.askimo.ui.agent.debug.state.DebugVariableTree
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.panelAction
import io.askimo.ui.common.ui.themedTooltip

internal const val DEBUG_PANE_TEST_TAG = "debug-pane"
internal const val DEBUG_RESUME_TEST_TAG = "debug-resume"
internal const val DEBUG_STEP_OVER_TEST_TAG = "debug-step-over"
internal const val DEBUG_STEP_INTO_TEST_TAG = "debug-step-into"
internal const val DEBUG_STEP_OUT_TEST_TAG = "debug-step-out"

internal fun debugFrameTestTag(index: Int) = "debug-frame-$index"

internal fun debugVariableTestTag(id: Long) = "debug-variable-$id"

/**
 * The debugger beside a debug run's terminal: the step controls, and while the program is stopped, its call stack and
 * the variables of the selected frame. Before and after, one line says where the run stands.
 */
@Composable
internal fun debugPane(run: DebugRun, modifier: Modifier = Modifier) {
    val state by run.state.collectAsState()
    Column(modifier = modifier.background(MaterialTheme.colorScheme.surface).testTag(DEBUG_PANE_TEST_TAG)) {
        debugToolbar(run, isPaused = state is DebugState.Paused)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (val current = state) {
                is DebugState.Paused -> pausedContent(run, current)
                DebugState.Connecting -> statusText("debug.pane.connecting")
                DebugState.Running -> statusText("debug.pane.running")
                is DebugState.Ended -> statusText(if (run.hasExitedEarly) "debug.pane.exitedEarly" else "debug.pane.ended")
            }
        }
    }
}

@Composable
private fun debugToolbar(run: DebugRun, isPaused: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small),
        horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A label first keeps the first button's tooltip over the pane, never over the terminal beside it.
        Text(text = stringResource("debug.pane.title"), style = AppTextStyles.caption, modifier = Modifier.padding(end = Spacing.small))
        toolbarAction(
            label = stringResource("debug.pane.resume"),
            icon = Icons.Default.PlayArrow,
            enabled = isPaused,
            tag = DEBUG_RESUME_TEST_TAG,
            onClick = run::resume,
        )
        toolbarAction(
            label = stringResource("debug.pane.stepOver"),
            icon = Icons.AutoMirrored.Filled.ArrowForward,
            enabled = isPaused,
            tag = DEBUG_STEP_OVER_TEST_TAG,
            onClick = run::stepOver,
        )
        toolbarAction(
            label = stringResource("debug.pane.stepInto"),
            icon = Icons.Default.ArrowDownward,
            enabled = isPaused,
            tag = DEBUG_STEP_INTO_TEST_TAG,
            onClick = run::stepInto,
        )
        toolbarAction(
            label = stringResource("debug.pane.stepOut"),
            icon = Icons.Default.ArrowUpward,
            enabled = isPaused,
            tag = DEBUG_STEP_OUT_TEST_TAG,
            onClick = run::stepOut,
        )
    }
}

@Composable
private fun toolbarAction(label: String, icon: ImageVector, enabled: Boolean, tag: String, onClick: () -> Unit) {
    themedTooltip(text = label, placement = TooltipPlacement.BOTTOM) {
        panelAction(
            icon = icon,
            contentDescription = label,
            onClick = onClick,
            modifier = Modifier.testTag(tag),
            enabled = enabled,
            colors = AppColors.primaryIconButtonColors(),
        )
    }
}

@Composable
private fun statusText(key: String) {
    Box(modifier = Modifier.fillMaxSize().padding(Spacing.large), contentAlignment = Alignment.Center) {
        Text(text = stringResource(key), style = AppTextStyles.bodySecondary)
    }
}

@Composable
private fun pausedContent(run: DebugRun, paused: DebugState.Paused) {
    Row(modifier = Modifier.fillMaxSize()) {
        callStack(run, paused, Modifier.weight(1f).fillMaxHeight())
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        variables(run, paused, Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun sectionTitle(key: String) {
    Text(
        text = stringResource(key),
        style = AppTextStyles.caption,
        modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
    )
}

@Composable
private fun callStack(run: DebugRun, paused: DebugState.Paused, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(paused.stop) { listState.scrollToItem(0) }
    Column(modifier = modifier) {
        sectionTitle("debug.pane.callStack")
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(paused.frames) { index, frame ->
                    frameRow(frame, isSelected = index == paused.selected, onSelect = { run.selectFrame(index) }, index = index)
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
private fun frameRow(frame: DebugFrame, isSelected: Boolean, onSelect: () -> Unit, index: Int) {
    val hasSource = frame.sourcePosition() != null
    val dimmed = if (hasSource) Color.Unspecified else AppColors.disabledContentColor()
    val background = if (isSelected) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent
    themedTooltip(text = if (hasSource) "" else stringResource("debug.pane.noSource")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(background)
                .then(if (hasSource) Modifier.clickable(onClick = onSelect).pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall)
                .testTag(debugFrameTestTag(index)),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = frame.title(),
                style = AppTextStyles.code,
                color = dimmed,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = frame.locationLabel(),
                style = AppTextStyles.codeSecondary,
                color = dimmed,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun variables(run: DebugRun, paused: DebugState.Paused, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val tree = remember(run, paused.stop, paused.selected) { DebugVariableTree({ run.expand(it) }, scope) }
    val rows = tree.rows(paused.variables)
    val listState = rememberLazyListState()
    Column(modifier = modifier) {
        sectionTitle("debug.pane.variables")
        if (!paused.hasVariableInfo) {
            Text(
                text = stringResource("debug.pane.noVariableInfo"),
                style = AppTextStyles.hint,
                modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(rows, key = { _, row -> row.variable.id }) { _, row ->
                    variableRow(row, onToggle = { tree.toggle(row.variable) })
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
private fun variableRow(row: VariableRow, onToggle: () -> Unit) {
    val variable = row.variable
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (variable.hasChildren) Modifier.clickable(onClick = onToggle).pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .padding(start = Spacing.small + Spacing.medium * row.depth, end = Spacing.small, top = 1.dp, bottom = 1.dp)
            .testTag(debugVariableTestTag(variable.id)),
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (variable.hasChildren) {
            Icon(
                imageVector = if (row.isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        } else {
            Spacer(Modifier.width(16.dp))
        }
        Text(text = "${variable.name} = ${variable.value}", style = AppTextStyles.code, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (variable.type.isNotEmpty()) {
            Text(text = variable.type.substringAfterLast('.'), style = AppTextStyles.codeSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
