/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.util.FileContentExtractor
import io.askimo.core.util.formatFileSize
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The attachments waiting to be sent, each removable. */
@Composable
internal fun pendingAttachmentsList(attachments: List<FileAttachmentDTO>, onAttachmentsChange: (List<FileAttachmentDTO>) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        attachments.forEach { attachment ->
            fileAttachmentItem(attachment = attachment, onRemove = { onAttachmentsChange(attachments - attachment) })
        }
    }
}

/** One pending attachment: name and size, a remove button and, for text files, an expandable preview. */
@Composable
internal fun fileAttachmentItem(attachment: FileAttachmentDTO, onRemove: () -> Unit) {
    var isExpanded by remember { mutableStateOf(false) }
    var previewContent by remember { mutableStateOf<String?>(null) }
    var isLoadingPreview by remember { mutableStateOf(false) }

    // Preview only text files — delegate detection to FileContentExtractor.
    val isTextFile = FileContentExtractor.isTextFile(attachment.fileName)

    LaunchedEffect(isExpanded) {
        if (isExpanded && isTextFile && previewContent == null && !isLoadingPreview) {
            isLoadingPreview = true
            previewContent = withContext(Dispatchers.IO) { loadAttachmentPreview(attachment.filePath?.let { File(it) }) }
            isLoadingPreview = false
        }
    }

    Card(modifier = Modifier.fillMaxWidth(), colors = AppColors.cardColors(AppColors.Elevation.RAISED)) {
        Column(modifier = Modifier.fillMaxWidth()) {
            attachmentHeader(
                attachment = attachment,
                isExpandable = isTextFile,
                isExpanded = isExpanded,
                onToggleExpanded = { isExpanded = !isExpanded },
                onRemove = onRemove,
            )
            if (isExpanded && isTextFile) {
                HorizontalDivider()
                attachmentPreview(isLoading = isLoadingPreview, content = previewContent)
            }
        }
    }
}

@Composable
private fun attachmentHeader(
    attachment: FileAttachmentDTO,
    isExpandable: Boolean,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRemove: () -> Unit,
) {
    val expandModifier = if (isExpandable) {
        Modifier
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggleExpanded)
            .pointerHoverIcon(PointerIcon.Hand)
    } else {
        Modifier
    }
    Row(
        modifier = Modifier.fillMaxWidth().then(expandModifier).padding(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
            Column {
                Text(text = attachment.fileName, style = AppTextStyles.caption)
                Text(text = formatFileSize(attachment.size), style = AppTextStyles.hint)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
            if (isExpandable) {
                Icon(
                    imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (isExpanded) "Collapse preview" else "Expand preview",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource("chat.attachment.remove"),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun attachmentPreview(isLoading: Boolean, content: String?) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 240.dp)
            .background(AppColors.surfaceColor(AppColors.Elevation.RAISED))
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
    ) {
        when {
            isLoading -> Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                AppComponents.loadingSpinner(size = 14.dp)
                Text(text = stringResource("chat.attachment.preview.loading"), style = AppTextStyles.hint)
            }

            content != null -> Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(text = content, style = AppTextStyles.codeStyle(AppTextStyles.hint))
                }
            }
        }
    }
}
