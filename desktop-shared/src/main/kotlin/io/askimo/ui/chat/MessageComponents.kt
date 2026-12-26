/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.internal.parseFilePreviewRequestEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.util.TimeUtil
import io.askimo.core.util.formatFileSize
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.accessibleFocusable
import io.askimo.ui.common.ui.inlineMarkdownText
import io.askimo.ui.common.ui.markdownText
import io.askimo.ui.common.ui.revealingMarkdownText
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.common.ui.util.highlightSearchText
import io.askimo.ui.common.ui.util.markdownToPlainText
import io.askimo.ui.service.MarkdownExportService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Builds a click handler for `file://` links rendered inside markdown messages.
 *
 * When [projectId] is non-null (project chat), the click is delegated to the in-app file
 * viewer via [EventBus]. Otherwise it falls back to opening the file with the OS default app.
 *
 * Shared by every markdown render site that needs `file://` link interception — the default
 * message body ([aiMessageBubble]) and [turnTimelineView]'s `customBody` callers.
 */
fun fileLinkClickHandler(projectId: String? = null): (url: String) -> Unit = { url ->
    if (url.startsWith("file://")) {
        try {
            if (projectId != null) {
                // Project chat — let the side panel handle it in the file viewer
                EventBus.post(parseFilePreviewRequestEvent(url))
            } else {
                // Non-project chat — fall back to OS file browser
                val filePath = parseFilePreviewRequestEvent(url).filePath
                val file = File(filePath)
                if (file.exists() && Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(file)
                }
            }
        } catch (_: Exception) {
        }
    }
}

@Composable
fun messageBubble(
    message: ChatMessageDTO,
    searchQuery: String = "",
    isActiveSearchResult: Boolean = false,
    onMessageClick: ((String, Instant) -> Unit)? = null,
    onEditMessage: ((ChatMessageDTO) -> Unit)? = null,
    onDownloadAttachment: ((FileAttachmentDTO) -> Unit)? = null,
    userAvatarPainter: BitmapPainter? = null,
    aiAvatarPainter: BitmapPainter? = null,
    onRetryMessage: ((String) -> Unit)? = null,
    addTopPadding: Boolean = false,
    viewportTopY: Float? = null,
    allMessages: List<ChatMessageDTO> = emptyList(),
    onShowRetryConfirmDialog: ((String) -> Unit)? = null,
    isOutdatedMessage: Boolean = false,
    isStreaming: Boolean = false,
    projectId: String? = null,
    onLinkClick: ((url: String) -> Unit)? = null,
    toolCalls: List<ToolCallInfo> = emptyList(),
    thinkingContent: String = "",
    // When non-null, rendered instead of the built-in thinking/toolCalls/text sections — used
    // for an ordered (chronological) tool/thinking/text timeline. See `turnTimelineView`.
    customBody: (@Composable () -> Unit)? = null,
    bookmarkedMessageIds: Set<String> = emptySet(),
    onToggleBookmark: ((String) -> Unit)? = null,
    onForkFromMessage: ((String) -> Unit)? = null,
    voiceOutputEnabled: Boolean = false,
    onDeleteMessage: ((String) -> Unit)? = null,
    showAttachmentSize: Boolean = true,
    showAvatars: Boolean = true,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (addTopPadding) Modifier.padding(top = Spacing.large) else Modifier),
    ) {
        if (message.isUser) {
            userMessageBubble(
                message = message,
                searchQuery = searchQuery,
                isActiveSearchResult = isActiveSearchResult,
                onMessageClick = onMessageClick,
                onEditMessage = onEditMessage,
                onDownloadAttachment = onDownloadAttachment,
                showAttachmentSize = showAttachmentSize,
                userAvatarPainter = userAvatarPainter,
                isOutdatedMessage = isOutdatedMessage,
                isBookmarked = message.id != null && message.id in bookmarkedMessageIds,
                onToggleBookmark = if (message.id != null) onToggleBookmark else null,
                onDeleteMessage = if (message.id != null) onDeleteMessage else null,
                showAvatar = showAvatars,
            )
        } else {
            aiMessageBubble(
                message = message,
                searchQuery = searchQuery,
                isActiveSearchResult = isActiveSearchResult,
                onMessageClick = onMessageClick,
                onEditMessage = onEditMessage,
                onDownloadAttachment = onDownloadAttachment,
                showAttachmentSize = showAttachmentSize,
                aiAvatarPainter = aiAvatarPainter,
                onRetryMessage = onRetryMessage,
                viewportTopY = viewportTopY,
                allMessages = allMessages,
                onShowRetryConfirmDialog = onShowRetryConfirmDialog,
                isOutdatedMessage = isOutdatedMessage,
                isStreaming = isStreaming,
                projectId = projectId,
                onLinkClick = onLinkClick,
                toolCalls = toolCalls,
                thinkingContent = thinkingContent,
                customBody = customBody,
                isBookmarked = message.id != null && message.id in bookmarkedMessageIds,
                onToggleBookmark = if (message.id != null) onToggleBookmark else null,
                onForkFromMessage = if (message.id != null) onForkFromMessage else null,
                voiceOutputEnabled = voiceOutputEnabled,
                showAvatar = showAvatars,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun userMessageBubble(
    message: ChatMessageDTO,
    searchQuery: String = "",
    isActiveSearchResult: Boolean = false,
    onMessageClick: ((String, Instant) -> Unit)? = null,
    onEditMessage: ((ChatMessageDTO) -> Unit)? = null,
    onDownloadAttachment: ((FileAttachmentDTO) -> Unit)? = null,
    userAvatarPainter: BitmapPainter? = null,
    isOutdatedMessage: Boolean = false,
    isBookmarked: Boolean = false,
    onToggleBookmark: ((String) -> Unit)? = null,
    onDeleteMessage: ((String) -> Unit)? = null,
    showAttachmentSize: Boolean = true,
    showAvatar: Boolean = true,
) {
    val clipboardManager = LocalClipboardManager.current
    var isHovered by remember { mutableStateOf(false) }
    var isCopyFeedbackVisible by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val currentMessageId = message.id
    val currentMessageTimestamp = message.timestamp
    val isClickable = onMessageClick != null && currentMessageId != null && currentMessageTimestamp != null

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false },
    ) {
        val maxUserBubbleWidth = when {
            maxWidth < 600.dp -> (maxWidth * 0.9f).coerceAtLeast(200.dp)
            maxWidth < 1200.dp -> (maxWidth * 0.70f).coerceAtMost(700.dp)
            else -> (maxWidth * 0.55f).coerceAtMost(850.dp)
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.Top,
            ) {
                Card(
                    modifier = Modifier
                        .widthIn(max = maxUserBubbleWidth)
                        .then(
                            if (isClickable) {
                                Modifier
                                    .clickable { onMessageClick.invoke(currentMessageId, currentMessageTimestamp) }
                                    .pointerHoverIcon(PointerIcon.Hand)
                            } else {
                                Modifier
                            },
                        ),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isOutdatedMessage) {
                            AppColors.outdatedUserMessageBackground()
                        } else {
                            AppColors.userMessageBackground()
                        },
                        contentColor = if (isOutdatedMessage) {
                            AppColors.secondaryIconColor()
                        } else {
                            AppColors.userMessageContentColor()
                        },
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                ) {
                    Column {
                        if (message.attachments.isNotEmpty()) {
                            Column(
                                modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.medium),
                                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                            ) {
                                message.attachments.forEach { attachment ->
                                    fileAttachmentChip(attachment = attachment, onDownload = onDownloadAttachment, showSize = showAttachmentSize)
                                }
                            }
                        }

                        SelectionContainer {
                            if (searchQuery.isNotBlank()) {
                                Text(
                                    text = highlightSearchText(
                                        text = message.content,
                                        query = searchQuery,
                                        highlightColor = AppColors.searchMatchHighlightColor(),
                                        isActiveResult = isActiveSearchResult,
                                        activeHighlightColor = AppColors.searchActiveMatchHighlightColor(),
                                    ),
                                    modifier = Modifier.padding(Spacing.medium),
                                    style = AppTextStyles.body,
                                )
                            } else {
                                Text(
                                    text = message.content,
                                    modifier = Modifier.padding(Spacing.medium),
                                    style = AppTextStyles.body,
                                )
                            }
                        }

                        if (isOutdatedMessage) {
                            Text(
                                text = stringResource("outdated.label"),
                                style = AppTextStyles.hint,
                                color = AppColors.tertiaryIconColor(),
                                fontStyle = FontStyle.Italic,
                                modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, bottom = Spacing.small, top = Spacing.extraSmall),
                            )
                        }
                    }
                }

                if (showAvatar) {
                    Spacer(modifier = Modifier.width(Spacing.small))

                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .background(color = MaterialTheme.colorScheme.primary, shape = CircleShape)
                            .border(width = 2.dp, color = AppColors.codeBlockBorderColor(), shape = CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (userAvatarPainter != null) {
                            Image(
                                painter = userAvatarPainter,
                                contentDescription = "User",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(32.dp).clip(CircleShape),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = "User",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            // Action controls — reserve space, show on hover
            Spacer(modifier = Modifier.height(Spacing.small))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isCopyFeedbackVisible) {
                    Text(
                        text = stringResource("mermaid.feedback.copied"),
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small)
                            .padding(horizontal = Spacing.large, vertical = Spacing.small),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = AppTextStyles.groupTitle,
                    )
                    Spacer(modifier = Modifier.width(Spacing.small))
                }

                Box(
                    modifier = Modifier.height(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isHovered) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = Color.Transparent,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                themedTooltip(text = stringResource("message.copy")) {
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(AnnotatedString(message.content))
                                            isCopyFeedbackVisible = true
                                            coroutineScope.launch {
                                                delay(2000.milliseconds)
                                                isCopyFeedbackVisible = false
                                            }
                                        },
                                        modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = stringResource("message.copy.description"),
                                            modifier = Modifier.size(16.dp),
                                            tint = AppTextStyles.secondaryContent,
                                        )
                                    }
                                }

                                if (onEditMessage != null) {
                                    themedTooltip(text = stringResource("message.edit")) {
                                        IconButton(
                                            onClick = { onEditMessage.invoke(message) },
                                            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = stringResource("message.edit.description"),
                                                modifier = Modifier.size(16.dp),
                                                tint = AppTextStyles.secondaryContent,
                                            )
                                        }
                                    }
                                }

                                if (onToggleBookmark != null && currentMessageId != null) {
                                    bookmarkToggleButton(
                                        msgId = currentMessageId,
                                        isBookmarked = isBookmarked,
                                        onToggleBookmark = onToggleBookmark,
                                    )
                                }

                                if (onDeleteMessage != null && currentMessageId != null) {
                                    themedTooltip(text = stringResource("message.delete")) {
                                        IconButton(
                                            onClick = { onDeleteMessage.invoke(currentMessageId) },
                                            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = stringResource("message.delete.description"),
                                                modifier = Modifier.size(16.dp),
                                                tint = AppTextStyles.secondaryContent,
                                            )
                                        }
                                    }
                                }

                                // Timestamp — visible on hover, right side of action bar
                                message.timestamp?.let { ts ->
                                    Spacer(modifier = Modifier.width(Spacing.small))
                                    themedTooltip(text = TimeUtil.formatFullDateTime(ts, LocalizationManager.getCurrentLocale())) {
                                        Text(
                                            text = LocalizationManager.formatMessageTime(ts),
                                            style = AppTextStyles.hint,
                                            color = AppColors.tertiaryIconColor(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (showAvatar) {
                    Spacer(modifier = Modifier.width(40.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun aiMessageBubble(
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
    val clipboardManager = LocalClipboardManager.current
    var isCopyFeedbackVisible by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    var pendingRunRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    val currentMessageId = message.id
    val currentMessageTimestamp = message.timestamp
    val isClickable = onMessageClick != null && currentMessageId != null && currentMessageTimestamp != null
    val voiceErrorTitle = stringResource("chat.voice.error.title")
    val aiContentColor = if (isOutdatedMessage) {
        AppColors.secondaryIconColor()
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    // Tool call collapsible state — auto-expand when any tool starts running,
    // auto-collapse when all tools are done to keep history clean.
    var areToolCallsExpanded by remember { mutableStateOf(false) }
    val hasRunningTool = toolCalls.any { it.status == ToolCallStatus.RUNNING }
    LaunchedEffect(hasRunningTool) {
        areToolCallsExpanded = hasRunningTool
    }

    // Thinking section collapsible state — auto-expand when thinking tokens start arriving,
    // auto-collapse once streaming completes to reduce visual noise in history.
    var isThinkingExpanded by remember { mutableStateOf(false) }
    val hasThinkingContent = thinkingContent.isNotEmpty()
    LaunchedEffect(hasThinkingContent) {
        if (hasThinkingContent) isThinkingExpanded = true
    }
    LaunchedEffect(isStreaming) {
        if (!isStreaming) isThinkingExpanded = false
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false },
        horizontalAlignment = Alignment.Start,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.Top,
        ) {
            if (showAvatar) {
                // AI avatar — top padding aligns the circle with the first text line.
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
                Spacer(modifier = Modifier.width(Spacing.small))
            }

            // AI message content
            Box {
                CompositionLocalProvider(LocalContentColor provides aiContentColor) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isClickable) {
                                    Modifier
                                        .clickable { onMessageClick.invoke(currentMessageId, currentMessageTimestamp) }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        Column {
                            if (customBody != null) {
                                customBody()
                            } else {
                                val defaultLinkClickHandler = remember(projectId) { fileLinkClickHandler(projectId) }
                                val onLinkClickHandler = onLinkClick ?: defaultLinkClickHandler

                                // Thinking/reasoning collapsible section — shown when the model exposes reasoning
                                if (thinkingContent.isNotEmpty()) {
                                    thinkingSection(
                                        thinkingContent = thinkingContent,
                                        isStreaming = isStreaming,
                                        isExpanded = isThinkingExpanded,
                                        onToggle = { isThinkingExpanded = !isThinkingExpanded },
                                        onLinkClick = onLinkClickHandler,
                                    )
                                }

                                // Tool call collapsible section — shown only during streaming
                                if (toolCalls.isNotEmpty()) {
                                    toolCallsSection(
                                        toolCalls = toolCalls,
                                        isExpanded = areToolCallsExpanded,
                                        onToggle = { areToolCallsExpanded = !areToolCallsExpanded },
                                    )
                                }

                                if (message.attachments.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.medium),
                                        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                                    ) {
                                        message.attachments.forEach { attachment ->
                                            fileAttachmentChip(attachment = attachment, onDownload = onDownloadAttachment, showSize = showAttachmentSize)
                                        }
                                    }
                                }

                                if (searchQuery.isNotBlank()) {
                                    SelectionContainer {
                                        Text(
                                            text = highlightSearchText(
                                                text = markdownToPlainText(message.content),
                                                query = searchQuery,
                                                highlightColor = AppColors.searchMatchHighlightColor(),
                                                isActiveResult = isActiveSearchResult,
                                                activeHighlightColor = AppColors.searchActiveMatchHighlightColor(),
                                            ),
                                            modifier = Modifier.padding(start = Spacing.medium, end = 48.dp, top = Spacing.medium, bottom = Spacing.medium),
                                            style = AppTextStyles.body,
                                        )
                                    }
                                } else {
                                    if (isStreaming) {
                                        markdownText(
                                            markdown = message.content,
                                            modifier = Modifier.padding(start = Spacing.medium, end = 48.dp, top = Spacing.medium, bottom = Spacing.medium),
                                            viewportTopY = viewportTopY,
                                            isStreaming = true,
                                            onRunRequest = { cmd, lang -> pendingRunRequest = Pair(cmd, lang) },
                                            messageId = message.id,
                                            onLinkClick = onLinkClickHandler,
                                        )
                                    } else {
                                        revealingMarkdownText(
                                            markdown = message.content,
                                            modifier = Modifier.padding(start = Spacing.medium, end = 48.dp, top = Spacing.medium, bottom = Spacing.medium),
                                            onRunRequest = { cmd, lang -> pendingRunRequest = Pair(cmd, lang) },
                                            messageId = message.id,
                                            onLinkClick = onLinkClickHandler,
                                        )
                                    }
                                }

                                if (isOutdatedMessage) {
                                    Text(
                                        text = stringResource("outdated.label"),
                                        style = AppTextStyles.hint,
                                        color = AppColors.tertiaryIconColor(),
                                        fontStyle = FontStyle.Italic,
                                        modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, bottom = Spacing.small, top = Spacing.extraSmall),
                                    )
                                }

                                // Neutral marker for an agentic turn the user stopped mid-flight
                                // (ExternalAgent.cancel) — deliberately distinct from the failed
                                // retry-icon state below: no retry action, no error color.
                                if (message.isCancelled) {
                                    Text(
                                        text = stringResource("agents.agentic.cancelled"),
                                        style = AppTextStyles.hint,
                                        color = AppColors.secondaryIconColor(),
                                        fontStyle = FontStyle.Italic,
                                        modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, bottom = Spacing.small, top = Spacing.extraSmall),
                                    )
                                }
                            }
                        }
                    }
                }

                // Failed retry icon at bottom-right corner
                if (message.isFailed && currentMessageId != null && onRetryMessage != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = Spacing.extraSmall, end = Spacing.extraSmall),
                    ) {
                        themedTooltip(text = stringResource("action.retry")) {
                            IconButton(
                                onClick = { onRetryMessage(currentMessageId) },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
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

                // Bookmark badge — always visible on pinned messages
                if (isBookmarked) {
                    Icon(
                        imageVector = Icons.Default.Bookmark,
                        contentDescription = stringResource("message.bookmark.description"),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = Spacing.extraSmall, end = Spacing.extraSmall)
                            .size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // Action controls bar
        Spacer(modifier = Modifier.height(Spacing.small))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showAvatar) {
                Spacer(modifier = Modifier.width(40.dp))
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    themedTooltip(text = stringResource("message.copy")) {
                        IconButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(message.content))
                                isCopyFeedbackVisible = true
                                coroutineScope.launch {
                                    delay(2000.milliseconds)
                                    isCopyFeedbackVisible = false
                                }
                            },
                            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource("message.copy.description"),
                                modifier = Modifier.size(16.dp),
                                tint = AppTextStyles.secondaryContent,
                            )
                        }
                    }

                    // ── Voice playback (🔊) — hidden entirely when disabled in Settings > Voice ──
                    if (voiceOutputEnabled && currentMessageId != null && message.content.isNotBlank()) {
                        val msgId = currentMessageId
                        val isThisLoading = VoicePlaybackController.loadingMessageId == msgId
                        val isThisPlaying = VoicePlaybackController.playingMessageId == msgId
                        val playbackInteractionSource = remember { MutableInteractionSource() }
                        themedTooltip(
                            text = if (isThisPlaying) stringResource("message.voice.stop") else stringResource("message.voice.play"),
                        ) {
                            IconButton(
                                onClick = {
                                    VoicePlaybackController.toggle(msgId, message.content, coroutineScope) { errorMessage ->
                                        EventBus.post(AppErrorEvent(title = voiceErrorTitle, message = errorMessage))
                                    }
                                },
                                enabled = !isThisLoading,
                                interactionSource = playbackInteractionSource,
                                modifier = Modifier
                                    .size(32.dp)
                                    .accessibleFocusable(playbackInteractionSource)
                                    .pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                if (isThisLoading) {
                                    AppComponents.loadingSpinner(size = 14.dp)
                                } else {
                                    Icon(
                                        imageVector = if (isThisPlaying) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = if (isThisPlaying) {
                                            stringResource("message.voice.stop")
                                        } else {
                                            stringResource("message.voice.play")
                                        },
                                        modifier = Modifier.size(16.dp),
                                        tint = if (isThisPlaying) MaterialTheme.colorScheme.primary else AppTextStyles.secondaryContent,
                                    )
                                }
                            }
                        }
                    }

                    if (onEditMessage != null) {
                        themedTooltip(text = stringResource("message.ai.edit")) {
                            IconButton(
                                onClick = { onEditMessage.invoke(message) },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = stringResource("message.ai.edit.description"),
                                    modifier = Modifier.size(16.dp),
                                    tint = AppTextStyles.secondaryContent,
                                )
                            }
                        }
                    }

                    if (onRetryMessage != null) {
                        themedTooltip(text = stringResource("message.ai.try.again")) {
                            IconButton(
                                onClick = {
                                    message.id?.let { messageId ->
                                        val isLatestMessage = allMessages.lastOrNull { !it.isUser }?.id == messageId
                                        if (isLatestMessage) {
                                            onRetryMessage.invoke(messageId)
                                        } else {
                                            onShowRetryConfirmDialog?.invoke(messageId)
                                        }
                                    }
                                },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource("message.ai.try.again.description"),
                                    modifier = Modifier.size(16.dp),
                                    tint = AppTextStyles.secondaryContent,
                                )
                            }
                        }
                    }

                    // Export menu (PDF / Word / Markdown)
                    var isExportMenuVisible by remember { mutableStateOf(false) }
                    val exportMenuItems = ExportFormat.documentFormats.map { it to it.getDisplayName() }
                    Box {
                        themedTooltip(text = stringResource("message.ai.export")) {
                            IconButton(
                                onClick = { isExportMenuVisible = true },
                                enabled = !isExporting,
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = stringResource("message.ai.export"),
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isExporting) {
                                        AppColors.tertiaryIconColor()
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                        AppComponents.dropdownMenu(
                            expanded = isExportMenuVisible,
                            onDismissRequest = { isExportMenuVisible = false },
                        ) {
                            exportMenuItems.forEach { (format, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        isExportMenuVisible = false
                                        coroutineScope.launch {
                                            isExporting = true
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    val file = FileDialogUtils.pickSavePath(
                                                        suggestedName = "ai-response",
                                                        extension = format.extension,
                                                        title = LocalizationManager.getString("message.ai.export.dialog.title", label),
                                                    )
                                                    if (file != null) {
                                                        MarkdownExportService.export(message.content, format, file)
                                                    }
                                                }
                                            } finally {
                                                isExporting = false
                                            }
                                        }
                                    },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                )
                            }
                        }
                    }

                    // Bookmark toggle
                    if (onToggleBookmark != null && currentMessageId != null) {
                        val msgId = currentMessageId
                        themedTooltip(
                            text = if (isBookmarked) stringResource("message.bookmark.remove") else stringResource("message.bookmark"),
                        ) {
                            IconButton(
                                onClick = { onToggleBookmark.invoke(msgId) },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                    contentDescription = stringResource("message.bookmark.description"),
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isBookmarked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }

                    // Fork session from here
                    if (onForkFromMessage != null && currentMessageId != null && !isStreaming) {
                        val msgId = currentMessageId
                        themedTooltip(text = stringResource("message.ai.fork")) {
                            IconButton(
                                onClick = { onForkFromMessage.invoke(msgId) },
                                modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.CallSplit,
                                    contentDescription = stringResource("message.ai.fork.description"),
                                    modifier = Modifier.size(16.dp),
                                    tint = AppTextStyles.secondaryContent,
                                )
                            }
                        }
                    }
                }
            }

            if (isCopyFeedbackVisible) {
                Spacer(modifier = Modifier.width(Spacing.small))
                Text(
                    text = stringResource("mermaid.feedback.copied"),
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small)
                        .padding(horizontal = Spacing.large, vertical = Spacing.small),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = AppTextStyles.groupTitle,
                )
            }

            // Token usage — inline after action icons, visible on hover only
            val total = message.totalTokens
            val input = message.inputTokens
            val output = message.outputTokens
            val durationMs = message.durationMs
            if (total != null && total > 0 && !isStreaming && isHovered) {
                Spacer(modifier = Modifier.width(Spacing.small))
                themedTooltip(text = stringResource("message.token.usage.tooltip")) {
                    Text(
                        text = buildString {
                            if (input != null && output != null) {
                                append(
                                    stringResource(
                                        "message.token.usage",
                                        LocalizationManager.formatNumber(total),
                                        LocalizationManager.formatNumber(input),
                                        LocalizationManager.formatNumber(output),
                                    ),
                                )
                            } else {
                                append("${LocalizationManager.formatNumber(total)} tokens")
                            }
                            if (durationMs != null && durationMs >= 0) {
                                val durationLabel = when {
                                    durationMs < 1000L -> "${durationMs}ms"
                                    else -> "${"%.1f".format(LocalizationManager.getCurrentLocale(), durationMs / 1000.0)}s"
                                }
                                append(" · ")
                                append(durationLabel)
                            }
                        },
                        style = AppTextStyles.hint,
                        color = AppColors.tertiaryIconColor(),
                    )
                }
            }

            if (isHovered && !isStreaming) {
                message.timestamp?.let { ts ->
                    Spacer(modifier = Modifier.width(Spacing.small))
                    val timestampPrefix = if (total != null && total > 0) "· " else ""
                    themedTooltip(text = TimeUtil.formatFullDateTime(ts, LocalizationManager.getCurrentLocale())) {
                        Text(
                            text = "$timestampPrefix${LocalizationManager.formatMessageTime(ts)}",
                            style = AppTextStyles.hint,
                            color = AppColors.tertiaryIconColor(),
                        )
                    }
                }
            }
        }

        // Edited indicator
        if (message.isEdited) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                Text(
                    text = stringResource("message.edited.indicator"),
                    style = AppTextStyles.hint,
                    modifier = Modifier.padding(start = Spacing.medium, top = Spacing.micro),
                )
            }
        }
    }

    // Run code dialog — outside SelectionContainer
    val runRequest = pendingRunRequest
    if (runRequest != null) {
        AppComponents.alertDialog(
            onDismissRequest = { pendingRunRequest = null },
            title = {
                Text(
                    text = stringResource("code.run.dialog.title"),
                )
            },
            text = {
                Text(
                    text = stringResource("code.run.dialog.message"),
                    style = AppTextStyles.bodySecondary,
                )
            },
            dismissButton = {
                secondaryButton(onClick = {
                    pendingRunRequest = null
                    EventBus.post(RunCodeEvent(code = runRequest.first, language = runRequest.second, canExecute = false))
                }) {
                    Text(stringResource("code.run.dialog.paste"))
                }
            },
            confirmButton = {
                primaryButton(onClick = {
                    pendingRunRequest = null
                    EventBus.post(RunCodeEvent(code = runRequest.first, language = runRequest.second, canExecute = true))
                }) {
                    Text(stringResource("code.run.dialog.execute"))
                }
            },
        )
    }
}

/**
 * Collapsible section showing AI thinking/reasoning tokens above the response text.
 *
 * Auto-expands as soon as the first thinking token arrives during streaming; stays expanded
 * afterward so the trace remains reviewable. Can be collapsed manually via the header.
 *
 * Shows "💭 Thinking…" while streaming and "💭 Thought" when complete, in a muted italic style.
 */
@Composable
internal fun thinkingSection(
    thinkingContent: String,
    isStreaming: Boolean,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onLinkClick: ((url: String) -> Unit)? = null,
) {
    val headerColor = AppColors.secondaryIconColor()
    val headerText = if (isStreaming) {
        stringResource("message.thinking.section.streaming")
    } else {
        stringResource("message.thinking.section.done")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.small),
    ) {
        // Header row — clickable to toggle expand/collapse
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
                fontStyle = FontStyle.Italic,
            )
        }

        // Expanded body — blockquote style: left accent bar + scrollable muted text
        if (isExpanded && thinkingContent.isNotEmpty()) {
            val scrollState = rememberScrollState()
            val density = LocalDensity.current
            var viewportHeightPx by remember { mutableStateOf(0) }

            LaunchedEffect(thinkingContent) {
                if (isStreaming) scrollState.animateScrollTo(scrollState.maxValue)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(top = Spacing.extraSmall)
                    .onSizeChanged { viewportHeightPx = it.height },
            ) {
                // Left accent bar — blockquote-style vertical line, stretches to match content height
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(2.dp),
                        ),
                )

                // Scrollable content next to the bar
                Box(modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(scrollState)
                            .padding(start = Spacing.small, end = Spacing.medium, top = Spacing.micro, bottom = Spacing.micro),
                    ) {
                        SelectionContainer {
                            inlineMarkdownText(
                                markdown = thinkingContent,
                                style = AppTextStyles.caption.copy(fontStyle = FontStyle.Italic),
                                color = AppColors.secondaryIconColor(),
                                onLinkClick = onLinkClick,
                            )
                        }
                    }
                    // Only render once we know the viewport height (after the first layout pass).
                    if (viewportHeightPx > 0) {
                        VerticalScrollbar(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .height(with(density) { viewportHeightPx.toDp() }),
                            adapter = rememberScrollbarAdapter(scrollState),
                            style = AppComponents.scrollbarStyle(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Renders timeline groups in chronological order — tool-call and thinking groups reuse this
 * file's collapsible sections ([toolCallsSection]/[thinkingSection]); token groups render as
 * markdown; status groups show as a small muted subtitle. Each group's expand/collapse state
 * is keyed by [stableKey] (content-based, not list position) since `grouped()` can drop earlier
 * groups as new entries stream in, shifting later groups' *indices* even when their *content*
 * is unchanged — an index-based key would misattach state to the wrong group.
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
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        // Tracks occurrences of each stableKey() seen so far, so repeated identical content
        // (e.g. duplicate status text) gets a distinct "#<occurrence>" suffix — see [renderKey].
        val occurrenceByStableKey = mutableMapOf<String, Int>()
        groups.forEachIndexed { index, group ->
            // Only the last group can still be receiving new streamed deltas — see [renderKey].
            val isStreamingTail = isStreaming && index == groups.lastIndex
            val stableKey = group.stableKey()
            val occurrence = occurrenceByStableKey.getOrDefault(stableKey, 0)
            occurrenceByStableKey[stableKey] = occurrence + 1
            key(group.renderKey(isStreamingTail, occurrence)) {
                when (group) {
                    is TurnTimelineGroup.StatusGroup -> {
                        if (isStreamingTail) {
                            // Still live — show a ticking elapsed suffix so identical ambient
                            // updates still read as "in progress" rather than stuck.
                            tickingStatusText(text = group.entries.last().text, tickerKey = stableKey)
                        } else {
                            Text(
                                text = group.entries.last().text,
                                style = AppTextStyles.caption,
                                color = AppColors.secondaryIconColor(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    is TurnTimelineGroup.ToolGroup -> {
                        var isExpanded by remember { mutableStateOf(true) }
                        // Auto-collapse once no longer the actively-streaming step, so a long
                        // agentic run doesn't leave dozens of expanded sections. Still
                        // user-toggleable afterwards.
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

                    is TurnTimelineGroup.ThinkingGroup -> {
                        // A blank thinking group carries nothing worth showing.
                        if (group.text.isNotBlank()) {
                            var isExpanded by remember { mutableStateOf(true) }
                            thinkingSection(
                                thinkingContent = group.text,
                                // "Thinking..." while streaming tail, "Thought" once superseded.
                                isStreaming = isStreamingTail,
                                isExpanded = isExpanded,
                                onToggle = { isExpanded = !isExpanded },
                                onLinkClick = onLinkClick,
                            )
                        }
                    }

                    is TurnTimelineGroup.TokenGroup -> {
                        markdownText(
                            markdown = group.text,
                            modifier = Modifier.fillMaxWidth().padding(start = Spacing.medium, end = 48.dp),
                            messageId = messageId,
                            onLinkClick = onLinkClick,
                        )
                    }
                }
            }
        }

        // After the last tool call finishes, there's a gap while the model processes the
        // result before emitting the next chunk. Show a ticking "Processing..." row for that
        // window; it disappears once a new thinking/token group is appended.
        val lastGroup = groups.lastOrNull()
        if (isStreaming &&
            lastGroup is TurnTimelineGroup.ToolGroup &&
            lastGroup.entries.all { it.toolCall.status == ToolCallStatus.DONE }
        ) {
            key("processing:" + lastGroup.stableKey()) {
                aiProcessingIndicator()
            }
        }
    }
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
 * Heuristic for detecting a Claude Code native Skill invocation. Claude registers a distinct
 * tool per discovered skill, named after its materialized folder, namespaced with a
 * `skill(s)-` prefix — e.g. `skills-skills-pptx`. The tool name itself is the skill identifier.
 */
private fun String.isSkillToolCall(): Boolean = startsWith("skill", ignoreCase = true)

/**
 * Single row showing a tool name, its running/done/failed status icon, and an optional
 * expandable section with the raw arguments and result.
 *
 * Uses a blockquote-style left accent bar coloured by status: running → neutral,
 * done → primary, failed → error.
 */
@Composable
private fun toolCallRow(toolCall: ToolCallInfo, files: ToolCallFiles?) {
    val isDone = toolCall.status == ToolCallStatus.DONE
    val hasFailed = toolCall.hasFailed
    val display = toolCall.display?.takeIf { it.isRenderable() }
    val isSkillCall = toolCall.toolName.isSkillToolCall()
    // For a Skill invocation, the skill id already shows inline in the header below, so it's
    // excluded from `hasDetails` to avoid repeating it in an "Arguments:" section.
    val shouldShowArguments = !toolCall.arguments.isNullOrBlank() && !isSkillCall
    val hasPathList = display != null && display.paths.size > 1
    val hasDetails = shouldShowArguments || !toolCall.result.isNullOrBlank() || hasPathList

    var areDetailsExpanded by remember { mutableStateOf(false) }

    val barColor = AppColors.statusAccentColor(
        when {
            hasFailed -> AppColors.StatusTone.FAILURE
            isDone -> AppColors.StatusTone.SUCCESS
            else -> AppColors.StatusTone.NEUTRAL
        },
    )
    val statusIconColor = AppColors.statusIconColor(
        when {
            hasFailed -> AppColors.StatusTone.FAILURE
            isDone -> AppColors.StatusTone.SUCCESS
            else -> AppColors.StatusTone.NEUTRAL
        },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        // Left accent bar — colour reflects tool status
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(color = barColor, shape = RoundedCornerShape(2.dp)),
        )

        // Content column — header + optional expandable details
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = Spacing.small),
        ) {
            // Header row: icon + name + status indicator (+ expand chevron if details exist)
            Row(
                modifier = if (hasDetails && isDone) {
                    Modifier
                        .fillMaxWidth()
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                            onClick = { areDetailsExpanded = !areDetailsExpanded },
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier.fillMaxWidth()
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                Icon(
                    imageVector = Icons.Default.Build,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = statusIconColor,
                )
                if (display != null) {
                    toolCallDisplayLine(display, isRunning = !isDone, fallbackName = toolCall.toolName, files = files)
                } else {
                    Text(
                        text = if (isSkillCall) {
                            stringResource("tool.call.skill.label", toolCall.arguments ?: toolCall.toolName)
                        } else {
                            toolCall.toolName
                        },
                        style = AppTextStyles.hint,
                        modifier = Modifier.weight(1f),
                    )
                }
                // Status indicator
                when {
                    !isDone -> Text(
                        text = "⏳",
                        style = AppTextStyles.hint,
                        color = statusIconColor,
                    )

                    hasFailed -> Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource("tool.call.status.failed"),
                        modifier = Modifier.size(12.dp),
                        tint = statusIconColor,
                    )

                    else -> Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource("tool.call.status.done"),
                        modifier = Modifier.size(12.dp),
                        tint = statusIconColor,
                    )
                }
                // Expand chevron (only when done and has details)
                if (hasDetails && isDone) {
                    Icon(
                        imageVector = if (areDetailsExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = AppColors.tertiaryIconColor(),
                    )
                }
            }

            // Expandable details: arguments + result
            if (areDetailsExpanded && hasDetails) {
                toolCallDetails(
                    toolCall = toolCall,
                    pathListDisplay = display?.takeIf { hasPathList },
                    arguments = toolCall.arguments?.takeIf { shouldShowArguments },
                    files = files,
                )
            }
        }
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

@Composable
private fun fileAttachmentChip(
    attachment: FileAttachmentDTO,
    onDownload: ((FileAttachmentDTO) -> Unit)? = null,
    showSize: Boolean = true,
) {
    themedTooltip(
        text = if (onDownload != null) stringResource("attachment.download") else "",
    ) {
        AppComponents.clickableCard(
            onClick = onDownload?.let { { it(attachment) } },
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        ) {
            Row(
                modifier = Modifier.padding(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = AppTextStyles.secondaryContent,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = attachment.fileName,
                        style = AppTextStyles.caption,
                    )
                    if (showSize) {
                        Text(
                            text = formatFileSize(attachment.size),
                            style = AppTextStyles.hint,
                        )
                    }
                }
                if (onDownload != null) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = stringResource("attachment.download.description"),
                        modifier = Modifier.size(16.dp),
                        tint = AppTextStyles.secondaryContent,
                    )
                }
            }
        }
    }
}

@Composable
fun aiMessageEditDialog(
    message: ChatMessageDTO,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val textFieldState = rememberTextFieldState(message.content)
    val textScrollState = rememberScrollState()

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        width = 950.dp,
        maxHeightFraction = 0.9f,
        title = {
            Text(
                text = stringResource("message.ai.edit"),
            )
        },
        actions = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.cancel"))
            }
            Spacer(modifier = Modifier.width(Spacing.small))

            primaryButton(
                onClick = {
                    onSave(textFieldState.text.toString())
                    onDismiss()
                },
            ) {
                Text(stringResource("action.save"))
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp),
        ) {
            OutlinedTextField(
                state = textFieldState,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(end = Spacing.medium),
                textStyle = AppTextStyles.body,
                colors = AppColors.outlinedTextFieldColors(),
                label = { Text(stringResource("message.ai.edit.content.label")) },
                scrollState = textScrollState,
            )

            VerticalScrollbar(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight(),
                adapter = rememberScrollbarAdapter(textScrollState),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
internal fun messageDaySeparator(label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.small),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = AppTextStyles.hint,
            color = AppColors.secondaryIconColor(),
        )
    }
}

@Composable
private fun bookmarkToggleButton(
    msgId: String,
    isBookmarked: Boolean,
    onToggleBookmark: (String) -> Unit,
) {
    themedTooltip(
        text = if (isBookmarked) stringResource("message.bookmark.remove") else stringResource("message.bookmark"),
    ) {
        IconButton(
            onClick = { onToggleBookmark(msgId) },
            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                contentDescription = stringResource("message.bookmark.description"),
                modifier = Modifier.size(16.dp),
                tint = if (isBookmarked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
