/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.tooldisplay

import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ToolCallDisplaysTest {

    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    // ── ACP (Copilot, Antigravity) ───────────────────────────────────────────

    @Test
    fun `copilot view with a range reads those lines`() {
        val display = AcpToolCallDisplays.from(
            obj("""{"kind":"read","title":"Viewing /w/src/Panel.kt","rawInput":{"path":"/w/src/Panel.kt","view_range":[1,90]}}"""),
        )

        assertEquals(ToolCallDisplay(ToolCallKind.READ, paths = listOf("/w/src/Panel.kt"), startLine = 1, endLine = 90), display)
    }

    @Test
    fun `copilot view to the end of file keeps only the first line`() {
        val fromLine = AcpToolCallDisplays.from(obj("""{"kind":"read","rawInput":{"path":"a.kt","view_range":[120,-1]}}"""))
        val wholeFile = AcpToolCallDisplays.from(obj("""{"kind":"read","rawInput":{"path":"a.kt","view_range":[1,-1]}}"""))

        assertEquals(ToolCallDisplay(ToolCallKind.READ, paths = listOf("a.kt"), startLine = 120), fromLine)
        assertEquals(ToolCallDisplay(ToolCallKind.READ, paths = listOf("a.kt")), wholeFile)
    }

    @Test
    fun `acp locations give the path and line`() {
        val display = AcpToolCallDisplays.from(
            obj("""{"kind":"edit","title":"Edit","locations":[{"path":"/w/a.kt","line":42}],"rawInput":{"old_str":"x","new_str":"y"}}"""),
        )

        assertEquals(ToolCallDisplay(ToolCallKind.EDIT, paths = listOf("/w/a.kt"), startLine = 42), display)
    }

    @Test
    fun `acp edit with file text creates the file`() {
        val display = AcpToolCallDisplays.from(obj("""{"kind":"edit","rawInput":{"path":"new.kt","file_text":"class A"}}"""))

        assertEquals(ToolCallDisplay(ToolCallKind.CREATE, paths = listOf("new.kt")), display)
    }

    @Test
    fun `acp execute and search`() {
        val run = AcpToolCallDisplays.from(obj("""{"kind":"execute","title":"git push","rawInput":{"command":"git push"}}"""))
        val search = AcpToolCallDisplays.from(obj("""{"kind":"search","rawInput":{"pattern":"TODO","path":"src"}}"""))

        assertEquals(ToolCallDisplay(ToolCallKind.EXECUTE, subject = "git push"), run)
        assertEquals(ToolCallDisplay(ToolCallKind.SEARCH, subject = "TODO", scope = "src"), search)
    }

    @Test
    fun `acp other kind falls back to the tool title and input keys`() {
        val display = AcpToolCallDisplays.from(obj("""{"kind":"other","title":"read_file","rawInput":{"TargetFile":"/w/b.md"}}"""))

        assertEquals(ToolCallDisplay(ToolCallKind.READ, paths = listOf("/w/b.md")), display)
    }

    // ── Claude Code ──────────────────────────────────────────────────────────

    @Test
    fun `claude read with and without offset and limit`() {
        val whole = ClaudeToolCallDisplays.from("Read", obj("""{"file_path":"/w/a.kt"}"""))
        val range = ClaudeToolCallDisplays.from("Read", obj("""{"file_path":"/w/a.kt","offset":10,"limit":20}"""))

        assertEquals(ToolCallDisplay(ToolCallKind.READ, paths = listOf("/w/a.kt")), whole)
        assertEquals(ToolCallDisplay(ToolCallKind.READ, paths = listOf("/w/a.kt"), startLine = 10, endLine = 29), range)
    }

    @Test
    fun `claude edit write bash and grep`() {
        assertEquals(
            ToolCallDisplay(ToolCallKind.EDIT, paths = listOf("a.kt")),
            ClaudeToolCallDisplays.from("Edit", obj("""{"file_path":"a.kt","old_string":"x","new_string":"y"}""")),
        )
        assertEquals(
            ToolCallDisplay(ToolCallKind.CREATE, paths = listOf("b.kt")),
            ClaudeToolCallDisplays.from("Write", obj("""{"file_path":"b.kt","content":"class B"}""")),
        )
        assertEquals(
            ToolCallDisplay(ToolCallKind.EXECUTE, subject = "./gradlew test"),
            ClaudeToolCallDisplays.from("Bash", obj("""{"command":"./gradlew test","description":"Run tests"}""")),
        )
        assertEquals(
            ToolCallDisplay(ToolCallKind.SEARCH, subject = "fun main", scope = "*.kt"),
            ClaudeToolCallDisplays.from("Grep", obj("""{"pattern":"fun main","glob":"*.kt"}""")),
        )
    }

    // ── Codex ────────────────────────────────────────────────────────────────

    @Test
    fun `codex command keeps its exit code`() {
        val display = CodexToolCallDisplays.from(
            obj("""{"id":"item_1","type":"command_execution","command":"bash -lc ls","aggregated_output":"","exit_code":1,"status":"completed"}"""),
        )

        assertEquals(ToolCallDisplay(ToolCallKind.EXECUTE, subject = "bash -lc ls", exitCode = 1), display)
    }

    @Test
    fun `codex mcp call reads arguments encoded as a JSON string`() {
        val item = obj("""{"type":"mcp_tool_call","server":"fs","tool":"read_file","arguments":"{\"path\":\"/w/c.kt\"}"}""")

        assertEquals(ToolCallDisplay(ToolCallKind.READ, paths = listOf("/w/c.kt")), CodexToolCallDisplays.from(item))
        assertEquals(obj("""{"path":"/w/c.kt"}"""), CodexToolCallDisplays.mcpArguments(item))
    }

    // ── Generic fallback ─────────────────────────────────────────────────────

    @Test
    fun `skill tools show the skill name`() {
        assertEquals(
            ToolCallDisplay(ToolCallKind.SKILL, subject = "pdf"),
            GenericToolCallDisplays.fromKeys("Skill", obj("""{"skill":"pdf"}""")),
        )
        assertEquals(ToolCallDisplay(ToolCallKind.SKILL, subject = "skills-review"), GenericToolCallDisplays.fromKeys("skills-review", null))
    }

    @Test
    fun `tools without recognizable names or keys have no display`() {
        assertNull(GenericToolCallDisplays.fromKeys("weather_lookup", obj("""{"city":"Hanoi"}""")))
        // "location" contains "cat" but is not the cat command.
        assertNull(GenericToolCallDisplays.fromKeys("set_location", obj("""{"path":"/w"}""")))
    }
}
