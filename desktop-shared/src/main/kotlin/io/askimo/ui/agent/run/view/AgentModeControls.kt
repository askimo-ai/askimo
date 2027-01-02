/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.ExternalAgent
import io.askimo.ui.agent.run.model.agentModeDescriptionKey
import io.askimo.ui.agent.run.model.agentModeLabelKey
import io.askimo.ui.common.components.ButtonSize
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.components.warningIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.clickableRounded
import io.askimo.ui.common.ui.AboveAnchorPopupPositionProvider
import io.askimo.ui.common.ui.themedTooltip

/**
 * Pill + dropdown for choosing Ask / Plan / Agent / Autopilot. The pill shows the mode the agent
 * actually runs in, which can be less permissive than [selectedMode] when the agent lacks it.
 */
@Composable
internal fun agentModePicker(
    selectedMode: AgentMode,
    effectiveMode: AgentMode?,
    agent: ExternalAgent?,
    enabled: Boolean,
    onSelect: (AgentMode) -> Unit,
) {
    var isExpanded by remember { mutableStateOf(false) }
    val shownMode = effectiveMode ?: selectedMode
    val tooltip = agentModeTooltip(selectedMode, effectiveMode, shownMode, agent)

    Box {
        themedTooltip(text = tooltip) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
                border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
                modifier = Modifier
                    .clickableRounded(
                        shape = MaterialTheme.shapes.small,
                        enabled = enabled,
                        onClick = { isExpanded = true },
                    )
                    .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                ) {
                    Text(
                        text = stringResource(agentModeLabelKey(shownMode)),
                        style = AppTextStyles.hint,
                        color = modeLabelColor(shownMode),
                    )
                    Icon(
                        Icons.Default.ExpandMore,
                        contentDescription = stringResource("agents.mode.label"),
                        modifier = Modifier.size(12.dp),
                        tint = AppColors.secondaryIconColor(),
                    )
                }
            }
        }
        if (isExpanded) {
            agentModeMenu(selectedMode, agent, onDismiss = { isExpanded = false }, onSelect = onSelect)
        }
    }
}

@Composable
private fun agentModeTooltip(
    selectedMode: AgentMode,
    effectiveMode: AgentMode?,
    shownMode: AgentMode,
    agent: ExternalAgent?,
): String = when {
    agent != null && effectiveMode == null -> stringResource(
        "agents.mode.unavailable",
        agent.name,
        stringResource(agentModeLabelKey(selectedMode)),
    )

    agent != null && effectiveMode != selectedMode -> stringResource(
        "agents.mode.fallback",
        agent.name,
        stringResource(agentModeLabelKey(selectedMode)),
        stringResource(agentModeLabelKey(shownMode)),
    )

    else -> stringResource(agentModeDescriptionKey(shownMode))
}

@Composable
private fun agentModeMenu(
    selectedMode: AgentMode,
    agent: ExternalAgent?,
    onDismiss: () -> Unit,
    onSelect: (AgentMode) -> Unit,
) {
    val gapPx = with(LocalDensity.current) { Spacing.extraSmall.roundToPx() }
    AppComponents.anchoredPopup(
        positionProvider = remember(gapPx) { AboveAnchorPopupPositionProvider(gapPx) },
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Max)) {
            AgentMode.entries.forEachIndexed { index, mode ->
                agentModeMenuItem(mode, selectedMode, agent, index < AgentMode.entries.lastIndex, onDismiss, onSelect)
            }
        }
    }
}

@Composable
private fun agentModeMenuItem(
    mode: AgentMode,
    selectedMode: AgentMode,
    agent: ExternalAgent?,
    showDivider: Boolean,
    onDismiss: () -> Unit,
    onSelect: (AgentMode) -> Unit,
) {
    val isSupported = agent?.run { supportedModes.contains(mode) } != false
    AppComponents.themedDropdownMenuItem(
        enabled = isSupported,
        isSelected = mode == selectedMode,
        showDivider = showDivider,
        text = {
            Column(modifier = Modifier.widthIn(max = 320.dp)) {
                Text(
                    text = stringResource(agentModeLabelKey(mode)),
                    color = if (isSupported) modeLabelColor(mode) else AppColors.disabledContentColor(),
                )
                Text(
                    text = if (isSupported) {
                        stringResource(agentModeDescriptionKey(mode))
                    } else {
                        stringResource("agents.mode.unsupported", agent.name)
                    },
                    style = AppTextStyles.hint,
                    color = if (isSupported) AppColors.secondaryIconColor() else AppColors.disabledContentColor(),
                )
            }
        },
        onClick = {
            onDismiss()
            if (isSupported) onSelect(mode)
        },
    )
}

@Composable
private fun modeLabelColor(mode: AgentMode): Color = if (mode == AgentMode.AUTOPILOT) {
    AppColors.warningColor()
} else {
    Color.Unspecified
}

/** Asked once per conversation before the agent may act without approvals. */
@Composable
internal fun autopilotConfirmDialog(
    agentName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        icon = { warningIcon(size = 32.dp) },
        title = { Text(stringResource("agents.mode.autopilot.confirm.title")) },
        text = {
            Text(
                text = stringResource("agents.mode.autopilot.confirm.message", agentName),
                style = AppTextStyles.body,
            )
        },
        confirmButton = {
            dangerButton(onClick = onConfirm) { Text(stringResource("agents.mode.autopilot.confirm")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
        },
    )
}

/** Mode fallback notice and the "Implement plan" follow-up, shown just above the input box. */
@Composable
internal fun agentModeStatusBar(
    notice: String?,
    canImplementPlan: Boolean,
    onDismissNotice: () -> Unit,
    onImplementPlan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (notice == null && !canImplementPlan) return
    Column(
        modifier = modifier.fillMaxWidth().padding(bottom = Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        notice?.let { text ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = AppColors.secondaryIconColor(),
                )
                Text(
                    text = text,
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismissNotice,
                    modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource("action.close"),
                        modifier = Modifier.size(14.dp),
                        tint = AppColors.secondaryIconColor(),
                    )
                }
            }
        }
        if (canImplementPlan) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                primaryButton(onClick = onImplementPlan, size = ButtonSize.COMPACT) {
                    Text(stringResource("agents.plan.implement"))
                }
            }
        }
    }
}
