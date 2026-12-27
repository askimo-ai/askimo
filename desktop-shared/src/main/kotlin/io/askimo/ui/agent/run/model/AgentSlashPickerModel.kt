/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.normalizeAgentSlashName
import java.util.Locale

internal fun findAgentSlashToken(value: TextFieldValue): AgentSlashToken? {
    if (!value.selection.collapsed) return null
    val cursor = value.selection.start
    if (cursor !in 0..value.text.length) return null
    val start = value.text.substring(0, cursor).indexOfLast(Char::isWhitespace).let { it + 1 }
    if (start >= cursor || value.text[start] != '/') return null
    val end = value.text.indexOfFirstFrom(start + 1) { it.isWhitespace() }.let { if (it < 0) value.text.length else it }
    val query = value.text.substring(start + 1, cursor)
    if (query.any(Char::isWhitespace)) return null
    return AgentSlashToken(start, end, query)
}

internal data class AgentSlashToken(
    val start: Int,
    val end: Int,
    val query: String,
)

internal fun filterAgentSlashEntries(entries: List<AgentSlashEntry>, query: String): List<AgentSlashEntry> {
    val normalizedQuery = query.lowercase(Locale.ROOT)
    return entries
        .filter { entry ->
            normalizedQuery.isBlank() ||
                entry.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                entry.description.lowercase(Locale.ROOT).contains(normalizedQuery)
        }
        .sortedWith(compareBy<AgentSlashEntry>({ it.source.ordinal }, { it.name.lowercase(Locale.ROOT) }))
}

internal fun skillsExplicitlyInvoked(input: String, skills: List<SkillDefinition>): List<SkillDefinition> {
    val command = input.trimStart()
        .takeIf { it.startsWith("/") }
        ?.run {
            drop(1)
                .takeWhile { !it.isWhitespace() }
                .takeIf { it.isNotBlank() }
        }
        ?: return emptyList()
    val normalizedCommand = normalizeAgentSlashName(command)
    return skills.filter { skill ->
        normalizedCommand == normalizeAgentSlashName(skill.name) ||
            normalizedCommand == normalizeAgentSlashName(skill.slug)
    }
}

internal fun replaceAgentSlashToken(value: TextFieldValue, token: AgentSlashToken, entry: AgentSlashEntry): TextFieldValue {
    val insertion = "/${entry.name}"
    val trailingSpace = if (token.end < value.text.length && value.text[token.end].isWhitespace()) "" else " "
    val replacement = insertion + trailingSpace
    val text = value.text.replaceRange(token.start, token.end, replacement)
    val cursor = token.start + replacement.length
    return TextFieldValue(text = text, selection = TextRange(cursor))
}

private inline fun String.indexOfFirstFrom(startIndex: Int, predicate: (Char) -> Boolean): Int {
    for (index in startIndex until length) {
        if (predicate(this[index])) return index
    }
    return -1
}

internal fun mergeAskimoSlashEntries(
    entries: List<AgentSlashEntry>,
    skills: List<SkillDefinition>,
    nativeDiscovery: Boolean,
): List<AgentSlashEntry> {
    if (!nativeDiscovery) return entries
    val skillsByName = skills.flatMap { skill ->
        listOf(skill.name, skill.slug).map { normalizeAgentSlashName(it) to skill }
    }.toMap()
    return entries.map { entry ->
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
}
