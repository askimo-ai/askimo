/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolStrategy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeoutException

class McpToolsFormatTest {

    // ── failures ─────────────────────────────────────────────────────────────

    @Test
    fun `a TimeoutException is a timeout`() {
        assertTrue(isTimeoutFailure(TimeoutException("slow")))
    }

    @Test
    fun `an exception caused by a TimeoutException is a timeout`() {
        assertTrue(isTimeoutFailure(RuntimeException("wrapped", TimeoutException())))
    }

    @Test
    fun `a message naming TimeoutException is a timeout whatever its case`() {
        assertTrue(isTimeoutFailure(RuntimeException("java.util.concurrent.TimeoutException: slow")))
        assertTrue(isTimeoutFailure(RuntimeException("a timeoutexception occurred")))
    }

    @Test
    fun `other failures are not timeouts`() {
        assertFalse(isTimeoutFailure(RuntimeException("connection refused")))
        assertFalse(isTimeoutFailure(RuntimeException("timed out")))
        assertFalse(isTimeoutFailure(IllegalStateException()))
        assertFalse(isTimeoutFailure(RuntimeException("outer", IllegalStateException("inner"))))
    }

    @Test
    fun `a timeout is reported with the friendly message`() {
        assertEquals(TOOLS_TIMEOUT_MESSAGE, toolsLoadFailureMessage(TimeoutException("slow")))
        assertTrue(TOOLS_TIMEOUT_MESSAGE.startsWith("Connection timeout:"))
    }

    @Test
    fun `other failures are reported with their own message or a generic one`() {
        assertEquals("connection refused", toolsLoadFailureMessage(RuntimeException("connection refused")))
        assertEquals("Failed to load tools", toolsLoadFailureMessage(IllegalStateException()))
        assertEquals(TOOLS_LOAD_FAILED_MESSAGE, toolsLoadFailureMessage(IllegalStateException()))
    }

    // ── filtering ────────────────────────────────────────────────────────────

    private val readFile = toolConfig("read_file", "Reads a file from disk")
    private val sendEmail = toolConfig("send_email", "Send an Email message")
    private val listDir = toolConfig("list_dir", null)
    private val allTools = listOf(readFile, sendEmail, listDir)

    @Test
    fun `no tools means no matches`() {
        assertEquals(emptyList<Any>(), filterTools(null, ""))
        assertEquals(emptyList<Any>(), filterTools(null, "x"))
        assertEquals(emptyList<Any>(), filterTools(emptyList(), "x"))
    }

    @Test
    fun `a blank query keeps every tool in order`() {
        assertEquals(allTools, filterTools(allTools, ""))
        assertEquals(allTools, filterTools(allTools, "   "))
        assertSame(allTools, filterTools(allTools, " "))
    }

    @Test
    fun `the query matches names`() {
        assertEquals(allTools, filterTools(allTools, "_"))
        assertEquals(listOf(readFile), filterTools(allTools, "ad_"))
        assertEquals(listOf(listDir), filterTools(allTools, "list"))
    }

    @Test
    fun `matches keep the order of the tools`() {
        assertEquals(listOf(readFile, sendEmail), filterTools(allTools, "m"))
        assertEquals(listOf(sendEmail, readFile), filterTools(listOf(sendEmail, readFile, listDir), "m"))
    }

    @Test
    fun `the query matches descriptions`() {
        assertEquals(listOf(readFile), filterTools(allTools, "disk"))
        assertEquals(listOf(sendEmail), filterTools(allTools, "message"))
    }

    @Test
    fun `matching ignores case on both sides and surrounding blanks`() {
        assertEquals(listOf(sendEmail), filterTools(allTools, "  EMAIL "))
        assertEquals(listOf(readFile), filterTools(allTools, "READ_FILE"))
        assertEquals(listOf(sendEmail), filterTools(allTools, "an email"))
    }

    @Test
    fun `a tool without a description only matches by name`() {
        assertEquals(listOf(listDir), filterTools(allTools, "list_dir"))
        assertEquals(emptyList<Any>(), filterTools(listOf(listDir), "null"))
    }

    @Test
    fun `a query inside a blank-padded phrase keeps its inner blanks`() {
        assertEquals(listOf(readFile), filterTools(allTools, " file from "))
        assertEquals(emptyList<Any>(), filterTools(allTools, "file  from"))
    }

    // ── updates ──────────────────────────────────────────────────────────────

    @Test
    fun `enabling a tool selects it`() {
        val tools = listOf(toolConfig("a", isEnabled = false, isSelected = false), toolConfig("b", isEnabled = false, isSelected = false))

        val updated = tools.withToolEnabled("a", enabled = true)

        assertTrue(updated[0].isEnabled)
        assertTrue(updated[0].isSelected)
        assertEquals(tools[1], updated[1])
    }

    @Test
    fun `disabling a tool keeps its selection as it was`() {
        val selected = listOf(toolConfig("a", isSelected = true)).withToolEnabled("a", enabled = false)
        val unselected = listOf(toolConfig("a", isSelected = false)).withToolEnabled("a", enabled = false)

        assertFalse(selected[0].isEnabled)
        assertTrue(selected[0].isSelected)
        assertFalse(unselected[0].isEnabled)
        assertFalse(unselected[0].isSelected)
    }

    @Test
    fun `enabling an unknown tool changes nothing`() {
        val tools = listOf(toolConfig("a", isEnabled = false))
        assertEquals(tools, tools.withToolEnabled("zzz", enabled = true))
    }

    @Test
    fun `only the named tool gets the approval policy`() {
        val tools = listOf(toolConfig("a"), toolConfig("b"), toolConfig("c"))

        val updated = tools.withToolApproval("b", ToolApprovalPolicy.ALWAYS_AUTO)

        assertEquals(ToolApprovalPolicy.DEFAULT, updated[0].approvalPolicy)
        assertEquals(ToolApprovalPolicy.ALWAYS_AUTO, updated[1].approvalPolicy)
        assertEquals(ToolApprovalPolicy.DEFAULT, updated[2].approvalPolicy)
        assertEquals(tools[1].copy(approvalPolicy = ToolApprovalPolicy.ALWAYS_AUTO), updated[1])
    }

    // ── labels and names ─────────────────────────────────────────────────────

    @Test
    fun `each strategy maps to its label key`() {
        assertEquals("mcp.instance.tool.strategy.intent", strategyLabelKey(ToolStrategy.INTENT_BASED))
        assertEquals("mcp.instance.tool.strategy.followup", strategyLabelKey(ToolStrategy.FOLLOW_UP_BASED))
        assertEquals("mcp.instance.tool.strategy.both", strategyLabelKey(ToolStrategy.BOTH))
    }

    @Test
    fun `anything else is an unknown strategy`() {
        assertEquals("mcp.instance.tool.strategy.unknown", strategyLabelKey(0))
        assertEquals("mcp.instance.tool.strategy.unknown", strategyLabelKey(4))
        assertEquals("mcp.instance.tool.strategy.unknown", strategyLabelKey(-1))
    }

    @Test
    fun `the suggested export name replaces every blank`() {
        assertEquals("My_Server_tools", exportSuggestedName("My Server"))
        assertEquals("a_b_c_tools", exportSuggestedName("a b c"))
        assertEquals("plain_tools", exportSuggestedName("plain"))
        assertEquals("_tools", exportSuggestedName(""))
    }

    // ── JSON ─────────────────────────────────────────────────────────────────

    @Test
    fun `no tools make an empty array`() {
        assertEquals("[\n]", toolsToJson(emptyList()))
    }

    @Test
    fun `a single tool has no trailing comma`() {
        val json = toolsToJson(listOf(toolConfig("only", "d", ToolCategory.FILE_WRITE, ToolStrategy.FOLLOW_UP_BASED)))

        assertEquals(
            listOf(
                "[",
                "  {",
                "    \"name\": \"only\",",
                "    \"description\": \"d\",",
                "    \"category\": \"FILE_WRITE\",",
                "    \"strategy\": 2",
                "  }",
                "]",
            ).joinToString("\n"),
            json,
        )
    }

    @Test
    fun `tools are separated by commas and a missing description is null`() {
        val json = toolsToJson(listOf(toolConfig("a"), toolConfig("b", null, ToolCategory.EXECUTE, ToolStrategy.BOTH)))

        assertTrue(json.contains("  },\n  {"), json)
        assertTrue(json.contains("\"description\": null,"), json)
        assertTrue(json.contains("\"category\": \"EXECUTE\","), json)
        assertTrue(json.endsWith("  }\n]"), json)
        assertEquals(1, Regex("\\},").findAll(json).count())
    }

    @Test
    fun `the strategy is written as a number`() {
        assertTrue(toolsToJson(listOf(toolConfig("a", strategy = 3))).contains("\"strategy\": 3\n"))
    }

    @Test
    fun `strings are quoted and escaped`() {
        assertEquals("null", (null as String?).toJsonString())
        assertEquals("\"\"", "".toJsonString())
        assertEquals("\"plain\"", "plain".toJsonString())
        assertEquals("\"say \\\"hi\\\"\"", "say \"hi\"".toJsonString())
        assertEquals("\"a\\\\b\"", "a\\b".toJsonString())
        assertEquals("\"l1\\nl2\\r\\tend\"", "l1\nl2\r\tend".toJsonString())
    }

    @Test
    fun `a backslash is escaped before the quote it precedes`() {
        assertEquals("\"\\\\\\\"\"", "\\\"".toJsonString())
    }
}
