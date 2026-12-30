/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.dto.AgentTurnMessageDTO
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.AgentFailureOperation

/** The command the "Set up" action runs in the terminal, or null when the agent offers no setup. */
internal val ExternalAgent.setupCommand: String?
    get() = configurationCommand?.takeIf { isSetupSupported }

/**
 * The notification for a failed agent operation. Every failure carries the agent's setup command,
 * since an agent can fail for setup reasons we do not recognise; a recognised sign-in failure
 * also carries the agent's setup hint.
 */
internal fun agentFailureEvent(
    agent: ExternalAgent,
    operation: AgentFailureOperation,
    error: Throwable,
    workspaceId: String?,
): AgentFailureEvent {
    val isAuthRequired = error.isAuthenticationRequired()
    return AgentFailureEvent(
        agentId = agent.id,
        agentName = agent.name,
        operation = operation,
        errorMessage = error.message ?: agent.name,
        isAuthenticationRequired = isAuthRequired,
        configurationHint = agent.configurationHint.takeIf { isAuthRequired },
        configurationCommand = agent.setupCommand,
        workspaceId = workspaceId,
    )
}

private val SETUP_READINESS = setOf(AgentReadiness.READY, AgentReadiness.NEEDS_SETUP)

/** The selected [agent] when it is installed and supports setup, for the setup button beside the agent picker; else null. */
internal fun selectedAgentSetup(agent: ExternalAgent?, readiness: AgentReadiness?): ExternalAgent? = agent?.takeIf { it.isSetupSupported && readiness in SETUP_READINESS }

/** The conversation's [agent] when its latest reply failed and it supports setup, else null. */
internal fun failedTurnSetupAgent(messages: List<AgentTurnMessageDTO>, agent: ExternalAgent?): ExternalAgent? {
    val latest = messages.lastOrNull() ?: return null
    return agent?.takeIf { !latest.isUser && latest.isFailed && it.isSetupSupported }
}
