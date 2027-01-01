/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * Collapsible section displaying AI tool calls above the response text.
 * Shows "▶ Running tool… (Ns)" with a live elapsed timer while any tool is active, "▶ Used N
 * tool(s)" once all are done. Auto-expands when a tool starts running; collapses manually.
 *
 * The elapsed timer gives feedback during long-running tool calls (e.g. shell commands) where
 * no other events would otherwise indicate the AI is still working.
 *
 * Calls with a [ToolCallInfo.display] read as "Read Panel.kt L1–90"; [files] makes their file
 * names open the file (Agent view only).
 */
@Composable
internal fun toolCallsSection(
    toolCalls: List<ToolCallInfo>,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    files: ToolCallFiles? = null,
) {
    val hasRunning = toolCalls.any { it.status == ToolCallStatus.RUNNING }

    // Live elapsed-seconds ticker driven by the earliest still-running call's start time —
    // stops once every call in this group has completed.
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(hasRunning) {
        while (hasRunning) {
            nowMillis = System.currentTimeMillis()
            delay(1.seconds)
        }
    }
    val earliestRunningStart = toolCalls
        .filter { it.status == ToolCallStatus.RUNNING }
        .minOfOrNull { it.startedAtMillis }

    val headerText = if (hasRunning && earliestRunningStart != null) {
        val elapsedSeconds = ((nowMillis - earliestRunningStart) / 1000).coerceAtLeast(0)
        stringResource("tool.call.header.running", elapsedSeconds)
    } else {
        stringResource("tool.call.header.done", toolCalls.size)
    }
    val headerColor = AppColors.secondaryIconColor()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.small),
    ) {
        // Collapsed / expanded header row — full width, hand cursor
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(vertical = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Icon(
                imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = headerColor,
            )
            Text(
                text = headerText,
                style = AppTextStyles.hint,
                color = headerColor,
            )
        }

        // Expanded: one row per tool call, capped to a scrollable viewport so a turn with
        // many calls doesn't blow out the whole message bubble.
        if (isExpanded) {
            val listScroll = rememberScrollState()
            var viewportHeightPx by remember { mutableStateOf(0) }

            // Keep the most recently added call in view as new ones stream in.
            LaunchedEffect(toolCalls.size) {
                if (hasRunning) listScroll.animateScrollTo(listScroll.maxValue)
            }

            Box(modifier = Modifier.fillMaxWidth().onSizeChanged { viewportHeightPx = it.height }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(listScroll)
                        .padding(top = Spacing.extraSmall, bottom = Spacing.extraSmall, end = Spacing.small),
                    verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                ) {
                    toolCalls.forEach { toolCall ->
                        toolCallRow(toolCall, files)
                    }
                }
                // Only render once we know the viewport height (after the first layout pass),
                // and only when there's actually overflow to scroll through.
                if (viewportHeightPx > 0 && listScroll.maxValue > 0) {
                    VerticalScrollbar(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .height(with(LocalDensity.current) { viewportHeightPx.toDp() }),
                        adapter = rememberScrollbarAdapter(listScroll),
                        style = AppComponents.scrollbarStyle(),
                    )
                }
            }
        }
    }
}

/**
 * Single row showing a tool name, its running/done/failed status icon, and an optional
 * expandable section with the raw arguments and result.
 *
 * Uses a blockquote-style left accent bar coloured by status: running → neutral,
 * done → primary, failed → error.
 */
@Composable
private fun toolCallRow(toolCall: ToolCallInfo, files: ToolCallFiles?) {
    val state = ToolCallRowState.of(toolCall)
    var areDetailsExpanded by remember { mutableStateOf(false) }

    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(color = AppColors.statusAccentColor(state.tone), shape = RoundedCornerShape(2.dp)),
        )
        Column(modifier = Modifier.weight(1f).padding(start = Spacing.small)) {
            toolCallHeader(toolCall, state, areDetailsExpanded, files, onToggleDetails = { areDetailsExpanded = !areDetailsExpanded })
            if (areDetailsExpanded && state.hasDetails) {
                toolCallDetails(toolCall = toolCall, pathListDisplay = state.pathListDisplay, arguments = state.shownArguments, files = files)
            }
        }
    }
}

/** Icon, label and status; once done, a chevron and a click open the details. */
@Composable
private fun toolCallHeader(
    toolCall: ToolCallInfo,
    state: ToolCallRowState,
    areDetailsExpanded: Boolean,
    files: ToolCallFiles?,
    onToggleDetails: () -> Unit,
) {
    val statusColor = AppColors.statusIconColor(state.tone)
    val toggleModifier = if (state.isExpandable) {
        Modifier
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = onToggleDetails)
            .pointerHoverIcon(PointerIcon.Hand)
    } else {
        Modifier
    }
    Row(
        modifier = Modifier.fillMaxWidth().then(toggleModifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Icon(imageVector = Icons.Default.Build, contentDescription = null, modifier = Modifier.size(12.dp), tint = statusColor)
        toolCallLabel(toolCall, state, files)
        toolCallStatusIcon(state, statusColor)
        if (state.isExpandable) {
            Icon(
                imageVector = if (areDetailsExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = AppColors.tertiaryIconColor(),
            )
        }
    }
}

/** "Read Panel.kt L1–90" for calls with a display; otherwise the tool name, or the skill for a Skill call. */
@Composable
private fun RowScope.toolCallLabel(toolCall: ToolCallInfo, state: ToolCallRowState, files: ToolCallFiles?) {
    val display = state.display
    if (display != null) {
        toolCallDisplayLine(display, isRunning = !state.isDone, fallbackName = toolCall.toolName, files = files)
        return
    }
    Text(
        text = if (state.isSkillCall) stringResource("tool.call.skill.label", toolCall.arguments ?: toolCall.toolName) else toolCall.toolName,
        style = AppTextStyles.hint,
        modifier = Modifier.weight(1f),
    )
}

@Composable
private fun toolCallStatusIcon(state: ToolCallRowState, color: Color) {
    when {
        !state.isDone -> Text(text = "⏳", style = AppTextStyles.hint, color = color)

        state.hasFailed -> Icon(
            imageVector = Icons.Default.Close,
            contentDescription = stringResource("tool.call.status.failed"),
            modifier = Modifier.size(12.dp),
            tint = color,
        )

        else -> Icon(
            imageVector = Icons.Default.Check,
            contentDescription = stringResource("tool.call.status.done"),
            modifier = Modifier.size(12.dp),
            tint = color,
        )
    }
}

/**
 * Expanded part of a tool-call row: every path of [pathListDisplay], then [arguments] (the new
 * text of an edit or create, or the pretty-printed input), then the result.
 */
@Composable
private fun toolCallDetails(
    toolCall: ToolCallInfo,
    pathListDisplay: ToolCallDisplay?,
    arguments: String?,
    files: ToolCallFiles?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        pathListDisplay?.let { display -> toolCallPathList(display, files) }
        if (arguments != null) {
            val kind = toolCall.display?.kind
            val input = remember(arguments, kind) { toolCallInputText(arguments, kind) }
            toolCallDetailSection(
                label = stringResource(if (input.isNewText) "tool.call.detail.new.text" else "tool.call.detail.arguments"),
                content = input.text,
            )
        }
        val toolResult = toolCall.result
        if (!toolResult.isNullOrBlank()) {
            toolCallDetailSection(
                label = stringResource("tool.call.detail.result"),
                content = toolResult,
                labelColor = if (toolCall.hasFailed) AppColors.warningColor() else null,
            )
        }
    }
}

/**
 * A small labelled text block used inside an expanded tool-call row.
 */
@Composable
private fun toolCallDetailSection(
    label: String,
    content: String,
    labelColor: Color? = null,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = AppTextStyles.hint,
            color = labelColor ?: AppColors.secondaryIconColor(),
        )
        SelectionContainer {
            Text(
                text = content,
                style = AppTextStyles.codeSecondary,
                color = AppColors.secondaryIconColor(),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = AppColors.codeBlockBackground(),
                        shape = RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
            )
        }
    }
}
