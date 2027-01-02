/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.terminal.TerminalPanelTool

/**
 * Icon rail on the left edge of the bottom panel that switches between Terminal and Quick Runs.
 * Hosts show it only when there is a [quickRunPanelState], so terminal-only hosts keep the plain terminal panel.
 */
@Composable
internal fun bottomPanelToolRail(
    quickRunPanelState: QuickRunPanelState,
    selectedTool: TerminalPanelTool,
    onSelectTool: (TerminalPanelTool) -> Unit,
) {
    val runningCount = quickRunPanelState.runningCount
    val terminalColors = AppColors.categoricalColors(AppColors.CategoricalHue.BLUE)
    val quickRunsColors = AppColors.categoricalColors(AppColors.CategoricalHue.AMBER)
    val terminalLabel = stringResource("quickRun.tool.terminal")
    val quickRunsLabel = stringResource("quickRun.tool.quickRuns")
    Column(
        modifier = Modifier
            .width(COLLAPSED_NAVIGATION_SIDEBAR_WIDTH)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(vertical = Spacing.small)
            .testTag("bottom-panel-tool-rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        // Tooltips go above the icons: one beside them would be hidden by the Swing terminal.
        themedTooltip(text = terminalLabel, placement = TooltipPlacement.TOP) {
            railToolButton(
                onClick = { onSelectTool(TerminalPanelTool.TERMINAL) },
                icon = Icons.Default.Terminal,
                label = terminalLabel,
                tag = "bottom-panel-tool-terminal",
                selected = selectedTool == TerminalPanelTool.TERMINAL,
                colors = terminalColors,
            )
        }
        Box {
            themedTooltip(text = quickRunsLabel, placement = TooltipPlacement.TOP) {
                railToolButton(
                    onClick = { onSelectTool(TerminalPanelTool.QUICK_RUNS) },
                    icon = Icons.Default.PlayArrow,
                    label = quickRunsLabel,
                    tag = "bottom-panel-tool-quick-runs",
                    selected = selectedTool == TerminalPanelTool.QUICK_RUNS,
                    colors = quickRunsColors,
                )
            }
            // Outside the tooltip anchor, which merges the semantics of everything inside it.
            if (runningCount > 0) {
                Badge(
                    modifier = Modifier.align(Alignment.TopEnd).testTag("quick-run-running-badge"),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(runningCount.toString())
                }
            }
        }
    }
}

@Composable
private fun railToolButton(
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    tag: String,
    selected: Boolean,
    colors: AppColors.CategoricalColors,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 36.dp) {
        IconButton(
            onClick = onClick,
            colors = IconButtonDefaults.iconButtonColors(containerColor = if (selected) colors.softContainer else Color.Transparent),
            modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand).testTag(tag),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) colors.fill else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
