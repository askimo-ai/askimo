/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.model.agentEditorDisplayPath
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import java.io.File

/** Test tag of the row for [path] in [agentTabSwitcher]. */
internal fun agentTabSwitcherRowTag(path: String) = "agent.tab.switcher.row.$path"

/** Test tag of the unsaved-changes dot on the row for [path] in [agentTabSwitcher]. */
internal fun agentTabSwitcherUnsavedTag(path: String) = "agent.tab.switcher.unsaved.$path"

@Composable
internal fun agentTabSwitcher(
    paths: List<String>,
    selectedPath: String?,
    workDir: File,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.widthIn(min = 320.dp, max = 520.dp),
        shape = RoundedCornerShape(8.dp),
        color = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
        shadowElevation = 12.dp,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(
                text = stringResource("agents.editor.tabs.switcher"),
                style = AppTextStyles.fieldLabel,
                modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            )
            paths.forEach { path ->
                agentTabSwitcherRow(
                    path = path,
                    isSelected = path == selectedPath,
                    workDir = workDir,
                    onSelect = onSelect,
                )
            }
        }
    }
}

@Composable
private fun agentTabSwitcherRow(
    path: String,
    isSelected: Boolean,
    workDir: File,
    onSelect: (String) -> Unit,
) {
    val file = File(path)
    val session = remember(path) { AgentWorkspaceDocumentSessions.get(path) }
    val document by session.state.collectAsState()
    val background = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        AppColors.surfaceColor(AppColors.Elevation.RAISED)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(agentTabSwitcherRowTag(path))
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .clickable { onSelect(path) }
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        fileTypeIcon(fileName = file.name, size = 14.dp)
        agentTabSwitcherRowLabels(
            name = file.name,
            relativePath = agentEditorDisplayPath(file, workDir),
            isSelected = isSelected,
            modifier = Modifier.weight(1f),
        )
        if (showsUnsavedMark(document)) {
            agentEditorUnsavedDot(document, Modifier.testTag(agentTabSwitcherUnsavedTag(path)))
        }
    }
}

@Composable
private fun agentTabSwitcherRowLabels(
    name: String,
    relativePath: String,
    isSelected: Boolean,
    modifier: Modifier,
) {
    val fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
    Column(modifier = modifier) {
        overflowTooltipText(
            text = name,
            fontWeight = fontWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        overflowTooltipText(
            text = relativePath,
            style = AppTextStyles.hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
