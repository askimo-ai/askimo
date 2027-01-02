/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.config.AppConfig
import io.askimo.core.util.AskimoHome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.BufferedWriter
import java.io.File
import java.io.StringWriter
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClaudeAgentStreamTest {

    @Test
    fun `stream events preserve callbacks session mode and usage`(@TempDir home: Path) = AskimoHome.withTestBase(home).use {
        AppConfig.reset()
        try {
            checkStreamEvents()
        } finally {
            AppConfig.reset()
        }
    }

    private fun checkStreamEvents() {
        val agent = ClaudeAgent()
        val events = mutableListOf<String>()
        val writer = TrackingWriter()
        val turn = turn(writer) { mode -> events += "mode:$mode" }
        val output = StringBuilder()

        parse(agent, """{"type":"system","subtype":"init","session_id":"session-1","permissionMode":"default"}""", turn, output, events)
        parse(agent, """{"type":"assistant","message":{"content":[{"type":"thinking","thinking":"plan"},{"type":"text","text":"hello"},{"type":"tool_use","name":"Read","input":{"file_path":"a.kt"}}]}}""", turn, output, events)
        parse(agent, """{"type":"user","tool_use_result":{"type":"read","filePath":"/work/a.kt"}}""", turn, output, events)
        parse(agent, """{"type":"result","subtype":"success","result":"done","usage":{"input_tokens":12,"output_tokens":5}}""", turn, output, events)

        assertEquals(listOf("mode:AGENT", "thinking:plan", "token:hello", "tool:Read", "status:✓ read: a.kt", "token:done"), events)
        assertEquals("session-1", agent.lastExecutionSessionId)
        assertEquals(12, agent.lastExecutionUsage?.inputTokens)
        assertEquals(5, agent.lastExecutionUsage?.outputTokens)
        assertEquals("done", output.toString())
        assertTrue(writer.closed)
    }

    @Test
    fun `error result closes input and records agent error`() {
        val agent = ClaudeAgent()
        val events = mutableListOf<String>()
        val writer = TrackingWriter()

        parse(agent, """{"type":"result","is_error":true,"result":"Not logged in"}""", turn(writer) {}, StringBuilder(), events)

        val errorField = ExternalAgentTemplate::class.java.getDeclaredField("resultErrorMessage").apply { isAccessible = true }
        assertEquals("Not logged in", errorField.get(agent))
        assertEquals(listOf("status:result: error | Not logged in"), events)
        assertTrue(writer.closed)
    }

    private fun turn(writer: TrackingWriter, onMode: (AgentMode) -> Unit): AgentTurnChannel = AgentTurnChannel(
        agentName = "Claude Code",
        workDir = File("."),
        options = AgentRunOptions(mode = AgentMode.AUTOPILOT),
        onApprovalRequest = null,
        onStatus = {},
        onModeChanged = { mode, _ -> onMode(mode) },
        writer = BufferedWriter(writer),
    )

    private fun parse(agent: ClaudeAgent, line: String, turn: AgentTurnChannel, output: StringBuilder, events: MutableList<String>) {
        val method = ClaudeAgent::class.java.getDeclaredMethod(
            "parseStreamEvent",
            String::class.java,
            Function1::class.java,
            Function1::class.java,
            Function1::class.java,
            Function1::class.java,
            StringBuilder::class.java,
            AgentTurnChannel::class.java,
        ).apply { isAccessible = true }
        val onToken: (String) -> Unit = { events += "token:$it" }
        val onTool: (AgentToolCall) -> Unit = { events += "tool:${it.name}" }
        val onStatus: (String) -> Unit = { events += "status:$it" }
        val onThinking: (String) -> Unit = { events += "thinking:$it" }
        method.invoke(agent, line, onToken, onTool, onStatus, onThinking, output, turn)
    }

    private class TrackingWriter : StringWriter() {
        var closed = false
        override fun close() {
            closed = true
            super.close()
        }
    }
}
