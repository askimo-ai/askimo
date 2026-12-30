/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.SkillDefinition

internal object CopilotSlashCommandPolicy {
    private val skillsListCommand = Regex("(?is)^/skills(?:\\s+list)?\\s*$")
    private val skillInfoCommand = Regex("(?is)^/skills\\s+info\\s+[\\w.-]+\\s*$")
    private val slashName = Regex("^/([^\\s/]+)")

    fun allows(input: String, entries: List<AgentSlashEntry>): Boolean {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/")) return true
        if (skillsListCommand.matches(trimmed) || skillInfoCommand.matches(trimmed)) return true

        val commandName = slashName.find(trimmed)?.run { groupValues.getOrNull(1) } ?: return false
        return entries.any { entry ->
            entry.isInvocable &&
                entry.source in setOf(
                    AgentSlashSource.ASKIMO,
                    AgentSlashSource.AGENT_PROJECT,
                    AgentSlashSource.AGENT_PERSONAL,
                    AgentSlashSource.AGENT_PLUGIN,
                ) &&
                normalizeAgentSlashName(entry.name) == normalizeAgentSlashName(commandName)
        }
    }

    fun withAskimoSkills(entries: List<AgentSlashEntry>, skills: List<SkillDefinition>): List<AgentSlashEntry> {
        val skillsByName = skills.flatMap { skill ->
            listOf(skill.name, skill.slug).map { normalizeAgentSlashName(it) to skill }
        }.toMap()
        val taggedEntries = entries.map { entry ->
            val skill = skillsByName[normalizeAgentSlashName(entry.name)]
            if (skill != null && entry.isInvocable) {
                entry.copy(
                    description = skill.description.ifBlank { entry.description },
                    source = AgentSlashSource.ASKIMO,
                    location = skill.absolutePath.parent?.toString(),
                )
            } else {
                entry
            }
        }
        val askimoNames = taggedEntries
            .filter { it.source == AgentSlashSource.ASKIMO }
            .mapTo(mutableSetOf()) { normalizeAgentSlashName(it.name) }
        val missingSkills = skills
            .filter { skill ->
                listOf(skill.name, skill.slug).none { normalizeAgentSlashName(it) in askimoNames }
            }
            .map { skill ->
                AgentSlashEntry(
                    name = skill.slug,
                    description = skill.description,
                    source = AgentSlashSource.ASKIMO,
                    isInvocable = true,
                    location = skill.absolutePath.parent?.toString(),
                )
            }
        return taggedEntries + missingSkills
    }

    fun errorMessage(input: String): String {
        val command = slashName.find(input.trim())?.run { groupValues.getOrNull(1) }
        return if (command == null) {
            "Copilot slash command is not a discovered skill. Only discovered skills and read-only /skills commands are allowed."
        } else {
            "Copilot slash command '/$command' is not a discovered skill. Only discovered skills and read-only /skills commands are allowed."
        }
    }
}
