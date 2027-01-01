/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.message

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.util.TimeUtil
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.accessibleFocusable
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.ui.util.FileDialogUtils
import io.askimo.ui.service.MarkdownExportService
import io.askimo.ui.voice.VoicePlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Instant

@Composable
internal fun copiedBadge() {
    Text(
        text = stringResource("mermaid.feedback.copied"),
        modifier = Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small)
            .padding(horizontal = Spacing.large, vertical = Spacing.small),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        style = AppTextStyles.groupTitle,
    )
}

/** A 32dp icon button with a tooltip, as used in the message action bars. */
@Composable
internal fun messageActionButton(
    icon: ImageVector,
    tooltip: String,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = AppTextStyles.secondaryContent,
    enabled: Boolean = true,
) {
    themedTooltip(text = tooltip) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(imageVector = icon, contentDescription = contentDescription, modifier = Modifier.size(16.dp), tint = tint)
        }
    }
}

@Composable
private fun copyMessageButton(content: String, feedback: CopyFeedbackState) {
    val clipboardManager = LocalClipboardManager.current
    messageActionButton(
        icon = Icons.Default.ContentCopy,
        tooltip = stringResource("message.copy"),
        contentDescription = stringResource("message.copy.description"),
        onClick = {
            clipboardManager.setText(AnnotatedString(content))
            feedback.show()
        },
    )
}

@Composable
internal fun bookmarkToggleButton(isBookmarked: Boolean, onToggleBookmark: () -> Unit) {
    messageActionButton(
        icon = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
        tooltip = stringResource(if (isBookmarked) "message.bookmark.remove" else "message.bookmark"),
        contentDescription = stringResource("message.bookmark.description"),
        onClick = onToggleBookmark,
        tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Message time, with the full date and time in a tooltip. */
@Composable
private fun messageTimestamp(timestamp: Instant, prefix: String = "") {
    themedTooltip(text = TimeUtil.formatFullDateTime(timestamp, LocalizationManager.getCurrentLocale())) {
        Text(
            text = "$prefix${LocalizationManager.formatMessageTime(timestamp)}",
            style = AppTextStyles.hint,
            color = AppColors.tertiaryIconColor(),
        )
    }
}

/** Transparent card holding a row of action buttons. */
@Composable
private fun actionButtonsCard(content: @Composable RowScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

// ── User messages ────────────────────────────────────────────────────────────

/**
 * Actions under a user message: shown on hover in a fixed-height slot, so the layout doesn't jump. Each
 * callback is bound to the message and null when the action isn't offered.
 */
@Composable
internal fun userActionBar(
    message: ChatMessageDTO,
    isHovered: Boolean,
    copyFeedback: CopyFeedbackState,
    isBookmarked: Boolean,
    onEdit: (() -> Unit)?,
    onToggleBookmark: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    showAvatar: Boolean,
) {
    Spacer(modifier = Modifier.height(Spacing.small))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        if (copyFeedback.isVisible) {
            copiedBadge()
            Spacer(modifier = Modifier.width(Spacing.small))
        }
        Box(modifier = Modifier.height(40.dp), contentAlignment = Alignment.Center) {
            if (isHovered) {
                actionButtonsCard {
                    copyMessageButton(message.content, copyFeedback)
                    onEdit?.let {
                        messageActionButton(Icons.Default.Edit, stringResource("message.edit"), stringResource("message.edit.description"), it)
                    }
                    onToggleBookmark?.let { bookmarkToggleButton(isBookmarked, it) }
                    onDelete?.let {
                        messageActionButton(Icons.Default.Delete, stringResource("message.delete"), stringResource("message.delete.description"), it)
                    }
                    message.timestamp?.let { timestamp ->
                        Spacer(modifier = Modifier.width(Spacing.small))
                        messageTimestamp(timestamp)
                    }
                }
            }
        }
        if (showAvatar) Spacer(modifier = Modifier.width(40.dp))
    }
}

// ── AI messages ──────────────────────────────────────────────────────────────

/**
 * Actions under an AI message, always visible; token usage and the time appear on hover once streaming
 * is done. Each callback is bound to the message and null when the action isn't offered.
 */
@Composable
internal fun aiActionBar(
    message: ChatMessageDTO,
    isHovered: Boolean,
    isStreaming: Boolean,
    copyFeedback: CopyFeedbackState,
    voiceMessageId: String?,
    isBookmarked: Boolean,
    onEdit: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    onToggleBookmark: (() -> Unit)?,
    onFork: (() -> Unit)?,
    showAvatar: Boolean,
) {
    Spacer(modifier = Modifier.height(Spacing.small))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
        if (showAvatar) Spacer(modifier = Modifier.width(40.dp))

        actionButtonsCard {
            copyMessageButton(message.content, copyFeedback)
            // Hidden entirely when voice output is disabled in Settings > Voice.
            voiceMessageId?.let { voicePlaybackButton(it, message.content) }
            onEdit?.let {
                messageActionButton(Icons.Default.Edit, stringResource("message.ai.edit"), stringResource("message.ai.edit.description"), it)
            }
            onRetry?.let {
                messageActionButton(Icons.Default.Refresh, stringResource("message.ai.try.again"), stringResource("message.ai.try.again.description"), it)
            }
            exportMenuButton(message.content)
            onToggleBookmark?.let { bookmarkToggleButton(isBookmarked, it) }
            onFork?.let {
                messageActionButton(Icons.AutoMirrored.Filled.CallSplit, stringResource("message.ai.fork"), stringResource("message.ai.fork.description"), it)
            }
        }

        if (copyFeedback.isVisible) {
            Spacer(modifier = Modifier.width(Spacing.small))
            copiedBadge()
        }

        val hasTokenUsage = (message.totalTokens ?: 0) > 0
        if (isHovered && !isStreaming) {
            if (hasTokenUsage) tokenUsageLabel(message)
            message.timestamp?.let { timestamp ->
                Spacer(modifier = Modifier.width(Spacing.small))
                messageTimestamp(timestamp, prefix = if (hasTokenUsage) "· " else "")
            }
        }
    }
}

/** Plays the message aloud, or stops it; a spinner while the audio is prepared. */
@Composable
private fun voicePlaybackButton(messageId: String, content: String) {
    val scope = rememberCoroutineScope()
    val voiceErrorTitle = stringResource("chat.voice.error.title")
    val isLoading = VoicePlaybackController.loadingMessageId == messageId
    val isPlaying = VoicePlaybackController.playingMessageId == messageId
    val label = stringResource(if (isPlaying) "message.voice.stop" else "message.voice.play")
    val interactionSource = remember { MutableInteractionSource() }

    themedTooltip(text = label) {
        IconButton(
            onClick = {
                VoicePlaybackController.toggle(messageId, content, scope) { errorMessage ->
                    EventBus.post(AppErrorEvent(title = voiceErrorTitle, message = errorMessage))
                }
            },
            enabled = !isLoading,
            interactionSource = interactionSource,
            modifier = Modifier.size(32.dp).accessibleFocusable(interactionSource).pointerHoverIcon(PointerIcon.Hand),
        ) {
            if (isLoading) {
                AppComponents.loadingSpinner(size = 14.dp)
            } else {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = label,
                    modifier = Modifier.size(16.dp),
                    tint = if (isPlaying) MaterialTheme.colorScheme.primary else AppTextStyles.secondaryContent,
                )
            }
        }
    }
}

/** Exports the message as PDF, Word or Markdown to a file the user picks; disabled while an export runs. */
@Composable
private fun exportMenuButton(content: String) {
    val scope = rememberCoroutineScope()
    var isMenuVisible by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    val menuItems = ExportFormat.documentFormats.map { it to it.getDisplayName() }

    Box {
        messageActionButton(
            icon = Icons.Default.Download,
            tooltip = stringResource("message.ai.export"),
            contentDescription = stringResource("message.ai.export"),
            onClick = { isMenuVisible = true },
            tint = if (isExporting) AppColors.tertiaryIconColor() else MaterialTheme.colorScheme.onSurfaceVariant,
            enabled = !isExporting,
        )
        AppComponents.dropdownMenu(expanded = isMenuVisible, onDismissRequest = { isMenuVisible = false }) {
            menuItems.forEach { (format, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        isMenuVisible = false
                        scope.launch {
                            isExporting = true
                            try {
                                exportMessage(content, format, label)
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
}

private suspend fun exportMessage(content: String, format: ExportFormat, label: String) = withContext(Dispatchers.IO) {
    val file = FileDialogUtils.pickSavePath(
        suggestedName = "ai-response",
        extension = format.extension,
        title = LocalizationManager.getString("message.ai.export.dialog.title", label),
    )
    if (file != null) MarkdownExportService.export(content, format, file)
}

@Composable
private fun tokenUsageLabel(message: ChatMessageDTO) {
    val total = message.totalTokens ?: return
    Spacer(modifier = Modifier.width(Spacing.small))
    themedTooltip(text = stringResource("message.token.usage.tooltip")) {
        Text(
            text = tokenUsageText(
                total = total,
                input = message.inputTokens,
                output = message.outputTokens,
                durationMs = message.durationMs,
                locale = LocalizationManager.getCurrentLocale(),
                formatNumber = { LocalizationManager.formatNumber(it) },
                detailedUsage = { totalText, inputText, outputText -> LocalizationManager.getString("message.token.usage", totalText, inputText, outputText) },
            ),
            style = AppTextStyles.hint,
            color = AppColors.tertiaryIconColor(),
        )
    }
}
