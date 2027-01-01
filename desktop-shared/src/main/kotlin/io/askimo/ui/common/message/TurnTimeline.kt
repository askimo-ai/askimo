/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.chat.dto.stableKey
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.markdownText
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * Renders timeline groups in chronological order — tool-call and thinking groups reuse the
 * collapsible sections ([toolCallsSection]/[thinkingSection]); token groups render as
 * markdown; status groups show as a small muted subtitle. Each group's expand/collapse state
 * is keyed by its content (see [timelineItems]), not list position, since `grouped()` can drop
 * earlier groups as new entries stream in, shifting later groups' *indices* even when their
 * *content* is unchanged — an index-based key would misattach state to the wrong group.
 *
 * Used for both the live streaming turn and finalized/historical AI messages (via
 * [messageBubble]'s `customBody`), so ordering stays consistent in both.
 */
@Composable
internal fun turnTimelineView(
    groups: List<TurnTimelineGroup>,
    isStreaming: Boolean,
    messageId: String? = null,
    onLinkClick: ((url: String) -> Unit)? = null,
    toolCallFiles: ToolCallFiles? = null,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        timelineItems(groups, isStreaming).forEach { item ->
            key(item.renderKey) {
                timelineGroup(item, messageId, onLinkClick, toolCallFiles)
            }
        }

        // After the last tool call finishes, there's a gap while the model processes the
        // result before emitting the next chunk. Show a ticking "Processing..." row for that
        // window; it disappears once a new thinking/token group is appended.
        if (showsProcessingIndicator(groups, isStreaming)) {
            key("processing:" + groups.last().stableKey()) {
                aiProcessingIndicator()
            }
        }
    }
}

@Composable
private fun timelineGroup(item: TimelineItem, messageId: String?, onLinkClick: ((url: String) -> Unit)?, toolCallFiles: ToolCallFiles?) {
    when (val group = item.group) {
        is TurnTimelineGroup.StatusGroup -> statusGroupView(group.entries.last().text, item)

        is TurnTimelineGroup.ToolGroup -> toolGroupView(group, item.isStreamingTail, toolCallFiles)

        // A blank thinking group carries nothing worth showing.
        is TurnTimelineGroup.ThinkingGroup -> if (group.text.isNotBlank()) thinkingGroupView(group.text, item.isStreamingTail, onLinkClick)

        is TurnTimelineGroup.TokenGroup -> markdownText(
            markdown = group.text,
            modifier = Modifier.fillMaxWidth().padding(start = Spacing.medium, end = 48.dp),
            messageId = messageId,
            onLinkClick = onLinkClick,
        )
    }
}

/** While still live, a ticking elapsed suffix shows identical ambient updates are in progress rather than stuck. */
@Composable
private fun statusGroupView(text: String, item: TimelineItem) {
    if (item.isStreamingTail) {
        tickingStatusText(text = text, tickerKey = item.stableKey)
    } else {
        Text(
            text = text,
            style = AppTextStyles.caption,
            color = AppColors.secondaryIconColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Collapses once no longer the actively-streaming step, so a long agentic run doesn't leave dozens of
 * expanded sections. Still user-toggleable afterwards.
 */
@Composable
private fun toolGroupView(group: TurnTimelineGroup.ToolGroup, isStreamingTail: Boolean, toolCallFiles: ToolCallFiles?) {
    var isExpanded by remember { mutableStateOf(true) }
    LaunchedEffect(isStreamingTail) {
        if (!isStreamingTail) isExpanded = false
    }
    toolCallsSection(
        toolCalls = group.entries.map { it.toolCall },
        isExpanded = isExpanded,
        onToggle = { isExpanded = !isExpanded },
        files = toolCallFiles,
    )
}

@Composable
private fun thinkingGroupView(text: String, isStreamingTail: Boolean, onLinkClick: ((url: String) -> Unit)?) {
    var isExpanded by remember { mutableStateOf(true) }
    thinkingSection(
        thinkingContent = text,
        // "Thinking..." while streaming tail, "Thought" once superseded.
        isStreaming = isStreamingTail,
        isExpanded = isExpanded,
        onToggle = { isExpanded = !isExpanded },
        onLinkClick = onLinkClick,
    )
}

/**
 * Ticking "AI is processing..." row shown after the last tool call in a turn finishes, while
 * the model works on the result before its next chunk (see [turnTimelineView]). Elapsed count
 * starts when this composable first appears; the row disappears once the caller stops
 * rendering it.
 */
@Composable
private fun aiProcessingIndicator() {
    val startedAtMillis = remember { System.currentTimeMillis() }
    var nowMillis by remember { mutableStateOf(startedAtMillis) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1.seconds)
        }
    }
    val elapsedSeconds = ((nowMillis - startedAtMillis) / 1000).coerceAtLeast(0)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource("message.processing", elapsedSeconds),
            style = AppTextStyles.hint,
            color = AppColors.secondaryIconColor(),
            fontStyle = FontStyle.Italic,
        )
    }
}

/**
 * Renders a [TurnTimelineGroup.StatusGroup]'s text with a live "(Ns)" elapsed suffix while it's
 * still the actively-streaming group — a generic stand-in for any agent's ambient "still
 * working" status, not tied to a specific agent's text or event shape.
 *
 * Restarts when [tickerKey] changes (the status text changed) and freezes once
 * [turnTimelineView] stops treating this group as the streaming tail.
 */
@Composable
private fun tickingStatusText(text: String, tickerKey: String) {
    val startedAtMillis = remember(tickerKey) { System.currentTimeMillis() }
    var nowMillis by remember(tickerKey) { mutableStateOf(startedAtMillis) }
    LaunchedEffect(tickerKey) {
        while (true) {
            delay(1.seconds)
            nowMillis = System.currentTimeMillis()
        }
    }
    val elapsedSeconds = ((nowMillis - startedAtMillis) / 1000).coerceAtLeast(0)

    Text(
        text = stringResource("message.status.elapsed", text, elapsedSeconds),
        style = AppTextStyles.caption,
        color = AppColors.secondaryIconColor(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}
