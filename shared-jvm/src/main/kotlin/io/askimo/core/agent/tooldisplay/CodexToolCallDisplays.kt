/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.tooldisplay

import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
import kotlinx.serialization.json.JsonObject

/** Maps a completed `codex exec --json` item by its `type`. */
internal object CodexToolCallDisplays {
    fun from(item: JsonObject): ToolCallDisplay? = when (ToolInputs.string(item, "type")) {
        "command_execution" -> ToolInputs.command(item)?.let {
            ToolCallDisplay(ToolCallKind.EXECUTE, subject = it, exitCode = ToolInputs.int(item, "exit_code"))
        }

        "mcp_tool_call" -> GenericToolCallDisplays.fromKeys(mcpToolName(item), mcpArguments(item))

        else -> null
    }

    fun mcpToolName(item: JsonObject): String = ToolInputs.string(item, "tool", "name") ?: "mcp_tool"

    fun mcpArguments(item: JsonObject): JsonObject? = ToolInputs.objectOf(item["arguments"] ?: item["args"])
}
