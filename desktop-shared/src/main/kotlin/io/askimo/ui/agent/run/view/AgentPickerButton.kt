/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.ExternalAgent
import io.askimo.ui.agent.run.model.agentPickerStatus
import io.askimo.ui.agent.run.model.agentPickerTooltip
import io.askimo.ui.agent.run.model.agentReadinessStatusKey
import io.askimo.ui.agent.run.model.agentRunningBadgeAlpha
import io.askimo.ui.agent.run.model.agentStatusNeedsAttention
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.clickableRounded
import io.askimo.ui.common.ui.AboveAnchorPopupPositionProvider
import io.askimo.ui.common.ui.themedTooltip

/**
 * Compact agent picker in the input controls. It is locked once the conversation has a turn in it
 * (a fresh run or a reopened one), so the agent can't be switched mid-session.
 */
@Composable
internal fun agentPickerButton(viewModel: AgentRunViewModel) {
    var isMenuExpanded by remember { mutableStateOf(false) }
    val pulseAlpha = agentRunningPulseAlpha()
    val isRunning = viewModel.isRunning
    val isEnabled = viewModel.allAgents.isNotEmpty() && !isRunning && !viewModel.isAgentSelectionLocked
    val selectedAgent = viewModel.selectedAgentRaw
    val readiness = selectedAgent?.let { viewModel.agentStateMap[it.id] }
    val statusKey = if (selectedAgent == null) "agents.view.agent.not.installed" else agentReadinessStatusKey(readiness)
    val status = agentPickerStatus(isRunning, stringResource(statusKey))
    val tooltip = agentPickerTooltip(
        agentName = selectedAgent?.name ?: stringResource("agents.view.no.agent"),
        status = status,
        lockedNotice = if (viewModel.isAgentSelectionLocked) stringResource("agents.view.agent.locked") else null,
    )
    Box {
        themedTooltip(text = tooltip) {
            agentPickerChip(
                agent = selectedAgent,
                readiness = readiness,
                status = status,
                isRunning = isRunning,
                isEnabled = isEnabled,
                badgeAlpha = agentRunningBadgeAlpha(isRunning, pulseAlpha),
                description = tooltip,
                onClick = { isMenuExpanded = true },
            )
        }
        if (isMenuExpanded) {
            agentPickerMenu(
                viewModel = viewModel,
                isEnabled = isEnabled,
                pulseAlpha = pulseAlpha,
                onDismiss = { isMenuExpanded = false },
            )
        }
    }
}

@Composable
private fun agentRunningPulseAlpha(): Float {
    val transition = rememberInfiniteTransition(label = "agentRunningPulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "agentRunningBadgePulseAlpha",
    )
    return alpha
}

@Composable
private fun agentPickerChip(
    agent: ExternalAgent?,
    readiness: AgentReadiness?,
    status: String,
    isRunning: Boolean,
    isEnabled: Boolean,
    badgeAlpha: Float,
    description: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
        border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
        modifier = Modifier
            .semantics(mergeDescendants = true) { contentDescription = description }
            .clickableRounded(shape = MaterialTheme.shapes.small, enabled = isEnabled, onClick = onClick)
            .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            if (agent != null) {
                agentIdentityBadge(kind = agent.kind, readiness = readiness, modifier = Modifier.alpha(badgeAlpha))
            } else {
                Text(text = "?", style = AppTextStyles.hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val isReady = readiness == AgentReadiness.READY && !isRunning
            if (!isReady && status.isNotBlank()) {
                Text(
                    text = status,
                    style = AppTextStyles.hint,
                    color = if (agentStatusNeedsAttention(readiness, isRunning)) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
            }
            if (isEnabled) {
                Icon(
                    Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = AppColors.secondaryIconColor(),
                )
            }
        }
    }
}

@Composable
private fun agentPickerMenu(
    viewModel: AgentRunViewModel,
    isEnabled: Boolean,
    pulseAlpha: Float,
    onDismiss: () -> Unit,
) {
    val gapPx = with(LocalDensity.current) { Spacing.extraSmall.roundToPx() }
    val selectedAgentId = viewModel.selectedAgentRaw?.id
    AppComponents.anchoredPopup(
        positionProvider = remember(gapPx) { AboveAnchorPopupPositionProvider(gapPx) },
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Max)) {
            viewModel.allAgents.forEach { agent ->
                val isSelected = agent.id == selectedAgentId
                val isRunningAgent = isSelected && viewModel.isRunning
                val readiness = viewModel.agentStateMap[agent.id]
                agentPickerMenuItem(
                    agent = agent,
                    readiness = readiness,
                    status = if (isRunningAgent) "" else stringResource(agentReadinessStatusKey(readiness)),
                    isSelected = isSelected,
                    badgeAlpha = agentRunningBadgeAlpha(isRunningAgent, pulseAlpha),
                    onClick = {
                        if (isEnabled) viewModel.selectAgent(agent.id)
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun agentPickerMenuItem(
    agent: ExternalAgent,
    readiness: AgentReadiness?,
    status: String,
    isSelected: Boolean,
    badgeAlpha: Float,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                agentIdentityBadge(kind = agent.kind, readiness = readiness, modifier = Modifier.alpha(badgeAlpha))
                Text(text = agent.name)
                if (status.isNotBlank()) {
                    Text(text = status, style = AppTextStyles.hint)
                }
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = AppColors.secondaryIconColor(),
                    )
                }
            }
        },
        onClick = onClick,
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
    )
}
