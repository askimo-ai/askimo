/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.BufferedWriter
import java.io.File
import java.io.StringWriter

class ClaudeControlProtocolTest {

    @TempDir
    lateinit var workspace: File

    @TempDir
    lateinit var plansDir: File

    private val stdin = StringWriter()
    private val cards = mutableListOf<AgentApprovalRequest>()
    private val plans = mutableListOf<String>()

    @Test
    fun `allowing a tool echoes its input back to Claude`() {
        val protocol = protocol(AgentMode.AGENT)

        assertTrue(protocol.handle(canUseTool("r1", "Bash", """{"command":"npm test"}""")))
        assertTrue(cards.single().resolve(AgentPermissionGate.ACTION_ALLOW))

        val response = responses().single()
        assertEquals("r1", response["request_id"]!!.jsonPrimitive.content)
        assertEquals("allow", response.behavior())
        assertEquals("npm test", response["response"]!!.jsonObject["updatedInput"]!!.jsonObject["command"]!!.jsonPrimitive.content)
    }

    @Test
    fun `plan mode denies edits without a card but allows Claude's own plan file`() {
        val protocol = protocol(AgentMode.PLAN)

        protocol.handle(canUseTool("r1", "Write", """{"file_path":"src/a.kt","content":"x"}"""))
        protocol.handle(canUseTool("r2", "Write", """{"file_path":${JsonPrimitive(File(plansDir, "plan.md").path)},"content":"x"}"""))

        assertTrue(cards.isEmpty())
        assertEquals(listOf("deny", "allow"), responses().map { it.behavior() })
    }

    @Test
    fun `exit plan mode shows the plan and stops the turn`() {
        val protocol = protocol(AgentMode.PLAN)

        protocol.handle(canUseTool("r1", ClaudeControlProtocol.EXIT_PLAN_MODE, """{"plan":"  1. Do it  "}"""))

        assertEquals(listOf("1. Do it"), plans)
        assertEquals("deny", responses().single().behavior())
    }

    @Test
    fun `a cancel request withdraws the pending card`() {
        val protocol = protocol(AgentMode.AGENT)
        protocol.handle(canUseTool("r1", "Edit", """{"file_path":"a.kt"}"""))

        assertTrue(protocol.handle("""{"type":"control_cancel_request","request_id":"r1"}"""))

        assertTrue(cards.single().isResolved)
        assertFalse(protocol.handle("""{"type":"assistant","message":{}}"""))
    }

    private fun protocol(mode: AgentMode): ClaudeControlProtocol {
        val turn = AgentTurnChannel(
            agentName = "Claude Code",
            workDir = workspace,
            options = AgentRunOptions(mode = mode, permissionGate = AgentPermissionGate(workspace)),
            onApprovalRequest = cards::add,
            onStatus = {},
            onModeChanged = { _, _ -> },
            writer = BufferedWriter(stdin),
        )
        return ClaudeControlProtocol(turn, plans::add, plansDir.toPath())
    }

    private fun canUseTool(id: String, tool: String, input: String) = """{"type":"control_request","request_id":"$id","request":{"subtype":"can_use_tool","tool_name":"$tool","input":$input}}"""

    private fun responses(): List<JsonObject> = stdin.toString().lines().filter { it.isNotBlank() }.map { line ->
        Json.parseToJsonElement(line).jsonObject["response"]!!.jsonObject
    }

    private fun JsonObject.behavior(): String = this["response"]!!.jsonObject["behavior"]!!.jsonPrimitive.content
}
