/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.event.EventBus
import io.askimo.core.event.user.agentSetupRunEvent
import io.askimo.ui.agent.run.model.setupCommand
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.window.LocalAskimoWindowId

/** Runs [agent]'s setup [command] in a new tab of this window's terminal. */
internal fun runAgentSetup(agent: ExternalAgent, command: String, windowId: String) {
    EventBus.post(agentSetupRunEvent(agent.name, command, windowId))
}

/** "Set up {agent}": runs the agent's setup command in the terminal; the command shows on hover. Nothing when the agent offers no setup. */
@Composable
internal fun agentSetupButton(agent: ExternalAgent, modifier: Modifier = Modifier) {
    val command = agent.setupCommand ?: return
    val windowId = LocalAskimoWindowId.current.value
    themedTooltip(text = command) {
        TextButton(
            onClick = { runAgentSetup(agent, command, windowId) },
            modifier = modifier.pointerHoverIcon(PointerIcon.Hand),
        ) {
            Text(stringResource("agents.setup.action", agent.name), style = AppTextStyles.caption)
        }
    }
}

/** Settings icon beside the agent picker that runs the agent's setup command in the terminal; "Set up {agent}" shows on hover. */
@Composable
internal fun agentSetupIconButton(agent: ExternalAgent) {
    val command = agent.setupCommand ?: return
    val windowId = LocalAskimoWindowId.current.value
    val label = stringResource("agents.setup.action", agent.name)
    themedTooltip(text = label) {
        IconButton(
            onClick = { runAgentSetup(agent, command, windowId) },
            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                imageVector = Icons.Outlined.Settings,
                contentDescription = label,
                modifier = Modifier.size(16.dp),
                tint = AppColors.secondaryIconColor(),
            )
        }
    }
}
