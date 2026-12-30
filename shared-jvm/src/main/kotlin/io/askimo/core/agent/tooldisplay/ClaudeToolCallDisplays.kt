/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.tooldisplay

import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
import kotlinx.serialization.json.JsonObject

/** Maps a Claude Code `tool_use` block by its tool name and `input`. */
internal object ClaudeToolCallDisplays {
    fun from(name: String, input: JsonObject?): ToolCallDisplay? {
        val path = ToolInputs.path(input)
        val display = when (name) {
            "Read" -> path?.let { readPath ->
                val lines = ToolInputs.lineRange(input)
                ToolCallDisplay(ToolCallKind.READ, paths = listOf(readPath), startLine = lines.start, endLine = lines.end)
            }

            "Edit", "MultiEdit", "NotebookEdit" -> path?.let { ToolCallDisplay(ToolCallKind.EDIT, paths = listOf(it)) }

            "Write" -> path?.let { ToolCallDisplay(ToolCallKind.CREATE, paths = listOf(it)) }

            "Bash" -> ToolInputs.command(input)?.let { ToolCallDisplay(ToolCallKind.EXECUTE, subject = it) }

            "Grep" -> ToolInputs.string(input, "pattern")?.let {
                ToolCallDisplay(ToolCallKind.SEARCH, subject = it, scope = path ?: ToolInputs.string(input, "glob"))
            }

            "Glob" -> ToolInputs.string(input, "pattern")?.let { ToolCallDisplay(ToolCallKind.SEARCH, subject = it, scope = path) }

            "LS" -> path?.let { ToolCallDisplay(ToolCallKind.LIST, paths = listOf(it)) }

            "WebFetch" -> ToolInputs.string(input, "url")?.let { ToolCallDisplay(ToolCallKind.FETCH, subject = it) }

            "WebSearch" -> ToolInputs.string(input, "query")?.let { ToolCallDisplay(ToolCallKind.WEB_SEARCH, subject = it) }

            "TodoWrite" -> ToolCallDisplay(ToolCallKind.PLAN)

            else -> null
        }
        return display ?: GenericToolCallDisplays.fromKeys(name, input)
    }
}
