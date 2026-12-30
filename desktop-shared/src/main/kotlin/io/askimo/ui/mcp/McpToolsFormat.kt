/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolStrategy
import java.util.concurrent.TimeoutException

internal const val TOOLS_LOAD_FAILED_MESSAGE = "Failed to load tools"

internal const val TOOLS_TIMEOUT_MESSAGE =
    "Connection timeout: Unable to connect to MCP server. Please check if the server is running and accessible."

/** True when [error] is, wraps or merely mentions a [TimeoutException]. */
internal fun isTimeoutFailure(error: Throwable): Boolean = error is TimeoutException ||
    error.cause is TimeoutException ||
    error.message?.contains("TimeoutException", ignoreCase = true) == true

/** The message the dialog shows when listing tools failed with [error]. */
internal fun toolsLoadFailureMessage(error: Throwable): String = if (isTimeoutFailure(error)) {
    TOOLS_TIMEOUT_MESSAGE
} else {
    error.message ?: TOOLS_LOAD_FAILED_MESSAGE
}

/** The tools whose name or description contains [query], ignoring case and surrounding blanks. A blank query keeps every tool. */
internal fun filterTools(tools: List<ToolConfig>?, query: String): List<ToolConfig> {
    val needle = query.trim().lowercase()
    val allTools = tools.orEmpty()
    return if (needle.isEmpty()) allTools else allTools.filter { tool -> tool.matches(needle) }
}

private fun ToolConfig.matches(needle: String): Boolean = specification.name().lowercase().contains(needle) ||
    specification.description()?.run { lowercase().contains(needle) } == true

/** Turning a tool on also selects it, as the service does when persisting the change. */
internal fun List<ToolConfig>.withToolEnabled(toolName: String, enabled: Boolean): List<ToolConfig> = map { tool ->
    if (tool.specification.name() == toolName) {
        tool.copy(isEnabled = enabled, isSelected = enabled || tool.isSelected)
    } else {
        tool
    }
}

internal fun List<ToolConfig>.withToolApproval(toolName: String, policy: ToolApprovalPolicy): List<ToolConfig> = map { tool ->
    if (tool.specification.name() == toolName) tool.copy(approvalPolicy = policy) else tool
}

/** The i18n key of the label describing a [ToolConfig.strategy] bit mask. */
internal fun strategyLabelKey(strategy: Int): String = when (strategy) {
    ToolStrategy.INTENT_BASED -> "mcp.instance.tool.strategy.intent"
    ToolStrategy.FOLLOW_UP_BASED -> "mcp.instance.tool.strategy.followup"
    ToolStrategy.BOTH -> "mcp.instance.tool.strategy.both"
    else -> "mcp.instance.tool.strategy.unknown"
}

/** The file name suggested for exporting an instance's tools, without extension. */
internal fun exportSuggestedName(instanceName: String): String = "${instanceName.replace(" ", "_")}_tools"

/** Serializes name, description, category and strategy of every tool as a JSON array. */
internal fun toolsToJson(tools: List<ToolConfig>): String = buildString {
    appendLine("[")
    tools.forEachIndexed { index, tool ->
        appendLine("  {")
        appendLine("    \"name\": ${tool.specification.name().toJsonString()},")
        appendLine("    \"description\": ${tool.specification.description().toJsonString()},")
        appendLine("    \"category\": ${tool.category.name.toJsonString()},")
        append("    \"strategy\": ${tool.strategy}")
        appendLine()
        append("  }")
        if (index < tools.lastIndex) appendLine(",") else appendLine()
    }
    append("]")
}

internal fun String?.toJsonString(): String {
    if (this == null) return "null"
    val escaped = this
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")
    return "\"$escaped\""
}
