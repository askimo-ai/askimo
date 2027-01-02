/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.util.Platform
import java.io.File

/** The slash popup: discovery status, the matching skills and commands, and a footer to manage skills. */
@Composable
internal fun ColumnScope.agentSlashPickerContent(
    entries: List<AgentSlashEntry>,
    selectedIndex: Int,
    isLoading: Boolean,
    discoveryError: String?,
    showCopilotManagementHint: Boolean,
    onSelect: (Int, AgentSlashEntry) -> Unit,
    onManageAskimoSkills: () -> Unit,
) {
    Column(
        modifier = Modifier
            .widthIn(max = 560.dp)
            .padding(vertical = Spacing.extraSmall),
    ) {
        Text(
            text = stringResource("agents.slash.title"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
        )
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        agentSlashDiscoveryStatus(isLoading = isLoading, discoveryError = discoveryError)
        if (entries.isEmpty()) {
            Text(
                text = stringResource("agents.slash.empty"),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
            )
        } else {
            agentSlashEntryList(entries = entries, selectedIndex = selectedIndex, onSelect = onSelect)
        }
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        agentSlashPickerFooter(showCopilotManagementHint = showCopilotManagementHint, onManageAskimoSkills = onManageAskimoSkills)
    }
}

@Composable
private fun agentSlashDiscoveryStatus(isLoading: Boolean, discoveryError: String?) {
    if (isLoading) {
        Text(
            text = stringResource("agents.slash.loading"),
            style = AppTextStyles.hint,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
        )
    }
    if (discoveryError != null) {
        Text(
            text = stringResource("agents.slash.discovery.failed", discoveryError),
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun agentSlashEntryList(
    entries: List<AgentSlashEntry>,
    selectedIndex: Int,
    onSelect: (Int, AgentSlashEntry) -> Unit,
) {
    val listState = rememberLazyListState()
    Box(modifier = Modifier.heightIn(max = 320.dp)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(bottom = Spacing.extraSmall),
        ) {
            itemsIndexed(
                items = entries,
                key = { _, entry -> "${entry.source.name}-${entry.name}" },
            ) { index, entry ->
                agentSlashEntryRow(
                    entry = entry,
                    isSelected = index == selectedIndex,
                    onClick = { onSelect(index, entry) },
                )
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun agentSlashEntryRow(
    entry: AgentSlashEntry,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val isEnabled = entry.isInvocable
    val contentColor = if (isEnabled) MaterialTheme.colorScheme.onSurface else AppColors.disabledContentColor()
    val supportingColor = if (isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.disabledContentColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent)
            .clickable(enabled = isEnabled, onClick = onClick)
            .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Icon(
            Icons.Default.Extension,
            contentDescription = null,
            modifier = Modifier.size(15.dp).padding(top = Spacing.micro),
            tint = supportingColor,
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "/${entry.name}",
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                slashSourceBadge(entry.source)
            }
            agentSlashEntryDetails(entry = entry, supportingColor = supportingColor)
        }
    }
}

@Composable
private fun agentSlashEntryDetails(entry: AgentSlashEntry, supportingColor: Color) {
    if (entry.description.isNotBlank()) {
        Text(
            text = entry.description,
            style = AppTextStyles.hint,
            color = supportingColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (entry.inputHint.isNotBlank()) {
        Text(
            text = stringResource("agents.slash.input.hint", entry.inputHint),
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    entry.location?.let { location ->
        Text(
            text = location,
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clickable { Platform.openInFileManager(File(location)) }
                .pointerHoverIcon(PointerIcon.Hand),
        )
    }
    if (entry.source == AgentSlashSource.AGENT_BUILTIN) {
        Text(
            text = stringResource("agents.slash.builtin.auto"),
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun agentSlashPickerFooter(showCopilotManagementHint: Boolean, onManageAskimoSkills: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onManageAskimoSkills)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource("agents.slash.manage.askimo"),
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.primary,
        )
        if (showCopilotManagementHint) {
            Text(
                text = stringResource("agents.slash.manage.copilot"),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun slashSourceBadge(source: AgentSlashSource) {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = stringResource(source.labelKey()),
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
        )
    }
}

private fun AgentSlashSource.labelKey(): String = when (this) {
    AgentSlashSource.ASKIMO -> "agents.slash.source.askimo"
    AgentSlashSource.AGENT_PROJECT -> "agents.slash.source.project"
    AgentSlashSource.AGENT_PERSONAL -> "agents.slash.source.personal"
    AgentSlashSource.AGENT_PLUGIN -> "agents.slash.source.plugin"
    AgentSlashSource.AGENT_BUILTIN -> "agents.slash.source.builtin"
    AgentSlashSource.COMMAND -> "agents.slash.source.command"
}
