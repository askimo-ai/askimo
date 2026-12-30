/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.run.model.AgentMentionItem
import io.askimo.ui.agent.run.model.AgentMentionKind
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText

/** Rows for the inline mention popup opened by a trigger such as `#`. */
@Composable
internal fun agentMentionPickerContent(
    title: String,
    items: List<AgentMentionItem>,
    selectedIndex: Int,
    onSelect: (Int, AgentMentionItem) -> Unit,
) {
    Column(
        modifier = Modifier
            .widthIn(min = 300.dp, max = 480.dp)
            .padding(vertical = Spacing.extraSmall),
    ) {
        Text(
            text = title,
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
        )
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        val listState = rememberLazyListState()
        LaunchedEffect(selectedIndex) {
            if (selectedIndex in items.indices) listState.animateScrollToItem(selectedIndex)
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
            itemsIndexed(items = items, key = { _, item -> item.id }) { index, item ->
                agentMentionRow(
                    item = item,
                    highlighted = index == selectedIndex,
                    onClick = { onSelect(index, item) },
                )
            }
        }
    }
}

@Composable
private fun agentMentionRow(
    item: AgentMentionItem,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val contentColor = if (item.isEnabled) MaterialTheme.colorScheme.onSurface else AppColors.disabledContentColor()
    val supportingColor = if (item.isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.disabledContentColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (highlighted) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent)
            .clickable(enabled = item.isEnabled, onClick = onClick)
            .pointerHoverIcon(if (item.isEnabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small)
            .testTag("agent-mention-${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        when (item.kind) {
            AgentMentionKind.ALL_OPEN_FILES -> Icon(
                Icons.Default.LibraryAdd,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = if (item.isEnabled) MaterialTheme.colorScheme.primary else supportingColor,
            )

            AgentMentionKind.FILE -> fileTypeIcon(fileName = item.label, size = 15.dp)
        }
        val label = when (item.kind) {
            AgentMentionKind.ALL_OPEN_FILES -> stringResource("agents.mention.openFiles.all", item.count)
            AgentMentionKind.FILE -> item.label
        }
        overflowTooltipText(
            text = label,
            style = AppTextStyles.bodyCompact,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
        )
        overflowTooltipText(
            text = item.detail,
            style = AppTextStyles.hint,
            color = supportingColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (item.isSelected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
