/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.dto.AgentTurnMessageDTO
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.vcs.WorkspaceVcsStatus
import io.askimo.ui.agent.run.model.resolveAgentLinkFile
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.message.ToolCallFiles
import io.askimo.ui.common.message.messageBubble
import io.askimo.ui.common.message.turnTimelineView
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.LocalFileLinkClickHandler
import io.askimo.ui.common.window.LocalAskimoWindowId
import java.io.File
import kotlin.time.Clock

/**
 * Slim transcript renderer for agentic runs, built on the same shared [messageBubble]/
 * [turnTimelineView] blocks as `ui.chat`'s `chatMessageList` but without any of the chat-only
 * features (search/edit/retry/bookmark/fork/attachments/day-separators/voice-autoplay) agent
 * conversations don't support.
 *
 * Takes [AgentTurnMessageDTO] and adapts each one to a `ChatMessageDTO` via [toRenderableMessage]
 * so it can reuse the shared bubble/timeline composables. [setupAgent], when set, gets a
 * "Set up" button below the last reply.
 */
@Composable
internal fun agentMessageList(
    messages: List<AgentTurnMessageDTO>,
    workspaceRoot: File,
    isRunning: Boolean = false,
    isWaitingForFirstEvent: Boolean = false,
    thinkingElapsedSeconds: Int = 0,
    liveTimelineGroups: List<TurnTimelineGroup> = emptyList(),
    completedGroupsByMessageId: Map<String, List<TurnTimelineGroup>> = emptyMap(),
    setupAgent: ExternalAgent? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraLarge),
    ) {
        val windowId = LocalAskimoWindowId.current.value
        val onLinkClick = remember(workspaceRoot, windowId) { agentLinkClickHandler(workspaceRoot, windowId) }
        val isGitStatusEnabled by WorkspaceVcsStatus.enabled.collectAsState()
        val toolCallFiles = remember(workspaceRoot, isGitStatusEnabled, windowId) { agentToolCallFiles(workspaceRoot, isGitStatusEnabled, windowId) }
        messages.forEachIndexed { index, turn ->
            agentTranscriptMessage(turn, index == 0, completedGroupsByMessageId, onLinkClick, toolCallFiles)
        }

        setupAgent?.let { agent -> agentSetupButton(agent) }

        if (isRunning) {
            agentLiveTimeline(messages.isEmpty(), isWaitingForFirstEvent, thinkingElapsedSeconds, liveTimelineGroups, onLinkClick, toolCallFiles)
        }
    }
}

@Composable
private fun agentTranscriptMessage(
    turn: AgentTurnMessageDTO,
    isFirst: Boolean,
    completedGroupsByMessageId: Map<String, List<TurnTimelineGroup>>,
    onLinkClick: LocalFileLinkClickHandler,
    toolCallFiles: ToolCallFiles,
) {
    val message = turn.toRenderableMessage()
    val isStreamingMessage = !message.isUser && message.id == null
    val resolvedGroups: List<TurnTimelineGroup> = if (message.isUser) {
        emptyList()
    } else {
        message.id?.let { completedGroupsByMessageId[it] }.orEmpty()
    }
    val hasToolCalls = resolvedGroups.any { it is TurnTimelineGroup.ToolGroup }
    val fallbackThinkingContent = if (!hasToolCalls) {
        resolvedGroups
            .filterIsInstance<TurnTimelineGroup.ThinkingGroup>()
            .joinToString("") { it.text }
    } else {
        ""
    }
    messageBubble(
        message = message,
        showAttachmentSize = false,
        showAvatars = false,
        addTopPadding = isFirst,
        isStreaming = isStreamingMessage,
        thinkingContent = fallbackThinkingContent,
        onLinkClick = onLinkClick,
        customBody = if (!message.isUser && hasToolCalls) {
            {
                turnTimelineView(
                    resolvedGroups,
                    isStreaming = isStreamingMessage,
                    messageId = message.id,
                    onLinkClick = onLinkClick,
                    toolCallFiles = toolCallFiles,
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun agentLiveTimeline(
    noMessages: Boolean,
    isWaitingForFirstEvent: Boolean,
    thinkingElapsedSeconds: Int,
    liveTimelineGroups: List<TurnTimelineGroup>,
    onLinkClick: LocalFileLinkClickHandler,
    toolCallFiles: ToolCallFiles,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (noMessages) Spacing.extraLarge else 0.dp, bottom = Spacing.small),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.Start,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (isWaitingForFirstEvent || liveTimelineGroups.isEmpty()) {
                Text(
                    text = stringResource("message.thinking", thinkingElapsedSeconds),
                    style = AppTextStyles.bodySecondary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                turnTimelineView(
                    liveTimelineGroups,
                    isStreaming = true,
                    onLinkClick = onLinkClick,
                    toolCallFiles = toolCallFiles,
                )
            }
        }
    }
}

internal fun agentLinkClickHandler(workspaceRoot: File, windowId: String): LocalFileLinkClickHandler = LocalFileLinkClickHandler { url ->
    resolveAgentLinkFile(url, workspaceRoot)
        ?.takeIf { it.isFile }
        ?.let { EventBus.post(OpenFileInEditorEvent(it.path, windowId = windowId)) }
}

/**
 * Tool-call file names open the file at the tool's line, and with [canShowDiff] edited files get a
 * "Show diff" link that opens them with their Git changes. Files the agent has since deleted are ignored.
 */
internal fun agentToolCallFiles(workspaceRoot: File, canShowDiff: Boolean, windowId: String): ToolCallFiles = ToolCallFiles(
    workspaceRoot,
    onShowDiff = if (canShowDiff) {
        { file -> if (file.isFile) EventBus.post(OpenFileInEditorEvent(file.path, shouldShowChanges = true, windowId = windowId)) }
    } else {
        null
    },
) { file, startLine, endLine ->
    if (file.isFile) EventBus.post(OpenFileInEditorEvent(file.path, startLine, endLine, windowId = windowId))
}

/**
 * Adapts an [AgentTurnMessageDTO] to a [ChatMessageDTO] purely for reuse of the shared
 * `messageBubble`/`turnTimelineView` rendering — every chat-only field (edit/bookmark/fork/
 * outdated-branch state, persisted content blocks) is left at its default since agent turns never
 * populate them; only the fields both types share are copied across. Agent attachments are shown
 * with the shared attachment chip, so they are mapped to [FileAttachmentDTO].
 */
@Composable
private fun AgentTurnMessageDTO.toRenderableMessage(): ChatMessageDTO = ChatMessageDTO(
    id = id,
    content = content,
    isUser = isUser,
    timestamp = timestamp,
    isFailed = isFailed,
    isCancelled = isCancelled,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    totalTokens = totalTokens,
    durationMs = durationMs,
    attachments = attachments.map { attachment ->
        FileAttachmentDTO(
            id = "${id ?: "pending"}:${attachment.key}",
            fileName = if (attachment.isPatch) {
                stringResource("agents.attach.patch.label", attachment.patchLabel ?: attachment.relativePath)
            } else {
                attachment.displayPath
            },
            mimeType = if (attachment.isPatch) "diff" else attachment.relativePath.substringAfterLast('.', ""),
            size = attachment.sizeBytes,
            createdAt = timestamp ?: Clock.System.now(),
        )
    },
)
