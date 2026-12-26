/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AgentModeInstructionsTest {

    @Test
    fun `every mode appends its own instruction after the base prompt`() {
        val texts = AgentMode.entries.associateWith { mode ->
            val prompt = AgentModeInstructions.appendTo("Base prompt.\n", mode)
            assertEquals("Base prompt.\n\n${AgentModeInstructions.forMode(mode)}", prompt)
            AgentModeInstructions.forMode(mode)
        }

        assertEquals(AgentMode.entries.size, texts.values.toSet().size)
        assertNotEquals(texts[AgentMode.AGENT], texts[AgentMode.AUTOPILOT])
        assertTrue(texts.getValue(AgentMode.AUTOPILOT).startsWith("Askimo mode: Autopilot."))
    }

    @Test
    fun `blank base prompt yields only the mode instruction`() {
        assertEquals(AgentModeInstructions.forMode(AgentMode.ASK), AgentModeInstructions.appendTo("  ", AgentMode.ASK))
    }

    @Test
    fun `runTracked uses the instruction of the effective mode after a downgrade`() {
        val agent = PromptCapturingAgent(supportedModes = setOf(AgentMode.ASK, AgentMode.AGENT))

        agent.runTracked(systemPrompt = "Base", userInput = "goal", options = AgentRunOptions(mode = AgentMode.AUTOPILOT))

        assertEquals(AgentModeInstructions.appendTo("Base", AgentMode.AGENT), agent.lastSystemPrompt)
    }

    private class PromptCapturingAgent(override val supportedModes: Set<AgentMode>) : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Fake CLI"
        override val installUrl = "https://example.test"
        var lastSystemPrompt: String? = null

        override fun isBinaryAvailable(): Boolean = true

        override fun run(
            systemPrompt: String,
            userInput: String,
            workDir: File?,
            resumeSessionId: String?,
            onToken: (String) -> Unit,
            onToolCall: (toolName: String, detail: String?) -> Unit,
            onStatus: (String) -> Unit,
            onThinking: (String) -> Unit,
            onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
            options: AgentRunOptions,
            onModeChanged: (AgentMode, String?) -> Unit,
        ): Result<String> {
            lastSystemPrompt = systemPrompt
            return Result.success("done")
        }
    }
}
