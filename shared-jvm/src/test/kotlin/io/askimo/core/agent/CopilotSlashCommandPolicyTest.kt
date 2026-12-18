/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CopilotSlashCommandPolicyTest {

    private val skills = listOf(
        AgentSlashEntry(
            name = "Code-Reviewer",
            description = "Review code",
            source = AgentSlashSource.AGENT_PROJECT,
            invocable = true,
        ),
        AgentSlashEntry(
            name = "pr-stack",
            description = "Copilot built-in skill",
            source = AgentSlashSource.AGENT_BUILTIN,
            invocable = false,
        ),
    )

    @Test
    fun `allows only discovered skill invocations`() {
        assertTrue(CopilotSlashCommandPolicy.allows("/Code-Reviewer inspect this", skills))
        assertTrue(CopilotSlashCommandPolicy.allows("/code-reviewer", skills))
        assertFalse(CopilotSlashCommandPolicy.allows("/pr-stack", skills))
        assertFalse(CopilotSlashCommandPolicy.allows("/allow-all on", skills))
        assertFalse(CopilotSlashCommandPolicy.allows("/permissions allow-all", skills))
        assertFalse(CopilotSlashCommandPolicy.allows("/skills remove reviewer", skills))
    }

    @Test
    fun `allows only read-only skills list and info forms`() {
        assertTrue(CopilotSlashCommandPolicy.allows("/skills", emptyList()))
        assertTrue(CopilotSlashCommandPolicy.allows("/skills list", emptyList()))
        assertTrue(CopilotSlashCommandPolicy.allows("/skills info Code-Reviewer", emptyList()))
        assertFalse(CopilotSlashCommandPolicy.allows("/skills add https://example.com/skill", emptyList()))
        assertFalse(CopilotSlashCommandPolicy.allows("/skills remove Code-Reviewer", emptyList()))
    }
}
