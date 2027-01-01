/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.util.formatFileSize
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.inlineMarkdownText
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.highlightSearchText
import kotlin.time.Instant

@Composable
internal fun messageBubble(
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
    // Bookmarking, deleting and forking need a saved message.
    val isSaved = message.id != null
    val isBookmarked = message.id in bookmarkedMessageIds
    Box(modifier = Modifier.fillMaxWidth().padding(top = if (addTopPadding) Spacing.large else 0.dp)) {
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
                isBookmarked = isBookmarked,
                onToggleBookmark = onToggleBookmark.takeIf { isSaved },
                onDeleteMessage = onDeleteMessage.takeIf { isSaved },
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
                isBookmarked = isBookmarked,
                onToggleBookmark = onToggleBookmark.takeIf { isSaved },
                onForkFromMessage = onForkFromMessage.takeIf { isSaved },
                voiceOutputEnabled = voiceOutputEnabled,
                showAvatar = showAvatars,
            )
        }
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

/** A message's file attachments, each downloadable when [onDownload] is set. */
@Composable
internal fun messageAttachments(attachments: List<FileAttachmentDTO>, onDownload: ((FileAttachmentDTO) -> Unit)?, showSize: Boolean) {
    if (attachments.isEmpty()) return
    Column(
        modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, top = Spacing.medium),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        attachments.forEach { attachment -> fileAttachmentChip(attachment = attachment, onDownload = onDownload, showSize = showSize) }
    }
}

/** [text] with the matches of [query] highlighted, the active search result more strongly. */
@Composable
internal fun searchHighlightedText(text: String, query: String, isActiveResult: Boolean, modifier: Modifier) {
    Text(
        text = highlightSearchText(
            text = text,
            query = query,
            highlightColor = AppColors.searchMatchHighlightColor(),
            isActiveResult = isActiveResult,
            activeHighlightColor = AppColors.searchActiveMatchHighlightColor(),
        ),
        modifier = modifier,
        style = AppTextStyles.body,
    )
}

/** A small italic note under a message, such as "Outdated". */
@Composable
internal fun messageNote(text: String, color: Color) {
    Text(
        text = text,
        style = AppTextStyles.hint,
        color = color,
        fontStyle = FontStyle.Italic,
        modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, bottom = Spacing.small, top = Spacing.extraSmall),
    )
}

@Composable
internal fun fileAttachmentChip(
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
