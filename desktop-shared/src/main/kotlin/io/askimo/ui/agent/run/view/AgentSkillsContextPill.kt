/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.terminal.freezeTerminalWhileShown
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.appPopupTheme
import io.askimo.ui.common.theme.clickableRounded

/**
 * Summarizes the skills the agent gets as context; clicking it lists them. Without any skills it
 * shows a hint that links to the skills settings instead.
 */
@Composable
internal fun skillsContextPill(
    skills: List<SkillDefinition>,
    agentSkills: List<AgentSlashEntry> = emptyList(),
    onNavigateToSkillsSettings: () -> Unit,
    maxVisibleSkills: Int = 4,
) {
    var isSkillsListExpanded by remember { mutableStateOf(false) }

    if (skills.isNotEmpty() || agentSkills.isNotEmpty()) {
        var pillHeightPx by remember { mutableIntStateOf(0) }
        Box {
            Surface(
                color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .clickableRounded(shape = MaterialTheme.shapes.small, onClick = { isSkillsListExpanded = true })
                    .pointerHoverIcon(PointerIcon.Hand)
                    .onGloballyPositioned { coordinates -> pillHeightPx = coordinates.size.height },
            ) {
                skillsSummaryRow(skills = skills, agentSkillCount = agentSkills.size, maxVisibleSkills = maxVisibleSkills)
            }

            if (isSkillsListExpanded) {
                skillsListPopup(
                    skills = skills,
                    agentSkills = agentSkills,
                    offsetY = pillHeightPx + with(LocalDensity.current) { 4.dp.roundToPx() },
                    onDismiss = { isSkillsListExpanded = false },
                    onManage = {
                        isSkillsListExpanded = false
                        onNavigateToSkillsSettings()
                    },
                )
            }
        }
    } else {
        noSkillsHint(onNavigateToSkillsSettings = onNavigateToSkillsSettings)
    }
}

@Composable
private fun skillsSummaryRow(
    skills: List<SkillDefinition>,
    agentSkillCount: Int,
    maxVisibleSkills: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Icon(
            Icons.Default.Extension,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            if (skills.isNotEmpty()) {
                Text(
                    text = stringResource("agents.agentic.skills.available", skills.size),
                    style = AppTextStyles.hint,
                )
            }
            if (agentSkillCount > 0) {
                Text(
                    text = stringResource("agents.agentic.agent.skills.available", agentSkillCount),
                    style = AppTextStyles.hint,
                )
            }
        }
        val maxVisible = maxVisibleSkills.coerceAtLeast(0)
        skills.take(maxVisible).forEach { skill ->
            Surface(
                color = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
                shape = MaterialTheme.shapes.extraSmall,
            ) {
                Text(
                    text = skill.name,
                    style = AppTextStyles.hint,
                    modifier = Modifier.padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro),
                    maxLines = 1,
                )
            }
        }
        if (skills.size > maxVisible) {
            Text(
                text = "+${skills.size - maxVisible}",
                style = AppTextStyles.hint,
            )
        }
        Icon(
            Icons.Default.ExpandMore,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun skillsListPopup(
    skills: List<SkillDefinition>,
    agentSkills: List<AgentSlashEntry>,
    offsetY: Int,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
) {
    freezeTerminalWhileShown()
    val skillsListState = rememberLazyListState()
    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(0, offsetY),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        appPopupTheme {
            Surface(
                modifier = Modifier.width(380.dp),
                color = AppColors.popupContainerColor(),
                border = AppColors.popupBorderStroke(),
                shape = RoundedCornerShape(8.dp),
                tonalElevation = AppColors.popupSurfaceTonalElevation,
                shadowElevation = AppColors.popupElevation,
            ) {
                Column {
                    Box(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        LazyColumn(
                            state = skillsListState,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(
                                top = Spacing.extraSmall,
                                bottom = Spacing.extraSmall,
                                end = 10.dp,
                            ),
                        ) {
                            if (agentSkills.isNotEmpty()) {
                                item {
                                    Text(
                                        text = stringResource("agents.agentic.agent.skills.available", agentSkills.size),
                                        style = AppTextStyles.hint,
                                        modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                                    )
                                }
                                items(agentSkills) { skill ->
                                    skillsListRow(
                                        name = skill.name,
                                        description = skill.description,
                                        onClick = onDismiss,
                                        trailing = { slashSourceBadge(skill.source) },
                                    )
                                }
                                if (skills.isNotEmpty()) {
                                    item { HorizontalDivider(color = AppColors.codeBlockBorderColor()) }
                                }
                            }
                            items(skills) { skill -> skillsListRow(skill = skill, onClick = onDismiss) }
                        }
                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(skillsListState),
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
                            style = AppComponents.scrollbarStyle(),
                        )
                    }

                    // Sticky footer, outside the scroll area so it is always visible.
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onManage)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = Spacing.medium, vertical = Spacing.medium),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource("agents.view.manage"),
                            style = AppTextStyles.body,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun skillsListRow(
    skill: SkillDefinition,
    onClick: () -> Unit,
) = skillsListRow(skill.name, skill.description, onClick)

@Composable
private fun skillsListRow(
    name: String,
    description: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Icon(
            Icons.Default.Extension,
            contentDescription = null,
            modifier = Modifier.size(16.dp).padding(top = Spacing.micro),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = AppTextStyles.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (description.isNotBlank()) {
                Text(
                    text = description,
                    style = AppTextStyles.hint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
private fun noSkillsHint(onNavigateToSkillsSettings: () -> Unit) {
    Surface(
        color = AppColors.surfaceColor(AppColors.Elevation.RAISED),
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                Icons.Default.Extension,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = AppColors.tertiaryIconColor(),
            )
            Text(
                text = stringResource("agents.agentic.no.skills.hint"),
                style = AppTextStyles.hint,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onNavigateToSkillsSettings,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(text = stringResource("agents.view.manage"))
            }
        }
    }
}
