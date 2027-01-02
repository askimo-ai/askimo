/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.mcp

import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolSource
import io.askimo.core.intent.requiresApproval
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class McpClientFactoryCategoryTest {
    @Test
    fun `categories use ordered name and description matching`() {
        val cases = listOf(
            Triple("query_items", null, ToolCategory.DATABASE),
            Triple("fetch_data", "database table", ToolCategory.DATABASE),
            Triple("search_service", "HTTP endpoint", ToolCategory.NETWORK),
            Triple("draw_chart", null, ToolCategory.VISUALIZE),
            Triple("find_items", null, ToolCategory.SEARCH),
            Triple("read_file_write_file", null, ToolCategory.FILE_READ),
            Triple("delete_file", null, ToolCategory.FILE_WRITE),
            Triple("parse_data", null, ToolCategory.TRANSFORM),
            Triple("git_branch", null, ToolCategory.VERSION_CONTROL),
            Triple("send_message", null, ToolCategory.COMMUNICATION),
            Triple("get_metric", null, ToolCategory.MONITORING),
            Triple("run_shell", null, ToolCategory.EXECUTE),
            Triple("locate", "find file", ToolCategory.OTHER),
            Triple("unknown", null, ToolCategory.OTHER),
        )
        cases.forEach { (name, description, expected) ->
            val builder = ToolSpecification.builder().name(name)
            if (description != null) builder.description(description)
            val tool = builder.build()
            val category = McpClientFactory().inferToolCategory(tool)
            assertEquals(expected, category, name)
            val config = ToolConfig(tool, category, 0, ToolSource.MCP_EXTERNAL)
            assertEquals(expected == ToolCategory.FILE_WRITE || expected == ToolCategory.EXECUTE, config.requiresApproval(), name)
        }
    }
}
