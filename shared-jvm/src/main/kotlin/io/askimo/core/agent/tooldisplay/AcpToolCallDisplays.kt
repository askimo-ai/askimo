/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.tooldisplay

import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Maps an Agent Client Protocol `tool_call` update (Copilot, Antigravity) by its `kind`, `locations`
 * and `rawInput`. Copilot reads, for example, arrive as
 * `{"kind":"read","title":"Viewing …","rawInput":{"path":"…","view_range":[1,90]}}`.
 */
internal object AcpToolCallDisplays {
    fun from(update: JsonObject): ToolCallDisplay? {
        val input = update["rawInput"] as? JsonObject
        val locations = (update["locations"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        val paths = locations.mapNotNull { ToolInputs.string(it, "path") }
            .ifEmpty { listOfNotNull(ToolInputs.path(input)) }
        val locationLine = locations.firstOrNull()?.let { ToolInputs.int(it, "line") }?.takeIf { it > 0 }
        val title = ToolInputs.string(update, "title", "kind") ?: "tool"

        val display = when (ToolInputs.string(update, "kind")) {
            "read" -> paths.takeIf { it.isNotEmpty() }?.let { readPaths ->
                val lines = ToolInputs.lineRange(input).takeUnless { it == LineRange.WHOLE_FILE }
                    ?: LineRange.of(locationLine, null)
                ToolCallDisplay(ToolCallKind.READ, paths = readPaths, startLine = lines.start, endLine = lines.end)
            }

            "edit" -> paths.takeIf { it.isNotEmpty() }?.let { editPaths ->
                val kind = if (isCreate(input)) ToolCallKind.CREATE else ToolCallKind.EDIT
                ToolCallDisplay(kind, paths = editPaths, startLine = locationLine)
            }

            "delete" -> paths.takeIf { it.isNotEmpty() }?.let { ToolCallDisplay(ToolCallKind.DELETE, paths = it) }

            "move" -> paths.takeIf { it.isNotEmpty() }?.let { ToolCallDisplay(ToolCallKind.MOVE, paths = it) }

            "search" -> ToolInputs.string(input, "pattern", "query", "regex")?.let {
                ToolCallDisplay(ToolCallKind.SEARCH, subject = it, scope = ToolInputs.path(input) ?: ToolInputs.string(input, "glob"))
            }

            "execute" -> ToolInputs.command(input)?.let { ToolCallDisplay(ToolCallKind.EXECUTE, subject = it) }

            "fetch" -> ToolInputs.string(input, "url")?.let { ToolCallDisplay(ToolCallKind.FETCH, subject = it) }
                ?: ToolInputs.string(input, "query")?.let { ToolCallDisplay(ToolCallKind.WEB_SEARCH, subject = it) }

            else -> null
        }
        return display ?: GenericToolCallDisplays.fromKeys(title, input)
    }

    /** Copilot creates files through its edit tool with `file_text` (or `command: "create"`). */
    private fun isCreate(input: JsonObject?): Boolean = input != null && ("file_text" in input || ToolInputs.string(input, "command") == "create")
}
