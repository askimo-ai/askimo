/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CopilotSkillDiscoveryParserTest {

    @Test
    fun `parses command descriptions and input hints`() {
        val commands = CopilotSkillDiscoveryParser.parseAvailableCommands(
            Json.parseToJsonElement(
                """[{"name":"Code-Reviewer","description":"Review code","input":{"hint":"file path"}}]""",
            ),
        )

        assertEquals(
            listOf(CopilotAvailableCommand("Code-Reviewer", "Review code", "file path")),
            commands,
        )
    }

    @Test
    fun `parses skill groups and their descriptions`() {
        val skills = CopilotSkillDiscoveryParser.parseSkillsList(
            """
            Available Skills

            project:
              - workspace-review
                Reviews the current project

            personal:
              - writing-helper
                Helps write documentation

            builtin:
              - auto-compact
                Compacts conversation history
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                CopilotListedSkill("workspace-review", "Reviews the current project", AgentSlashSource.AGENT_PROJECT),
                CopilotListedSkill("writing-helper", "Helps write documentation", AgentSlashSource.AGENT_PERSONAL),
                CopilotListedSkill("auto-compact", "Compacts conversation history", AgentSlashSource.AGENT_BUILTIN),
            ),
            skills,
        )
    }

    @Test
    fun `matches advertised skill commands and keeps builtins non-invocable`() {
        val entries = CopilotSkillDiscoveryParser.buildEntries(
            commands = listOf(
                CopilotAvailableCommand("Code-Reviewer", "CLI description", "instructions"),
                CopilotAvailableCommand("workspace-review", "Project description", ""),
            ),
            listedSkills = listOf(
                CopilotListedSkill("Code-Reviewer", "CLI description", AgentSlashSource.AGENT_PROJECT),
                CopilotListedSkill("workspace-review", "Project description", AgentSlashSource.AGENT_PROJECT),
                CopilotListedSkill("auto-compact", "Built-in helper", AgentSlashSource.AGENT_BUILTIN),
            ),
            locations = mapOf("workspace-review" to "/repo/.github/skills/workspace-review/SKILL.md"),
        )

        assertEquals(3, entries.size)
        val codeReviewEntry = entries.first { it.name == "Code-Reviewer" }
        assertEquals(AgentSlashSource.AGENT_PROJECT, codeReviewEntry.source)
        assertTrue(codeReviewEntry.isInvocable)

        val projectEntry = entries.first { it.name == "workspace-review" }
        assertEquals(AgentSlashSource.AGENT_PROJECT, projectEntry.source)
        assertEquals("/repo/.github/skills/workspace-review/SKILL.md", projectEntry.location)
        assertTrue(projectEntry.isInvocable)

        val builtinEntry = entries.first { it.name == "auto-compact" }
        assertEquals(AgentSlashSource.AGENT_BUILTIN, builtinEntry.source)
        assertFalse(builtinEntry.isInvocable)
    }

    @Test
    fun `reads location from skills info output`() {
        assertEquals(
            "Project" to "/workspace/.agents/skills/reviewer/SKILL.md",
            CopilotSkillDiscoveryParser.parseSkillInfo(
                """
                Skill: reviewer

                Source: Project
                Location: /workspace/.agents/skills/reviewer/SKILL.md
                """.trimIndent(),
            ),
        )
    }
}
