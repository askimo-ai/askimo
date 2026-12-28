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
import kotlin.time.Clock
import kotlin.time.Instant

enum class AgentFailureOperation {
    SLASH_DISCOVERY,
    RUN,
}

/**
 * User-visible failure from an external agent. Notifications are deduplicated by [agentId]
 * so retries update the same card instead of accumulating duplicates.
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
            action = configurationCommand
                ?.takeIf { isAuthenticationRequired }
                ?.let { command ->
                    EventToastAction(
                        label = EventText("event.agent.open.terminal"),
                        event = RunCodeEvent(code = command, language = "bash"),
                    )
                },
        )

    override fun getDetails(): String = if (isAuthenticationRequired) configurationHint?.takeIf(String::isNotBlank) ?: errorMessage else errorMessage
}
