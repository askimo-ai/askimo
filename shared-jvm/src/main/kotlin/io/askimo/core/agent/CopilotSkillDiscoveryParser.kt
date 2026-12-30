/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class CopilotAvailableCommand(
    val name: String,
    val description: String,
    val inputHint: String,
)

internal data class CopilotListedSkill(
    val name: String,
    val description: String,
    val source: AgentSlashSource,
)

internal object CopilotSkillDiscoveryParser {
    private val groupHeader = Regex("^([\\w][\\w -]*):\\s*$")
    private val skillItem = Regex("^\\s{2,}-\\s+(.+?)\\s*$")

    fun parseAvailableCommands(element: JsonElement?): List<CopilotAvailableCommand> = (element as? JsonArray).orEmpty().mapNotNull { item -> parseAvailableCommand(item) }

    private fun parseAvailableCommand(item: JsonElement): CopilotAvailableCommand? {
        val command = item as? JsonObject ?: return null
        val name = command["name"].stringValue()?.takeIf(String::isNotBlank) ?: return null
        val input = command["input"] as? JsonObject
        return CopilotAvailableCommand(
            name = name.removePrefix("/"),
            description = command["description"].stringValue().orEmpty(),
            inputHint = input?.get("hint").stringValue().orEmpty(),
        )
    }

    fun parseSkillsList(text: String): List<CopilotListedSkill> {
        val skills = mutableListOf<CopilotListedSkill>()
        var source = AgentSlashSource.AGENT_PLUGIN
        var active: CopilotListedSkill? = null
        val description = StringBuilder()

        fun saveActive() {
            active?.let { skill ->
                skills += skill.copy(description = description.toString().trim())
            }
            active = null
            description.clear()
        }

        for (line in text.lineSequence()) {
            val header = groupHeader.matchEntire(line.trim())
            if (header != null) {
                saveActive()
                source = when (header.groupValues[1].trim().lowercase()) {
                    "project" -> AgentSlashSource.AGENT_PROJECT
                    "personal", "user" -> AgentSlashSource.AGENT_PERSONAL
                    "plugin", "plugins" -> AgentSlashSource.AGENT_PLUGIN
                    "builtin", "built-in", "built in" -> AgentSlashSource.AGENT_BUILTIN
                    else -> AgentSlashSource.AGENT_PLUGIN
                }
                continue
            }

            val item = skillItem.matchEntire(line)
            if (item != null) {
                saveActive()
                active = CopilotListedSkill(
                    name = item.groupValues[1].trim(),
                    description = "",
                    source = source,
                )
            } else if (active != null && line.startsWith("    ")) {
                if (description.isNotEmpty()) description.append('\n')
                description.append(line.trim())
            }
        }
        saveActive()
        return skills.distinctBy { normalizeAgentSlashName(it.name) }
    }

    fun buildEntries(
        commands: List<CopilotAvailableCommand>,
        listedSkills: List<CopilotListedSkill>,
        locations: Map<String, String> = emptyMap(),
    ): List<AgentSlashEntry> {
        val commandsByName = commands.associateBy { normalizeAgentSlashName(it.name) }
        return listedSkills.map { listed ->
            val key = normalizeAgentSlashName(listed.name)
            val command = commandsByName[key]
            val canInvoke = command != null && listed.source != AgentSlashSource.AGENT_BUILTIN
            AgentSlashEntry(
                name = command?.name ?: listed.name.removePrefix("/"),
                description = listed.description.ifBlank { command?.description.orEmpty() },
                inputHint = command?.inputHint.orEmpty(),
                source = listed.source,
                isInvocable = canInvoke,
                location = locations[key],
            )
        }
            .distinctBy { normalizeAgentSlashName(it.name) }
    }

    fun parseSkillInfo(text: String): Pair<String?, String?> {
        val source = Regex("(?im)^Source:\\s*(.+?)\\s*$").find(text)?.run { groupValues[1] }
        val location = Regex("(?im)^Location:\\s*(.+?)\\s*$").find(text)?.run { groupValues[1] }
        return source to location
    }

    private fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
}
