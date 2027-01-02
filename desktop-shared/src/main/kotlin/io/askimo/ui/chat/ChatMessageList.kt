/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.config.AppConfig
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.voice.VoicePlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@Composable
fun chatMessageList(
    messages: List<ChatMessageDTO>,
    isThinking: Boolean = false,
    thinkingElapsedSeconds: Int = 0,
    spinnerFrame: String = "",
    isLoadingPrevious: Boolean = false,
    searchQuery: String = "",
    currentSearchResultIndex: Int = 0,
    onMessageClick: ((String, Instant) -> Unit)? = null,
    onEditMessage: ((ChatMessageDTO) -> Unit)? = null,
    onDownloadAttachment: ((FileAttachmentDTO) -> Unit)? = null,
    userAvatarPainter: BitmapPainter? = null,
    aiAvatarPainter: BitmapPainter? = null,
    onRetryMessage: ((String) -> Unit)? = null,
    viewportTopY: Float? = null,
    projectId: String? = null,
    // The last AI turn's live timeline remains available until the next message.
    activeTimeline: List<TurnTimelineEntry> = emptyList(),
    // Completed timelines may come from the current session or persisted content blocks.
    completedGroupsByMessageId: Map<String, List<TurnTimelineGroup>> = emptyMap(),
    bookmarkedMessageIds: Set<String> = emptySet(),
    onToggleBookmark: ((String) -> Unit)? = null,
    onForkFromMessage: ((String) -> Unit)? = null,
    onDeleteMessage: ((String) -> Unit)? = null,
) {
    var isRetryConfirmDialogVisible by remember { mutableStateOf(false) }
    var retryMessageId by remember { mutableStateOf<String?>(null) }
    var deleteMessageId by remember { mutableStateOf<String?>(null) }
    val isVoiceOutputEnabled = chatVoicePlayback(messages)
    val currentDate = currentChatDate()

    val context = ChatTranscriptContext(
        messages = messages,
        searchQuery = searchQuery,
        currentSearchResultIndex = currentSearchResultIndex,
        onMessageClick = onMessageClick,
        onEditMessage = onEditMessage,
        onDownloadAttachment = onDownloadAttachment,
        userAvatarPainter = userAvatarPainter,
        aiAvatarPainter = aiAvatarPainter,
        onRetryMessage = onRetryMessage,
        viewportTopY = viewportTopY,
        projectId = projectId,
        activeTimeline = activeTimeline,
        completedGroupsByMessageId = completedGroupsByMessageId,
        bookmarkedMessageIds = bookmarkedMessageIds,
        onToggleBookmark = onToggleBookmark,
        onForkFromMessage = onForkFromMessage,
        isVoiceOutputEnabled = isVoiceOutputEnabled,
        onShowRetryConfirmDialog = { messageId ->
            retryMessageId = messageId
            isRetryConfirmDialogVisible = true
        },
        onDeleteMessage = if (onDeleteMessage != null) {
            { messageId -> deleteMessageId = messageId }
        } else {
            null
        },
    )
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        if (isLoadingPrevious) loadingPreviousMessages()
        chatTranscriptMessages(context, currentDate)
        if (isThinking) chatThinkingIndicator(aiAvatarPainter, spinnerFrame, thinkingElapsedSeconds)
    }

    if (isRetryConfirmDialogVisible) {
        retryMessageDialog(
            onDismiss = {
                isRetryConfirmDialogVisible = false
                retryMessageId = null
            },
            onConfirm = {
                retryMessageId?.let { onRetryMessage?.invoke(it) }
                isRetryConfirmDialogVisible = false
                retryMessageId = null
            },
        )
    }
    deleteMessageId?.let { messageId ->
        deleteMessageDialog(
            onDismiss = { deleteMessageId = null },
            onConfirm = {
                onDeleteMessage?.invoke(messageId)
                deleteMessageId = null
            },
        )
    }
}

@Composable
private fun chatVoicePlayback(messages: List<ChatMessageDTO>): Boolean {
    // Voice configuration can resolve a key from the OS keychain, so read it off the UI thread.
    var isVoiceOutputEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val voice = withContext(Dispatchers.IO) { AppConfig.voice }
        isVoiceOutputEnabled = voice.isEnabled
    }
    var shouldAutoPlayResponses by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        shouldAutoPlayResponses = withContext(Dispatchers.IO) { AppConfig.voice.shouldAutoPlayResponses }
    }
    val voiceErrorTitle = stringResource("chat.voice.error.title")
    val autoPlayScope = rememberCoroutineScope()
    autoPlayCompletedResponse(messages, { isVoiceOutputEnabled }, { shouldAutoPlayResponses }) { id, content ->
        VoicePlaybackController.toggle(id, content, autoPlayScope) { errorMessage ->
            EventBus.post(AppErrorEvent(title = voiceErrorTitle, message = errorMessage))
        }
    }
    return isVoiceOutputEnabled
}

@Composable
internal fun autoPlayCompletedResponse(
    messages: List<ChatMessageDTO>,
    isVoiceOutputEnabled: () -> Boolean,
    shouldAutoPlayResponses: () -> Boolean,
    onPlay: (String, String) -> Unit,
) {
    val lastAiMessage = messages.lastOrNull { !it.isUser }
    val lastAiMessageId = lastAiMessage?.id
    // Token updates retain the same key; only a streaming-to-persisted transition completes a turn.
    val lastAiMessageKey = when {
        lastAiMessage == null -> "none"
        lastAiMessageId != null -> "id:$lastAiMessageId"
        else -> "streaming:${messages.size}"
    }
    var hasSeenStreamingForCurrentTurn by remember { mutableStateOf(false) }
    var lastAutoPlayedMessageId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(lastAiMessageKey) {
        val message = lastAiMessage
        val id = message?.id
        when {
            message == null -> Unit

            id == null -> hasSeenStreamingForCurrentTurn = true

            hasSeenStreamingForCurrentTurn && lastAutoPlayedMessageId == id -> hasSeenStreamingForCurrentTurn = false

            hasSeenStreamingForCurrentTurn -> {
                hasSeenStreamingForCurrentTurn = false
                lastAutoPlayedMessageId = id
                if (isVoiceOutputEnabled() && shouldAutoPlayResponses() && message.content.isNotBlank()) {
                    onPlay(id, message.content)
                }
            }
        }
    }
}

@Composable
private fun currentChatDate(): LocalDate {
    val zone = ZoneId.systemDefault()
    var currentDate by remember { mutableStateOf(LocalDate.now(zone)) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = ZonedDateTime.now(zone)
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(zone)
            val millisUntilMidnight = Duration.between(now, nextMidnight).toMillis()
            delay(millisUntilMidnight.milliseconds)
            currentDate = LocalDate.now(zone)
        }
    }
    return currentDate
}

@Composable
private fun retryMessageDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("message.ai.try.again.confirm.title")) },
        text = { Text(stringResource("message.ai.try.again.confirm.message")) },
        confirmButton = {
            primaryButton(onClick = onConfirm) {
                Text(stringResource("message.ai.try.again.confirm.confirm"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("message.ai.try.again.confirm.cancel"))
            }
        },
    )
}

@Composable
private fun deleteMessageDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("message.delete.confirm.title")) },
        text = { Text(stringResource("message.delete.confirm.message")) },
        confirmButton = {
            dangerButton(onClick = onConfirm) {
                Text(stringResource("message.delete.confirm.confirm"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("message.delete.confirm.cancel"))
            }
        },
    )
}
