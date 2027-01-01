/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentUsage
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.dto.AgentTurnMessageDTO
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.collapsedEffectiveTools
import kotlin.time.Clock

/**
 * Ends the streaming AI reply of a turn: gives it [messageId], its final content and its
 * failed, cancelled and usage state. Adds an empty reply first when the turn ended before any
 * event arrived, so every turn has a reply bubble.
 */
internal fun List<AgentTurnMessageDTO>.finishStreamingAiMessage(
    messageId: String,
    finalContent: String,
    isFailed: Boolean,
    isCancelled: Boolean,
    usage: AgentUsage? = null,
): List<AgentTurnMessageDTO> {
    val messages = if (any { !it.isUser && it.id == null }) this else this + AgentTurnMessageDTO(id = null, content = "", isUser = false, timestamp = null)
    val idx = messages.indexOfLast { !it.isUser && it.id == null }
    val updated = messages[idx].copy(
        id = messageId,
        content = finalContent,
        timestamp = Clock.System.now(),
        // A cancelled turn is never also "failed" — it's a deliberate user action, not an
        // error, and should render with a neutral "Cancelled" label instead of the retry icon.
        isFailed = isFailed && !isCancelled,
        isCancelled = isCancelled,
        inputTokens = usage?.inputTokens,
        outputTokens = usage?.outputTokens,
        totalTokens = usage?.totalTokens,
        durationMs = usage?.durationMs,
    )
    return messages.toMutableList().also { it[idx] = updated }
}

/**
 * The history record of one agent turn. Only the turn's tool calls and text are kept; thinking
 * and status entries are shown while the session lasts but never saved.
 */
internal fun agentTurnRecord(
    workspaceId: String,
    conversationId: String,
    title: String,
    userInput: String,
    attachments: List<AgentAttachment>,
    response: String,
    error: String?,
    isCancelled: Boolean,
    agentId: String,
    agentSessionId: String?,
    timeline: List<TurnTimelineEntry>,
    usage: AgentUsage? = null,
): AgentRunRecord {
    val effectiveTimeline = timeline.collapsedEffectiveTools()
    return AgentRunRecord(
        workspaceId = workspaceId,
        conversationId = conversationId,
        title = title,
        userInput = userInput,
        response = response,
        error = error,
        isCancelled = isCancelled,
        agentId = agentId,
        agentSessionId = agentSessionId,
        activityLog = effectiveTimeline.filterIsInstance<TurnTimelineEntry.Tool>().map { it.toolCall.toolName },
        contentBlocks = effectiveTimeline.filter { it is TurnTimelineEntry.Tool || it is TurnTimelineEntry.Token },
        attachments = attachments,
        inputTokens = usage?.inputTokens,
        outputTokens = usage?.outputTokens,
        totalTokens = usage?.totalTokens,
        durationMs = usage?.durationMs,
    )
}
