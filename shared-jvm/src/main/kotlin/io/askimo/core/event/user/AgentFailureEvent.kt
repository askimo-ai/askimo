/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.event.user

import io.askimo.core.event.EventPresentation
import io.askimo.core.event.EventSeverity
import io.askimo.core.event.EventSource
import io.askimo.core.event.EventText
import io.askimo.core.event.EventToastAction
import io.askimo.core.event.EventToastContent
import io.askimo.core.event.EventType
import io.askimo.core.event.WorkspaceTargetedEvent
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.i18n.LocalizationManager
import kotlin.time.Clock
import kotlin.time.Instant

enum class AgentFailureOperation {
    SLASH_DISCOVERY,
    RUN,
}

/**
 * User-visible failure from an external agent. Notifications are deduplicated by [agentId]
 * so retries update the same card instead of accumulating duplicates.
 *
 * When [configurationCommand] is set, the toast and the notification offer a "Set up" action that
 * runs it in the terminal, whatever the error: [isAuthenticationRequired] only marks failures
 * known to be about signing in.
 */
data class AgentFailureEvent(
    val agentId: String,
    val agentName: String,
    val operation: AgentFailureOperation,
    val errorMessage: String,
    val isAuthenticationRequired: Boolean,
    val configurationHint: String? = null,
    val configurationCommand: String? = null,
    override val workspaceId: String? = null,
    override val timestamp: Instant = Clock.System.now(),
) : WorkspaceTargetedEvent {
    override val source: EventSource = EventSource.SYSTEM
    override val type: EventType = EventType.USER
    override val presentation: EventPresentation = EventPresentation.BOTH
    override val severity: EventSeverity
        get() = if (isAuthenticationRequired) EventSeverity.WARNING else EventSeverity.ERROR

    val notificationId: String get() = "agent_failure_$agentId"

    override val toastContent: EventToastContent
        get() = EventToastContent(
            id = notificationId,
            title = EventText(
                key = when {
                    isAuthenticationRequired -> "event.agent.authentication.required"
                    operation == AgentFailureOperation.SLASH_DISCOVERY -> "event.agent.discovery.failed"
                    else -> "event.agent.run.failed"
                },
                arguments = listOf(agentName),
            ),
            message = EventText(
                key = "event.agent.toast.message",
                arguments = listOf(getDetails()),
            ),
            severity = severity,
            action = configurationCommand?.let { command ->
                EventToastAction(
                    label = EventText("agents.setup.action", listOf(agentName)),
                    event = agentSetupRunEvent(agentId, agentName, command),
                    tooltip = command,
                )
            },
        )

    override fun getDetails(): String = if (isAuthenticationRequired) configurationHint?.takeIf(String::isNotBlank) ?: errorMessage else errorMessage
}

/**
 * Runs an agent's setup [command] straight away in a new terminal tab named "Configuring {agent}",
 * so a program already running in the selected tab does not swallow it. The command comes from the
 * agent's own definition, never from the user or the model.
 */
fun agentSetupRunEvent(agentId: String, agentName: String, command: String, windowId: String? = null): RunCodeEvent = RunCodeEvent(
    code = command,
    language = "bash",
    canExecute = true,
    windowId = windowId,
    terminalTitle = LocalizationManager.getString("agents.setup.terminal.title", agentName),
    setupAgentId = agentId,
)
