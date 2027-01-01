/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.ui.agent.run.model.agentActiveChipAlpha
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip

/** Removable chips for the files attached to the message being composed. */
@Composable
internal fun agentAttachmentChips(
    attachments: List<AgentAttachment>,
    activeAttachment: AgentAttachment?,
    isActiveAttachmentPinned: Boolean,
    isActiveAttachmentSelected: Boolean,
    canPinActiveAttachment: Boolean,
    enabled: Boolean,
    onRemove: (AgentAttachment) -> Unit,
    onToggleActiveAttachment: () -> Unit,
    onPinActiveAttachment: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        if (activeAttachment != null) {
            agentActiveAttachmentChip(
                attachment = activeAttachment,
                isPinned = isActiveAttachmentPinned,
                isSelected = isActiveAttachmentSelected,
                canPin = canPinActiveAttachment,
                enabled = enabled,
                onUnpin = { onRemove(activeAttachment) },
                onPin = onPinActiveAttachment,
                onExclude = onToggleActiveAttachment,
            )
        }
        attachments.forEach { attachment ->
            agentAttachmentChip(attachment = attachment, enabled = enabled, onRemove = { onRemove(attachment) })
        }
    }
}

/** The editor's active file: unpinned it can be kept or excluded, pinned it can be unpinned. */
@Composable
private fun agentActiveAttachmentChip(
    attachment: AgentAttachment,
    isPinned: Boolean,
    isSelected: Boolean,
    canPin: Boolean,
    enabled: Boolean,
    onUnpin: () -> Unit,
    onPin: () -> Unit,
    onExclude: () -> Unit,
) {
    attachmentChip(
        tooltip = attachment.displayPath,
        elevation = AppColors.Elevation.RECESSED,
        fileName = attachment.fileName,
        label = attachment.displayName,
        rowModifier = Modifier.alpha(agentActiveChipAlpha(isSelected, isPinned)),
    ) {
        if (isPinned) {
            attachmentChipButton(
                onClick = onUnpin,
                enabled = enabled,
                imageVector = Icons.Default.Close,
                contentDescription = stringResource("agents.attach.unpin.active"),
                iconSize = 14.dp,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        } else {
            val keepLabel = stringResource("agents.attach.keep.active")
            themedTooltip(text = keepLabel) {
                attachmentChipButton(
                    onClick = onPin,
                    enabled = enabled && canPin,
                    imageVector = Icons.Default.Add,
                    contentDescription = keepLabel,
                    iconSize = 16.dp,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            val excludeLabel = stringResource("agents.attach.exclude.active")
            themedTooltip(text = excludeLabel) {
                attachmentChipButton(
                    onClick = onExclude,
                    enabled = enabled,
                    imageVector = Icons.Default.Close,
                    contentDescription = excludeLabel,
                    iconSize = 14.dp,
                    tint = AppColors.secondaryIconColor(),
                )
            }
        }
    }
}

@Composable
private fun agentAttachmentChip(attachment: AgentAttachment, enabled: Boolean, onRemove: () -> Unit) {
    val label = if (attachment.isPatch) {
        stringResource("agents.attach.patch.label", attachment.patchLabel ?: attachment.fileName)
    } else {
        attachment.displayName
    }
    val tooltip = if (attachment.isPatch) {
        stringResource("agents.attach.patch.tooltip", attachment.patchLabel ?: attachment.relativePath)
    } else {
        attachment.displayPath
    }
    attachmentChip(
        tooltip = tooltip,
        elevation = AppColors.Elevation.RAISED,
        fileName = attachment.fileName,
        label = label,
    ) {
        attachmentChipButton(
            onClick = onRemove,
            enabled = enabled,
            imageVector = Icons.Default.Close,
            contentDescription = stringResource("chat.attachment.remove"),
            iconSize = 14.dp,
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun attachmentChip(
    tooltip: String,
    elevation: AppColors.Elevation,
    fileName: String,
    label: String,
    rowModifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    themedTooltip(text = tooltip) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = AppColors.surfaceColor(elevation),
            border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
        ) {
            Row(
                modifier = Modifier
                    .padding(start = Spacing.small, end = Spacing.micro)
                    .then(rowModifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                fileTypeIcon(fileName = fileName, size = 14.dp)
                Text(
                    text = label,
                    style = AppTextStyles.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
                actions()
            }
        }
    }
}

@Composable
private fun attachmentChipButton(
    onClick: () -> Unit,
    enabled: Boolean,
    imageVector: ImageVector,
    contentDescription: String,
    iconSize: Dp,
    tint: Color,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
            tint = tint,
        )
    }
}
