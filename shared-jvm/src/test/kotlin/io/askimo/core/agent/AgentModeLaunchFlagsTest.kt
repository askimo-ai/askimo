/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentModeLaunchFlagsTest {

    private val workDir = File("/tmp/askimo-mode-flags")

    @Test
    fun `codex read-only modes use the read-only sandbox instead of bypassing it`() {
        for (mode in listOf(AgentMode.ASK, AgentMode.PLAN)) {
            val command = codexCommand(mode)
            val sandbox = command.indexOf("sandbox_mode=\"read-only\"")
            assertTrue(sandbox in 0 until command.indexOf("exec"), "$mode: $command")
            assertTrue("approval_policy=\"never\"" in command, "$mode: $command")
            assertFalse("--dangerously-bypass-approvals-and-sandbox" in command, "$mode: $command")
        }

        val autopilot = codexCommand(AgentMode.AUTOPILOT)
        assertTrue("--dangerously-bypass-approvals-and-sandbox" in autopilot)
        assertFalse("sandbox_mode=\"read-only\"" in autopilot)
    }

    @Test
    fun `claude routes permissions to Askimo and only skips them in autopilot`() {
        val ask = claudeCommand(AgentMode.ASK)
        assertEquals("default", ask.valueAfter("--permission-mode"))
        assertTrue(ask.disallowedTools().containsAll(listOf("Bash", "Edit", "Write", "MultiEdit", "NotebookEdit")), "$ask")

        val plan = claudeCommand(AgentMode.PLAN)
        assertEquals("plan", plan.valueAfter("--permission-mode"))
        assertTrue("Bash" in plan.disallowedTools(), "$plan")
        // Write stays available so Claude can save its own plan file; edits are blocked by plan mode.
        assertFalse("Write" in plan.disallowedTools(), "$plan")

        val agent = claudeCommand(AgentMode.AGENT)
        assertEquals("default", agent.valueAfter("--permission-mode"))
        assertFalse("--disallowedTools" in agent)

        val autopilot = claudeCommand(AgentMode.AUTOPILOT)
        assertTrue("--dangerously-skip-permissions" in autopilot)
        assertFalse("--permission-mode" in autopilot)

        for (command in listOf(ask, plan, agent, autopilot)) {
            assertEquals("stdio", command.valueAfter("--permission-prompt-tool"))
        }
        for (command in listOf(ask, plan, agent)) {
            assertFalse("--dangerously-skip-permissions" in command)
        }
    }

    @Test
    fun `copilot denies shell and workspace writes only in read-only modes`() {
        val writeRule = "write(${workDir.absoluteFile.normalize().path}/**)"
        for (mode in listOf(AgentMode.ASK, AgentMode.PLAN)) {
            val command = copilotCommand(mode)
            assertEquals(listOf("shell", writeRule), command.valuesAfter("--deny-tool"), "$mode: $command")
        }
        for (mode in listOf(AgentMode.AGENT, AgentMode.AUTOPILOT)) {
            assertEquals(listOf("copilot", "--acp"), copilotCommand(mode))
        }
    }

    @Test
    fun `copilot sets a higher skill budget but preserves an explicit override`() {
        val defaults = mutableMapOf<String, String>()
        CopilotAgent.applyDefaultSkillCharBudget(defaults)
        assertEquals(CopilotAgent.DEFAULT_SKILL_CHAR_BUDGET, defaults["SKILL_CHAR_BUDGET"])

        val configured = mutableMapOf("SKILL_CHAR_BUDGET" to "200000")
        CopilotAgent.applyDefaultSkillCharBudget(configured)
        assertEquals("200000", configured["SKILL_CHAR_BUDGET"])
    }

    private fun codexCommand(mode: AgentMode): List<String> = templateCommand(CodexAgent(), mode)

    private fun claudeCommand(mode: AgentMode): List<String> = templateCommand(ClaudeAgent(), mode)

    private fun templateCommand(agent: ExternalAgentTemplate, mode: AgentMode): List<String> {
        val method = agent.javaClass.getDeclaredMethod(
            "buildCommand",
            String::class.java,
            String::class.java,
            String::class.java,
            File::class.java,
            String::class.java,
            AgentRunOptions::class.java,
        )
        method.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return method.invoke(agent, "agent", "", "prompt", workDir, null, AgentRunOptions(mode = mode)) as List<String>
    }

    private fun copilotCommand(mode: AgentMode): List<String> {
        val agent = CopilotAgent()
        val method = agent.javaClass.getDeclaredMethod(
            "launchCommand",
            String::class.java,
            AgentRunOptions::class.java,
            File::class.java,
        )
        method.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return method.invoke(agent, "copilot", AgentRunOptions(mode = mode), workDir) as List<String>
    }

    private fun List<String>.valueAfter(flag: String): String? = getOrNull(indexOf(flag).takeIf { it >= 0 }?.plus(1) ?: -1)

    private fun List<String>.valuesAfter(flag: String): List<String> = indices.filter { this[it] == flag }.mapNotNull { getOrNull(it + 1) }

    private fun List<String>.disallowedTools(): List<String> = valueAfter("--disallowedTools")?.split(',').orEmpty()
}
