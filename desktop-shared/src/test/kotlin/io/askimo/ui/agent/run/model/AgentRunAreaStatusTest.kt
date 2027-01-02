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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentRunAreaStatusTest {

    @Test
    fun `running agent picker hides its status text`() {
        assertEquals("", agentPickerStatus(isRunning = true, fallbackStatus = "Agent running"))
        assertEquals("Ready", agentPickerStatus(isRunning = false, fallbackStatus = "Ready"))
    }

    @Test
    fun `running agent badge keeps its pulse alpha`() {
        assertEquals(0.35f, agentRunningBadgeAlpha(isRunning = true, pulseAlpha = 0.35f))
        assertEquals(1f, agentRunningBadgeAlpha(isRunning = false, pulseAlpha = 0.35f))
    }

    @Test
    fun `each readiness has its status label and an unknown one is still being checked`() {
        assertEquals("agents.view.agent.not.installed", agentReadinessStatusKey(AgentReadiness.NOT_INSTALLED))
        assertEquals("agents.footer.needs.setup", agentReadinessStatusKey(AgentReadiness.NEEDS_SETUP))
        assertEquals("agents.footer.ready", agentReadinessStatusKey(AgentReadiness.READY))
        assertEquals("agents.footer.checking", agentReadinessStatusKey(null))
    }

    @Test
    fun `a missing or unconfigured agent is flagged only while idle`() {
        assertTrue(agentStatusNeedsAttention(AgentReadiness.NOT_INSTALLED, isRunning = false))
        assertTrue(agentStatusNeedsAttention(AgentReadiness.NEEDS_SETUP, isRunning = false))
        assertFalse(agentStatusNeedsAttention(AgentReadiness.NEEDS_SETUP, isRunning = true))
        assertFalse(agentStatusNeedsAttention(AgentReadiness.READY, isRunning = false))
        assertFalse(agentStatusNeedsAttention(null, isRunning = false))
    }

    @Test
    fun `the picker tooltip adds the status and the lock notice when present`() {
        assertEquals("Claude", agentPickerTooltip("Claude", status = "", lockedNotice = null))
        assertEquals("Claude · Ready", agentPickerTooltip("Claude", status = "Ready", lockedNotice = null))
        assertEquals("Claude · Ready\nLocked", agentPickerTooltip("Claude", status = "Ready", lockedNotice = "Locked"))
    }

    @Test
    fun `approval actions show deny first and plain allow last before other actions`() {
        val actions = listOf(
            AgentApprovalAction("other", "other", AgentApprovalEffect.OTHER),
            AgentApprovalAction("allow", "allow", AgentApprovalEffect.ALLOW),
            AgentApprovalAction("session", "session", AgentApprovalEffect.ALLOW_SESSION),
            AgentApprovalAction("deny", "deny", AgentApprovalEffect.DENY),
        )

        assertEquals(listOf("deny", "session", "allow", "other"), approvalCardActionOrder(actions).map { it.id })
    }

    @Test
    fun `agent-owned slash entries are distinguished from Askimo skills and commands`() {
        val entries = AgentSlashSource.entries.map { AgentSlashEntry(name = it.name, source = it, isInvocable = true) }

        assertEquals(
            listOf(AgentSlashSource.AGENT_PROJECT, AgentSlashSource.AGENT_PERSONAL, AgentSlashSource.AGENT_PLUGIN, AgentSlashSource.AGENT_BUILTIN),
            agentOwnedSkills(entries).map { it.source },
        )
        assertEquals(
            emptyList<AgentSlashEntry>(),
            agentOwnedSkills(entries.filter { it.source == AgentSlashSource.ASKIMO || it.source == AgentSlashSource.COMMAND }),
        )
    }
}
