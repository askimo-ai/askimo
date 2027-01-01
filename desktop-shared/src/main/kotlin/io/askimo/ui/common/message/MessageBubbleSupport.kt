/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.chat.dto.renderKey
import io.askimo.core.chat.dto.stableKey
import io.askimo.ui.common.theme.AppColors
import java.util.Locale
import kotlin.time.Instant

// Decisions behind the message bubbles and the turn timeline, kept out of the composables so they can be tested.

/** Widest a user bubble gets: most of a narrow window, less of a wide one. */
internal fun userBubbleMaxWidth(maxWidth: Dp): Dp = when {
    maxWidth < 600.dp -> (maxWidth * 0.9f).coerceAtLeast(200.dp)
    maxWidth < 1200.dp -> (maxWidth * 0.70f).coerceAtMost(700.dp)
    else -> (maxWidth * 0.55f).coerceAtMost(850.dp)
}

/** Makes a message clickable (with a hand cursor) when [onClick] is set. */
internal fun Modifier.messageClick(onClick: (() -> Unit)?): Modifier = if (onClick != null) {
    clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
} else {
    this
}

/** Opens the message (e.g. from search results); null unless the message is saved and a handler is set. */
internal fun messageClickAction(message: ChatMessageDTO, onMessageClick: ((String, Instant) -> Unit)?): (() -> Unit)? {
    val messageId = message.id
    val timestamp = message.timestamp
    if (onMessageClick == null || messageId == null || timestamp == null) return null
    return { onMessageClick(messageId, timestamp) }
}

internal fun isLatestAiMessage(messageId: String, allMessages: List<ChatMessageDTO>): Boolean = allMessages.lastOrNull { !it.isUser }?.id == messageId

/**
 * What the "Try again" button does: regenerate the latest AI message directly, or ask first for an
 * older one (which drops the messages after it). Null when retrying isn't offered.
 */
internal fun retryAction(
    message: ChatMessageDTO,
    allMessages: List<ChatMessageDTO>,
    onRetryMessage: ((String) -> Unit)?,
    onShowRetryConfirmDialog: ((String) -> Unit)?,
): (() -> Unit)? {
    if (onRetryMessage == null) return null
    return {
        message.id?.let { messageId ->
            if (isLatestAiMessage(messageId, allMessages)) onRetryMessage(messageId) else onShowRetryConfirmDialog?.invoke(messageId)
        }
    }
}

/** Binds [callback] to the message id, or null when either is missing. */
internal fun <T> bindToMessage(messageId: T?, callback: ((T) -> Unit)?): (() -> Unit)? {
    if (messageId == null || callback == null) return null
    return { callback(messageId) }
}

internal fun formatTurnDuration(durationMs: Long, locale: Locale): String = if (durationMs < 1000L) {
    "${durationMs}ms"
} else {
    "${"%.1f".format(locale, durationMs / 1000.0)}s"
}

/**
 * Token usage after an AI message, e.g. "1,234 tokens (1,000 in / 234 out) · 1.5s". [detailedUsage] formats
 * total, input and output when both are known; otherwise only the total is shown.
 */
internal fun tokenUsageText(
    total: Int,
    input: Int?,
    output: Int?,
    durationMs: Long?,
    locale: Locale,
    formatNumber: (Int) -> String,
    detailedUsage: (total: String, input: String, output: String) -> String,
): String = buildString {
    if (input != null && output != null) {
        append(detailedUsage(formatNumber(total), formatNumber(input), formatNumber(output)))
    } else {
        append("${formatNumber(total)} tokens")
    }
    if (durationMs != null && durationMs >= 0) {
        append(" · ")
        append(formatTurnDuration(durationMs, locale))
    }
}

// ── Turn timeline ────────────────────────────────────────────────────────────

/** A timeline group with what rendering it needs: its composition key, content key and whether it's still streaming. */
internal data class TimelineItem(
    val group: TurnTimelineGroup,
    val renderKey: String,
    val stableKey: String,
    val isStreamingTail: Boolean,
)

/**
 * Keys each group by its content rather than its position, since groups can shift as entries stream in.
 * Repeated identical content gets a distinct occurrence number. Only the last group can still be receiving
 * deltas, so only it is the streaming tail.
 */
internal fun timelineItems(groups: List<TurnTimelineGroup>, isStreaming: Boolean): List<TimelineItem> {
    val occurrenceByStableKey = mutableMapOf<String, Int>()
    return groups.mapIndexed { index, group ->
        val isStreamingTail = isStreaming && index == groups.lastIndex
        val stableKey = group.stableKey()
        val occurrence = occurrenceByStableKey.getOrDefault(stableKey, 0)
        occurrenceByStableKey[stableKey] = occurrence + 1
        TimelineItem(group, group.renderKey(isStreamingTail, occurrence), stableKey, isStreamingTail)
    }
}

/**
 * True while the model works on finished tool results before its next chunk: still streaming, and the
 * last group is tool calls that are all done.
 */
internal fun showsProcessingIndicator(groups: List<TurnTimelineGroup>, isStreaming: Boolean): Boolean {
    val lastGroup = groups.lastOrNull()
    return isStreaming && lastGroup is TurnTimelineGroup.ToolGroup && lastGroup.entries.all { it.toolCall.status == ToolCallStatus.DONE }
}

// ── Tool call rows ───────────────────────────────────────────────────────────

/**
 * Heuristic for detecting a Claude Code native Skill invocation. Claude registers a distinct
 * tool per discovered skill, named after its materialized folder, namespaced with a
 * `skill(s)-` prefix — e.g. `skills-skills-pptx`. The tool name itself is the skill identifier.
 */
internal fun String.isSkillToolCall(): Boolean = startsWith("skill", ignoreCase = true)

/** How a tool-call row presents [ToolCallInfo]: its label source, status and expandable details. */
internal data class ToolCallRowState(
    val isDone: Boolean,
    val hasFailed: Boolean,
    val display: ToolCallDisplay?,
    val isSkillCall: Boolean,
    /** Arguments to show in the details; a Skill call's id already shows in the header. */
    val shownArguments: String?,
    val hasPathList: Boolean,
    val hasDetails: Boolean,
) {
    /** Details can be opened once the call is done. */
    val isExpandable: Boolean get() = hasDetails && isDone

    val tone: AppColors.StatusTone
        get() = when {
            hasFailed -> AppColors.StatusTone.FAILURE
            isDone -> AppColors.StatusTone.SUCCESS
            else -> AppColors.StatusTone.NEUTRAL
        }

    /** The display whose paths are listed in the details, when it has more than one. */
    val pathListDisplay: ToolCallDisplay? get() = display?.takeIf { hasPathList }

    companion object {
        fun of(toolCall: ToolCallInfo): ToolCallRowState {
            val display = toolCall.display?.takeIf { it.isRenderable() }
            val isSkillCall = toolCall.toolName.isSkillToolCall()
            val shownArguments = toolCall.arguments?.takeIf { it.isNotBlank() && !isSkillCall }
            val hasPathList = display != null && display.paths.size > 1
            return ToolCallRowState(
                isDone = toolCall.status == ToolCallStatus.DONE,
                hasFailed = toolCall.hasFailed,
                display = display,
                isSkillCall = isSkillCall,
                shownArguments = shownArguments,
                hasPathList = hasPathList,
                hasDetails = shownArguments != null || !toolCall.result.isNullOrBlank() || hasPathList,
            )
        }
    }
}
