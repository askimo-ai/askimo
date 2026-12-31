/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GooseAgentTest {

    @Test
    fun `permission titles map to the goose tool and its permission kind`() {
        val cases = listOf(
            Triple("developer: shell · ls -la", """{"command":"ls -la"}""", AcpToolIdentity("developer__shell", "read")),
            Triple("developer: shell · npm test", """{"command":"npm test"}""", AcpToolIdentity("developer__shell", "execute")),
            Triple("developer: write · notes.txt", """{"path":"notes.txt","content":"x"}""", AcpToolIdentity("developer__write", "edit")),
            Triple("developer: edit · src/App.kt", """{"path":"src/App.kt"}""", AcpToolIdentity("developer__edit", "edit")),
            Triple("developer: tree · src", """{"path":"src"}""", AcpToolIdentity("developer__tree", "read")),
            Triple("developer: read image · shot.png", """{"source":"shot.png"}""", AcpToolIdentity("developer__read_image", "read")),
            Triple("developer: read image · https://x.test/a.png", """{"source":"https://x.test/a.png"}""", AcpToolIdentity("developer__read_image", "fetch")),
            Triple("summon: delegate · fix the build", """{"instructions":"fix the build"}""", AcpToolIdentity("summon__delegate", "other")),
            Triple("github: create issue · Bug", """{"title":"Bug"}""", AcpToolIdentity("github__create_issue", "other")),
            Triple("shell", """{}""", AcpToolIdentity("shell", "other")),
        )
        for ((title, rawInput, expected) in cases) {
            assertEquals(expected, GooseAgent.toolIdentity(toolCall("""{"title":"$title","kind":"other","rawInput":$rawInput}""")), title)
        }
    }

    @Test
    fun `tool call updates use the tool name from goose metadata over a generated title`() {
        val update = toolCall(
            """{"title":"Building the project","rawInput":{"command":"make build"},""" +
                """"_meta":{"goose":{"toolCall":{"toolName":"developer__shell","extensionName":"developer"}}}}""",
        )

        assertEquals(AcpToolIdentity("developer__shell", "execute"), GooseAgent.toolIdentity(update))
    }

    @Test
    fun `a call without a title or goose metadata is left to the advertised kind`() {
        assertNull(GooseAgent.toolIdentity(toolCall("""{"kind":"read","rawInput":{}}""")))
    }

    @Test
    fun `read-only modes tell the model which shell commands still run`() {
        val agent = GooseAgent()

        assertTrue("cat" in agent.modeInstructions(AgentMode.ASK), agent.modeInstructions(AgentMode.ASK))
        assertTrue(agent.modeInstructions(AgentMode.PLAN).startsWith(AgentModeInstructions.forMode(AgentMode.PLAN)))
        assertEquals(AgentModeInstructions.forMode(AgentMode.AGENT), agent.modeInstructions(AgentMode.AGENT))
    }

    @Test
    fun `finds goose's config directory like goose does`(@TempDir tempDir: Path) {
        val home = tempDir.resolve("home").toString()
        val root = tempDir.resolve("goose")
        val xdg = tempDir.resolve("xdg")
        val appData = tempDir.resolve("Roaming").toString()

        assertEquals(root.resolve("config"), GooseAgent.configDir(mapOf("GOOSE_PATH_ROOT" to root.toString()), home, isWindows = false))
        assertEquals(Path.of(home, ".config", "goose"), GooseAgent.configDir(mapOf("GOOSE_PATH_ROOT" to "relative"), home, isWindows = false))
        assertEquals(xdg.resolve("goose"), GooseAgent.configDir(mapOf("XDG_CONFIG_HOME" to xdg.toString()), home, isWindows = false))
        assertEquals(Path.of(appData, "Block", "goose", "config"), GooseAgent.configDir(mapOf("APPDATA" to appData), home, isWindows = true))
    }

    @Test
    fun `tools goose always allows are reported unless they only read`() {
        val dir = Files.createTempDirectory("goose-permissions")
        try {
            val file = dir.resolve("permission.yaml")
            assertTrue(GooseAgent.toolsRunWithoutAsking(file).isEmpty())

            Files.writeString(
                file,
                """
                user:
                  always_allow:
                  - developer__tree
                  - developer__shell
                  - github__create_issue
                  ask_before: []
                  never_allow: []
                smart_approve:
                  always_allow:
                  - developer__write
                """.trimIndent(),
            )
            assertEquals(listOf("developer__shell", "github__create_issue"), GooseAgent.toolsRunWithoutAsking(file))

            Files.writeString(file, "user: [unclosed")
            assertTrue(GooseAgent.toolsRunWithoutAsking(file).isEmpty())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun toolCall(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject
}
