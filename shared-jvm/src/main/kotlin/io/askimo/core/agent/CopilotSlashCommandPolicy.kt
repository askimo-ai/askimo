/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

internal object CopilotSlashCommandPolicy {
    private val skillsListCommand = Regex("(?is)^/skills(?:\\s+list)?\\s*$")
    private val skillInfoCommand = Regex("(?is)^/skills\\s+info\\s+[\\w.-]+\\s*$")
    private val slashName = Regex("^/([^\\s/]+)")

    fun allows(input: String, entries: List<AgentSlashEntry>): Boolean {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/")) return true
        if (skillsListCommand.matches(trimmed) || skillInfoCommand.matches(trimmed)) return true

        val commandName = slashName.find(trimmed)?.groupValues?.getOrNull(1) ?: return false
        return entries.any { entry ->
            entry.invocable &&
                entry.source in setOf(
                    AgentSlashSource.ASKIMO,
                    AgentSlashSource.AGENT_PROJECT,
                    AgentSlashSource.AGENT_PERSONAL,
                    AgentSlashSource.AGENT_PLUGIN,
                ) &&
                normalizeAgentSlashName(entry.name) == normalizeAgentSlashName(commandName)
        }
    }

    fun errorMessage(input: String): String {
        val command = slashName.find(input.trim())?.groupValues?.getOrNull(1)
        return if (command == null) {
            "Copilot slash command is not a discovered skill. Only discovered skills and read-only /skills commands are allowed."
        } else {
            "Copilot slash command '/$command' is not a discovered skill. Only discovered skills and read-only /skills commands are allowed."
        }
    }
}
