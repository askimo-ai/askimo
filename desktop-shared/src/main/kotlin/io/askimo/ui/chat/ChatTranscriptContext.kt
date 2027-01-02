/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.chat.dto.grouped
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.message.fileLinkClickHandler
import io.askimo.ui.common.message.messageBubble
import io.askimo.ui.common.message.turnTimelineView
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import java.time.LocalDate
import kotlin.time.Instant

internal data class ChatTranscriptContext(
    val messages: List<ChatMessageDTO>,
    val searchQuery: String,
    val currentSearchResultIndex: Int,
    val onMessageClick: ((String, Instant) -> Unit)?,
    val onEditMessage: ((ChatMessageDTO) -> Unit)?,
    val onDownloadAttachment: ((FileAttachmentDTO) -> Unit)?,
    val userAvatarPainter: BitmapPainter?,
    val aiAvatarPainter: BitmapPainter?,
    val onRetryMessage: ((String) -> Unit)?,
    val viewportTopY: Float?,
    val projectId: String?,
    val activeTimeline: List<TurnTimelineEntry>,
    val completedGroupsByMessageId: Map<String, List<TurnTimelineGroup>>,
    val bookmarkedMessageIds: Set<String>,
    val onToggleBookmark: ((String) -> Unit)?,
    val onForkFromMessage: ((String) -> Unit)?,
    val isVoiceOutputEnabled: Boolean,
    val onShowRetryConfirmDialog: (String) -> Unit,
    val onDeleteMessage: ((String) -> Unit)?,
)

@Composable
internal fun loadingPreviousMessages() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource("message.loading.previous"),
            style = AppTextStyles.bodySecondary,
            color = AppColors.secondaryIconColor(),
        )
    }
}

@Composable
internal fun chatTranscriptMessages(context: ChatTranscriptContext, currentDate: LocalDate) {
    val messageGroups = groupMessagesWithOutdatedBranches(context.messages)
    var messageIndex = 0
    var isFirstMessage = true
    var lastDayLabel: String? = null
    messageGroups.forEach { group ->
        when (group) {
            is MessageGroup.ActiveMessage -> {
                val ts = group.message.timestamp
                if (ts != null) {
                    val dayLabel = LocalizationManager.formatDayLabel(ts, currentDate)
                    if (dayLabel != lastDayLabel) {
                        val timeLabel = LocalizationManager.formatMessageTime(ts)
                        messageDaySeparator(label = "$dayLabel · $timeLabel")
                        lastDayLabel = dayLabel
                    }
                }
                chatActiveMessage(
                    message = group.message,
                    context = context,
                    isFirstMessage = isFirstMessage,
                    isActiveResult = context.searchQuery.isNotBlank() && messageIndex == context.currentSearchResultIndex,
                )
                isFirstMessage = false
                messageIndex++
            }

            is MessageGroup.OutdatedBranch -> {
                outdatedBranchComponent(
                    messages = group.messages,
                    userAvatarPainter = context.userAvatarPainter,
                    aiAvatarPainter = context.aiAvatarPainter,
                )
                isFirstMessage = false
                messageIndex += group.messages.size
            }
        }
    }
}

@Composable
private fun chatActiveMessage(message: ChatMessageDTO, context: ChatTranscriptContext, isFirstMessage: Boolean, isActiveResult: Boolean) {
    val isStreamingMessage = !message.isUser && message.id == null
    val resolvedGroups = resolveMessageTimeline(message, context.messages, context.activeTimeline, context.completedGroupsByMessageId)
    val hasToolCalls = resolvedGroups.any { it is TurnTimelineGroup.ToolGroup }
    val fallbackThinkingContent = if (!hasToolCalls) {
        resolvedGroups.filterIsInstance<TurnTimelineGroup.ThinkingGroup>().joinToString("") { it.text }
    } else {
        ""
    }
    messageBubble(
        message = message,
        searchQuery = context.searchQuery,
        isActiveSearchResult = isActiveResult,
        onMessageClick = context.onMessageClick,
        onEditMessage = context.onEditMessage,
        onDownloadAttachment = context.onDownloadAttachment,
        userAvatarPainter = context.userAvatarPainter,
        aiAvatarPainter = context.aiAvatarPainter,
        onRetryMessage = context.onRetryMessage,
        addTopPadding = isFirstMessage,
        viewportTopY = context.viewportTopY,
        allMessages = context.messages,
        onShowRetryConfirmDialog = context.onShowRetryConfirmDialog,
        isStreaming = isStreamingMessage,
        projectId = context.projectId,
        toolCalls = emptyList(),
        thinkingContent = fallbackThinkingContent,
        customBody = if (!message.isUser && hasToolCalls) {
            {
                turnTimelineView(
                    resolvedGroups,
                    isStreaming = isStreamingMessage,
                    messageId = message.id,
                    onLinkClick = remember(context.projectId) { fileLinkClickHandler(context.projectId) },
                )
            }
        } else {
            null
        },
        bookmarkedMessageIds = context.bookmarkedMessageIds,
        onToggleBookmark = context.onToggleBookmark,
        onForkFromMessage = context.onForkFromMessage,
        voiceOutputEnabled = context.isVoiceOutputEnabled,
        onDeleteMessage = context.onDeleteMessage,
    )
}

private fun resolveMessageTimeline(
    message: ChatMessageDTO,
    messages: List<ChatMessageDTO>,
    activeTimeline: List<TurnTimelineEntry>,
    completedGroupsByMessageId: Map<String, List<TurnTimelineGroup>>,
): List<TurnTimelineGroup> {
    val lastAiMessageId = messages.lastOrNull { !it.isUser }?.id
    val isLastAiMsg = !message.isUser && (
        (message.id != null && message.id == lastAiMessageId) ||
            (message.id == null && lastAiMessageId == null)
        )
    return when {
        message.isUser -> emptyList()
        isLastAiMsg && activeTimeline.isNotEmpty() -> activeTimeline.grouped()
        else -> message.id?.let { completedGroupsByMessageId[it] } ?: message.contentBlocks.grouped()
    }
}

@Composable
internal fun chatThinkingIndicator(aiAvatarPainter: BitmapPainter?, spinnerFrame: String, thinkingElapsedSeconds: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.small),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .padding(top = Spacing.large)
                .size(32.dp)
                .background(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape)
                .border(width = 2.dp, color = AppColors.codeBlockBorderColor(), shape = CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (aiAvatarPainter != null) {
                Icon(
                    painter = aiAvatarPainter,
                    contentDescription = "AI",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "$spinnerFrame ${stringResource("message.thinking", thinkingElapsedSeconds)}",
            style = AppTextStyles.bodySecondary,
            color = AppColors.secondaryIconColor(),
            modifier = Modifier.padding(top = Spacing.medium),
        )
    }
}
