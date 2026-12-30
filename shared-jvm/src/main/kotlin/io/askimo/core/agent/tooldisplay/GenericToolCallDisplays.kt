/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.tooldisplay

import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
import kotlinx.serialization.json.JsonObject

/**
 * Last-resort mapping by tool name words and input keys, for tools no agent-specific mapper
 * knows (MCP tools, unknown ACP kinds). Returns `null` when nothing matches, so the UI keeps
 * showing the tool name.
 */
internal object GenericToolCallDisplays {
    private val WORD_SEPARATOR = Regex("[^A-Za-z0-9]+|(?<=[a-z0-9])(?=[A-Z])")

    fun fromKeys(name: String, input: JsonObject?): ToolCallDisplay? {
        if (name.startsWith("skill", ignoreCase = true)) {
            return ToolCallDisplay(ToolCallKind.SKILL, subject = ToolInputs.string(input, "skill", "name", "command") ?: name)
        }
        input ?: return null
        val words = name.split(WORD_SEPARATOR).filter { it.isNotEmpty() }.map { it.lowercase() }
        fun hasWord(vararg prefixes: String) = words.any { word -> prefixes.any(word::startsWith) }

        val path = ToolInputs.path(input)
        if (path != null && (hasWord("read", "view") || "cat" in words)) {
            val lines = ToolInputs.lineRange(input)
            return ToolCallDisplay(ToolCallKind.READ, paths = listOf(path), startLine = lines.start, endLine = lines.end)
        }
        if (path != null && hasWord("write", "edit", "replace")) {
            return ToolCallDisplay(ToolCallKind.EDIT, paths = listOf(path))
        }
        ToolInputs.command(input)?.let { return ToolCallDisplay(ToolCallKind.EXECUTE, subject = it) }
        val pattern = ToolInputs.string(input, "pattern", "query")
        if (pattern != null && (hasWord("search", "find") || "grep" in words)) {
            return ToolCallDisplay(ToolCallKind.SEARCH, subject = pattern, scope = path ?: ToolInputs.string(input, "glob"))
        }
        ToolInputs.string(input, "url")?.let { return ToolCallDisplay(ToolCallKind.FETCH, subject = it) }
        return null
    }
}
