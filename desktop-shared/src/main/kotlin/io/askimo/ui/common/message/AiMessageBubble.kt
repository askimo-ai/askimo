/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.markdownText
import io.askimo.ui.common.ui.revealingMarkdownText
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.markdownToPlainText
import io.askimo.ui.common.window.LocalAskimoWindowId
import kotlin.time.Instant

/** A code block's command and language, waiting for the user to run or paste it. */
private typealias RunRequest = Pair<String, String>

/**
 * Whether the thinking and tool-call sections are expanded. Tool calls expand while any tool runs and
 * collapse when all are done; thinking expands when its first token arrives and collapses once streaming
 * ends. Both stay user-toggleable.
 */
internal class AiSectionExpansion {
    var areToolCallsExpanded by mutableStateOf(false)
    var isThinkingExpanded by mutableStateOf(false)
}

@Composable
private fun rememberAiSectionExpansion(toolCalls: List<ToolCallInfo>, thinkingContent: String, isStreaming: Boolean): AiSectionExpansion {
    val expansion = remember { AiSectionExpansion() }
    val hasRunningTool = toolCalls.any { it.status == ToolCallStatus.RUNNING }
    LaunchedEffect(hasRunningTool) {
        expansion.areToolCallsExpanded = hasRunningTool
    }
    val hasThinkingContent = thinkingContent.isNotEmpty()
    LaunchedEffect(hasThinkingContent) {
        if (hasThinkingContent) expansion.isThinkingExpanded = true
    }
    LaunchedEffect(isStreaming) {
        if (!isStreaming) expansion.isThinkingExpanded = false
    }
    return expansion
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun aiMessageBubble(
    message: ChatMessageDTO,
    searchQuery: String = "",
    isActiveSearchResult: Boolean = false,
    onMessageClick: ((String, Instant) -> Unit)? = null,
    onEditMessage: ((ChatMessageDTO) -> Unit)? = null,
    onDownloadAttachment: ((FileAttachmentDTO) -> Unit)? = null,
    aiAvatarPainter: BitmapPainter? = null,
    onRetryMessage: ((String) -> Unit)? = null,
    viewportTopY: Float? = null,
    allMessages: List<ChatMessageDTO> = emptyList(),
    onShowRetryConfirmDialog: ((String) -> Unit)? = null,
    isOutdatedMessage: Boolean = false,
    isStreaming: Boolean = false,
    projectId: String? = null,
    onLinkClick: ((url: String) -> Unit)? = null,
    toolCalls: List<ToolCallInfo> = emptyList(),
    thinkingContent: String = "",
    customBody: (@Composable () -> Unit)? = null,
    isBookmarked: Boolean = false,
    onToggleBookmark: ((String) -> Unit)? = null,
    onForkFromMessage: ((String) -> Unit)? = null,
    voiceOutputEnabled: Boolean = false,
    showAttachmentSize: Boolean = true,
    showAvatar: Boolean = true,
) {
    var isHovered by remember { mutableStateOf(false) }
    val copyFeedback = rememberCopyFeedback()
    var pendingRunRequest by remember { mutableStateOf<RunRequest?>(null) }
    val expansion = rememberAiSectionExpansion(toolCalls, thinkingContent, isStreaming)
    val messageId = message.id
    val contentColor = if (isOutdatedMessage) AppColors.secondaryIconColor() else MaterialTheme.colorScheme.onSurface

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false },
        horizontalAlignment = Alignment.Start,
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.Top) {
            if (showAvatar) aiAvatar(aiAvatarPainter)

            Box {
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    Box(modifier = Modifier.fillMaxWidth().messageClick(messageClickAction(message, onMessageClick))) {
                        Column {
                            aiMessageBody(
                                message = message,
                                customBody = customBody,
                                searchQuery = searchQuery,
                                isActiveSearchResult = isActiveSearchResult,
                                isStreaming = isStreaming,
                                isOutdatedMessage = isOutdatedMessage,
                                projectId = projectId,
                                onLinkClick = onLinkClick,
                                toolCalls = toolCalls,
                                thinkingContent = thinkingContent,
                                expansion = expansion,
                                viewportTopY = viewportTopY,
                                onDownloadAttachment = onDownloadAttachment,
                                showAttachmentSize = showAttachmentSize,
                                onRunRequest = { pendingRunRequest = it },
                            )
                        }
                    }
                }
                bindToMessage(messageId, onRetryMessage)?.takeIf { message.isFailed }?.let { failedRetryButton(onRetry = it) }
                bookmarkBadge(isVisible = isBookmarked)
            }
        }

        aiActionBar(
            message = message,
            isHovered = isHovered,
            isStreaming = isStreaming,
            copyFeedback = copyFeedback,
            voiceMessageId = messageId.takeIf { voiceOutputEnabled && message.content.isNotBlank() },
            isBookmarked = isBookmarked,
            onEdit = onEditMessage?.let { { it(message) } },
            onRetry = retryAction(message, allMessages, onRetryMessage, onShowRetryConfirmDialog),
            onToggleBookmark = bindToMessage(messageId, onToggleBookmark),
            onFork = bindToMessage(messageId, onForkFromMessage).takeIf { !isStreaming },
            showAvatar = showAvatar,
        )

        if (message.isEdited) editedIndicator()
    }

    // Outside SelectionContainer.
    pendingRunRequest?.let { request -> runCodeDialog(request, onDismiss = { pendingRunRequest = null }) }
}

/** Top padding aligns the circle with the first text line. */
@Composable
private fun aiAvatar(painter: BitmapPainter?) {
    Box(
        modifier = Modifier
            .padding(top = Spacing.large)
            .size(32.dp)
            .background(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape)
            .border(width = 2.dp, color = AppColors.codeBlockBorderColor(), shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (painter != null) {
            Icon(painter = painter, contentDescription = "AI", tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
        }
    }
    Spacer(modifier = Modifier.width(Spacing.small))
}

/**
 * [customBody] when set (an ordered tool/thinking/text timeline, see `turnTimelineView`); otherwise thinking,
 * tool calls, attachments and the text, then the outdated and cancelled notes.
 */
@Composable
private fun aiMessageBody(
    message: ChatMessageDTO,
    customBody: (@Composable () -> Unit)?,
    searchQuery: String,
    isActiveSearchResult: Boolean,
    isStreaming: Boolean,
    isOutdatedMessage: Boolean,
    projectId: String?,
    onLinkClick: ((url: String) -> Unit)?,
    toolCalls: List<ToolCallInfo>,
    thinkingContent: String,
    expansion: AiSectionExpansion,
    viewportTopY: Float?,
    onDownloadAttachment: ((FileAttachmentDTO) -> Unit)?,
    showAttachmentSize: Boolean,
    onRunRequest: (RunRequest) -> Unit,
) {
    if (customBody != null) {
        customBody()
        return
    }
    val defaultLinkClickHandler = remember(projectId) { fileLinkClickHandler(projectId) }
    val linkClickHandler = onLinkClick ?: defaultLinkClickHandler

    if (thinkingContent.isNotEmpty()) {
        thinkingSection(
            thinkingContent = thinkingContent,
            isStreaming = isStreaming,
            isExpanded = expansion.isThinkingExpanded,
            onToggle = { expansion.isThinkingExpanded = !expansion.isThinkingExpanded },
            onLinkClick = linkClickHandler,
        )
    }
    if (toolCalls.isNotEmpty()) {
        toolCallsSection(
            toolCalls = toolCalls,
            isExpanded = expansion.areToolCallsExpanded,
            onToggle = { expansion.areToolCallsExpanded = !expansion.areToolCallsExpanded },
        )
    }
    messageAttachments(message.attachments, onDownloadAttachment, showAttachmentSize)
    aiMessageText(message, searchQuery, isActiveSearchResult, isStreaming, viewportTopY, linkClickHandler, onRunRequest)
    if (isOutdatedMessage) messageNote(stringResource("outdated.label"), AppColors.tertiaryIconColor())
    // Neutral marker for an agentic turn the user stopped mid-flight (ExternalAgent.cancel): unlike a
    // failed turn, no retry action and no error color.
    if (message.isCancelled) messageNote(stringResource("agents.agentic.cancelled"), AppColors.secondaryIconColor())
}

/** Search results as highlighted plain text; otherwise markdown, streamed or revealed once complete. */
@Composable
private fun aiMessageText(
    message: ChatMessageDTO,
    searchQuery: String,
    isActiveSearchResult: Boolean,
    isStreaming: Boolean,
    viewportTopY: Float?,
    onLinkClick: (url: String) -> Unit,
    onRunRequest: (RunRequest) -> Unit,
) {
    val modifier = Modifier.padding(start = Spacing.medium, end = 48.dp, top = Spacing.medium, bottom = Spacing.medium)
    val runRequestHandler = { command: String, language: String -> onRunRequest(command to language) }
    when {
        searchQuery.isNotBlank() -> SelectionContainer {
            searchHighlightedText(markdownToPlainText(message.content), searchQuery, isActiveSearchResult, modifier)
        }

        isStreaming -> markdownText(
            markdown = message.content,
            modifier = modifier,
            viewportTopY = viewportTopY,
            isStreaming = true,
            onRunRequest = runRequestHandler,
            messageId = message.id,
            onLinkClick = onLinkClick,
        )

        else -> revealingMarkdownText(
            markdown = message.content,
            modifier = modifier,
            onRunRequest = runRequestHandler,
            messageId = message.id,
            onLinkClick = onLinkClick,
        )
    }
}

/** Retry icon at the bottom-right corner of a failed message. */
@Composable
private fun BoxScope.failedRetryButton(onRetry: () -> Unit) {
    Box(modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = Spacing.extraSmall, end = Spacing.extraSmall)) {
        themedTooltip(text = stringResource("action.retry")) {
            IconButton(onClick = onRetry, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource("action.retry"),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** Always visible on bookmarked messages. */
@Composable
private fun BoxScope.bookmarkBadge(isVisible: Boolean) {
    if (!isVisible) return
    Icon(
        imageVector = Icons.Default.Bookmark,
        contentDescription = stringResource("message.bookmark.description"),
        modifier = Modifier.align(Alignment.TopEnd).padding(top = Spacing.extraSmall, end = Spacing.extraSmall).size(16.dp),
        tint = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun editedIndicator() {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Text(
            text = stringResource("message.edited.indicator"),
            style = AppTextStyles.hint,
            modifier = Modifier.padding(start = Spacing.medium, top = Spacing.micro),
        )
    }
}

/** Asks whether to run a code block's command or paste it into the terminal. */
@Composable
private fun runCodeDialog(request: RunRequest, onDismiss: () -> Unit) {
    val windowId = LocalAskimoWindowId.current.value
    val (code, language) = request
    val runCode = { canExecute: Boolean ->
        onDismiss()
        EventBus.post(RunCodeEvent(code = code, language = language, canExecute = canExecute, windowId = windowId))
    }
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource("code.run.dialog.title")) },
        text = { Text(text = stringResource("code.run.dialog.message"), style = AppTextStyles.bodySecondary) },
        dismissButton = {
            secondaryButton(onClick = { runCode(false) }) { Text(stringResource("code.run.dialog.paste")) }
        },
        confirmButton = {
            primaryButton(onClick = { runCode(true) }) { Text(stringResource("code.run.dialog.execute")) }
        },
    )
}
