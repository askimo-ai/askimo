/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

class AgentPermissionGateTest {

    @TempDir
    lateinit var workspace: File

    private val gate by lazy { AgentPermissionGate(workspace) }

    @Test
    fun `read-only modes deny everything except reads`() {
        for (mode in listOf(AgentMode.ASK, AgentMode.PLAN)) {
            assertEquals(AgentPermissionGate.Decision.Ask, gate.decide(mode, read()))
            for (request in listOf(edit("a.txt"), command("ls"), AgentToolRequest("fetch", ToolCategory.FETCH))) {
                assertTrue(gate.decide(mode, request) is AgentPermissionGate.Decision.Deny, "$mode allowed $request")
            }
        }
    }

    @Test
    fun `session rules skip the card in agent mode but never override a read-only mode`() {
        assertTrue(gate.remember(edit("src/a.kt")))

        assertEquals(AgentPermissionGate.Decision.Allow, gate.decide(AgentMode.AGENT, edit("${workspace.path}/docs/b.md")))
        assertTrue(gate.decide(AgentMode.PLAN, edit("src/a.kt")) is AgentPermissionGate.Decision.Deny)

        gate.clear()
        assertEquals(AgentPermissionGate.Decision.Ask, gate.decide(AgentMode.AGENT, edit("src/a.kt")))
    }

    @Test
    fun `edits outside the workspace or through an escaping symlink are never remembered`() {
        val outside = Files.createTempDirectory("gate-outside").toFile()
        try {
            val link = File(workspace, "link").toPath()
            Files.createSymbolicLink(link, outside.toPath())

            assertNull(gate.sessionKeys(edit("../elsewhere.txt")))
            assertNull(gate.sessionKeys(edit(File(outside, "x.txt").path)))
            assertNull(gate.sessionKeys(edit("link/new-file.txt")))
            assertNull(gate.sessionKeys(edit("src/a.kt", "/etc/hosts")))
            assertNull(gate.sessionKeys(AgentToolRequest("edit", ToolCategory.EDIT)))
            assertFalse(gate.remember(edit("../elsewhere.txt")))
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test
    fun `command rules match program and subcommand of every segment`() {
        assertTrue(gate.remember(command("git status && npm test")))

        assertEquals(AgentPermissionGate.Decision.Allow, gate.decide(AgentMode.AGENT, command("git status --short")))
        assertEquals(AgentPermissionGate.Decision.Allow, gate.decide(AgentMode.AGENT, command("npm test --silent")))
        assertEquals(AgentPermissionGate.Decision.Ask, gate.decide(AgentMode.AGENT, command("git push")))
        assertEquals(AgentPermissionGate.Decision.Ask, gate.decide(AgentMode.AGENT, command("git status; rm -rf build")))
    }

    @Test
    fun `command keys reject lines that can hide another command`() {
        assertEquals(setOf("git status", "npm test"), CommandRuleKeys.keysFor("git status && npm test"))
        assertEquals(setOf("npm run", "tail"), CommandRuleKeys.keysFor("CI=1 npm run build 2>&1 | tail -5"))
        assertEquals(setOf("ls"), CommandRuleKeys.keysFor("ls -la 'a; b'"))
        assertEquals(setOf("gradlew build"), CommandRuleKeys.keysFor("./gradlew build"))

        listOf(
            "echo $(rm -rf /)",
            "echo `whoami`",
            "diff <(ls a) <(ls b)",
            "bash -c 'ls'",
            "sudo rm file",
            "env FOO=1 ls",
            "python -c 'print(1)'",
            "node -e 'process.exit()'",
            "find . | xargs rm",
            "echo 'unterminated",
            "",
        ).forEach { assertNull(CommandRuleKeys.keysFor(it), it) }
    }

    @Test
    fun `cards offer approve for this session only when the request can be remembered`() {
        val cards = mutableListOf<AgentApprovalRequest>()
        val answers = mutableListOf<Boolean>()
        fun handle(request: AgentToolRequest) = gate.handle(AgentMode.AGENT, request, "id", "Agent", cards::add, {}) { allowed, _ -> answers += allowed }

        handle(command("bash -c 'ls'"))
        assertEquals(
            listOf(AgentPermissionGate.ACTION_ALLOW, AgentPermissionGate.ACTION_DENY),
            cards.last().actions.map { it.id },
        )

        handle(command("git status"))
        assertTrue(cards.last().actions.any { it.effect == AgentApprovalEffect.ALLOW_SESSION })
        assertTrue(cards.last().resolve(AgentPermissionGate.ACTION_ALLOW_SESSION))

        assertNull(handle(command("git status")))
        assertEquals(2, cards.size)
        assertEquals(listOf(true, true), answers)
    }

    @Test
    fun `requests are denied when no card can be shown`() {
        var answer: Pair<Boolean, String?>? = null
        val card = gate.handle(AgentMode.AUTOPILOT, command("git push"), "id", "Agent", null, {}) { allowed, message ->
            answer = allowed to message
        }

        assertTrue(card!!.isResolved)
        assertEquals(false to AgentPermissionGate.USER_DENIED_MESSAGE, answer)
    }

    @Test
    fun `effective mode never escalates`() {
        val withoutAgentMode = setOf(AgentMode.ASK, AgentMode.PLAN, AgentMode.AUTOPILOT)
        assertEquals(AgentMode.PLAN, resolveEffectiveMode(AgentMode.AGENT, withoutAgentMode))
        assertEquals(AgentMode.AUTOPILOT, resolveEffectiveMode(AgentMode.AUTOPILOT, withoutAgentMode))
        assertNull(resolveEffectiveMode(AgentMode.AGENT, setOf(AgentMode.AUTOPILOT)))
    }

    private fun read() = AgentToolRequest("Read", ToolCategory.READ)

    private fun edit(vararg paths: String) = AgentToolRequest("Edit", ToolCategory.EDIT, paths = paths.toList())

    private fun command(line: String) = AgentToolRequest("Bash", ToolCategory.EXECUTE, command = line)
}
