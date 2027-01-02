/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentApprovalAction
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource

internal fun agentPickerStatus(isRunning: Boolean, fallbackStatus: String): String = if (isRunning) "" else fallbackStatus

internal fun agentRunningBadgeAlpha(isRunning: Boolean, pulseAlpha: Float): Float = if (isRunning) pulseAlpha else 1f

/** The status label key for an agent; an agent whose readiness is not known yet is still being checked. */
internal fun agentReadinessStatusKey(readiness: AgentReadiness?): String = when (readiness) {
    AgentReadiness.NOT_INSTALLED -> "agents.view.agent.not.installed"
    AgentReadiness.NEEDS_SETUP -> "agents.footer.needs.setup"
    AgentReadiness.READY -> "agents.footer.ready"
    null -> "agents.footer.checking"
}

/** Whether the picker shows the agent's status as an error: it cannot run and nothing is running. */
internal fun agentStatusNeedsAttention(readiness: AgentReadiness?, isRunning: Boolean): Boolean = !isRunning &&
    (readiness == AgentReadiness.NOT_INSTALLED || readiness == AgentReadiness.NEEDS_SETUP)

internal fun agentPickerTooltip(agentName: String, status: String, lockedNotice: String?): String = buildString {
    append(agentName)
    if (status.isNotBlank()) {
        append(" · ")
        append(status)
    }
    if (lockedNotice != null) {
        append("\n")
        append(lockedNotice)
    }
}

/** Deny comes first so the safe choice is nearest the text; a plain allow is the primary button. */
internal fun approvalCardActionOrder(actions: List<AgentApprovalAction>): List<AgentApprovalAction> = actions.sortedBy { action ->
    when (action.effect) {
        AgentApprovalEffect.DENY -> 0
        AgentApprovalEffect.ALLOW_SESSION -> 1
        AgentApprovalEffect.ALLOW -> 2
        AgentApprovalEffect.OTHER -> 3
    }
}

private val agentOwnedSlashSources = setOf(
    AgentSlashSource.AGENT_PROJECT,
    AgentSlashSource.AGENT_PERSONAL,
    AgentSlashSource.AGENT_PLUGIN,
    AgentSlashSource.AGENT_BUILTIN,
)

/** Slash entries that are the agent's own skills, as opposed to Askimo skills and plain commands. */
internal fun agentOwnedSkills(entries: List<AgentSlashEntry>): List<AgentSlashEntry> = entries.filter { it.source in agentOwnedSlashSources }
