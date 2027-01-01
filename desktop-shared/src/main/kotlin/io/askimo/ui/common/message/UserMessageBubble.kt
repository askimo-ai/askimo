/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun userMessageBubble(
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
    var isHovered by remember { mutableStateOf(false) }
    val copyFeedback = rememberCopyFeedback()
    val messageId = message.id
    val onClick = messageClickAction(message, onMessageClick)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false },
    ) {
        val maxBubbleWidth = userBubbleMaxWidth(maxWidth)
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Top) {
                userMessageCard(
                    message = message,
                    maxWidth = maxBubbleWidth,
                    searchQuery = searchQuery,
                    isActiveSearchResult = isActiveSearchResult,
                    isOutdatedMessage = isOutdatedMessage,
                    onClick = onClick,
                    onDownloadAttachment = onDownloadAttachment,
                    showAttachmentSize = showAttachmentSize,
                )
                if (showAvatar) userAvatar(userAvatarPainter)
            }

            userActionBar(
                message = message,
                isHovered = isHovered,
                copyFeedback = copyFeedback,
                isBookmarked = isBookmarked,
                onEdit = onEditMessage?.let { { it(message) } },
                onToggleBookmark = bindToMessage(messageId, onToggleBookmark),
                onDelete = bindToMessage(messageId, onDeleteMessage),
                showAvatar = showAvatar,
            )
        }
    }
}

@Composable
private fun userMessageCard(
    message: ChatMessageDTO,
    maxWidth: Dp,
    searchQuery: String,
    isActiveSearchResult: Boolean,
    isOutdatedMessage: Boolean,
    onClick: (() -> Unit)?,
    onDownloadAttachment: ((FileAttachmentDTO) -> Unit)?,
    showAttachmentSize: Boolean,
) {
    Card(
        modifier = Modifier.widthIn(max = maxWidth).messageClick(onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (isOutdatedMessage) AppColors.outdatedUserMessageBackground() else AppColors.userMessageBackground(),
            contentColor = if (isOutdatedMessage) AppColors.secondaryIconColor() else AppColors.userMessageContentColor(),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column {
            messageAttachments(message.attachments, onDownloadAttachment, showAttachmentSize)
            SelectionContainer {
                if (searchQuery.isNotBlank()) {
                    searchHighlightedText(message.content, searchQuery, isActiveSearchResult, Modifier.padding(Spacing.medium))
                } else {
                    Text(text = message.content, modifier = Modifier.padding(Spacing.medium), style = AppTextStyles.body)
                }
            }
            if (isOutdatedMessage) messageNote(stringResource("outdated.label"), AppColors.tertiaryIconColor())
        }
    }
}

@Composable
private fun userAvatar(painter: BitmapPainter?) {
    Spacer(modifier = Modifier.width(Spacing.small))
    Box(
        modifier = Modifier
            .size(32.dp)
            .background(color = MaterialTheme.colorScheme.primary, shape = CircleShape)
            .border(width = 2.dp, color = AppColors.codeBlockBorderColor(), shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (painter != null) {
            Image(painter = painter, contentDescription = "User", contentScale = ContentScale.Crop, modifier = Modifier.size(32.dp).clip(CircleShape))
        } else {
            Icon(imageVector = Icons.Default.Person, contentDescription = "User", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
        }
    }
}
