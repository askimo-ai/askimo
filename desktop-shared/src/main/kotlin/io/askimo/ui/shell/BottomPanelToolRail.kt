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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.quickrun.QuickRunPanelState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.terminal.TerminalPanelTool

/**
 * Icon rail on the left edge of the bottom panel that switches between Terminal and Quick Runs.
 * It is hidden when there is no [quickRunPanelState], so terminal-only hosts keep the plain terminal panel.
 */
@Composable
internal fun bottomPanelToolRail(
    quickRunPanelState: QuickRunPanelState?,
    selectedTool: TerminalPanelTool,
    onSelectTool: (TerminalPanelTool) -> Unit,
) {
    if (quickRunPanelState == null) return
    val runningCount = quickRunPanelState.runningCount
    val terminalLabel = stringResource("quickRun.tool.terminal")
    val quickRunsLabel = stringResource("quickRun.tool.quickRuns")
    Column(
        modifier = Modifier
            .width(44.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(vertical = Spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        // Tooltips go above the icons: one beside them would be hidden by the Swing terminal.
        themedTooltip(text = terminalLabel, placement = TooltipPlacement.TOP) {
            IconButton(
                onClick = { onSelectTool(TerminalPanelTool.Terminal) },
                modifier = Modifier
                    .size(36.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .testTag("bottom-panel-tool-terminal"),
            ) {
                Icon(
                    imageVector = Icons.Default.Terminal,
                    contentDescription = terminalLabel,
                    tint = if (selectedTool == TerminalPanelTool.Terminal) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
        Box {
            themedTooltip(text = quickRunsLabel, placement = TooltipPlacement.TOP) {
                IconButton(
                    onClick = { onSelectTool(TerminalPanelTool.QuickRuns) },
                    modifier = Modifier
                        .size(36.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("bottom-panel-tool-quick-runs"),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = quickRunsLabel,
                        tint = if (selectedTool == TerminalPanelTool.QuickRuns) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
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
