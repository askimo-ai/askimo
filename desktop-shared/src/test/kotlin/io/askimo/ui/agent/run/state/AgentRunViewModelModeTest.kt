/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.db.DatabaseManager
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.util.AskimoHome
import io.askimo.ui.agent.run.model.agentModeLabelKey
import io.askimo.ui.common.preferences.ApplicationPreferences
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class AgentRunViewModelModeTest {

    private data class RecordedRun(val input: String, val options: AgentRunOptions)

    private class RecordingAgent(override val supportedModes: Set<AgentMode>) : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Recording"
        override val installUrl = ""
        val runs = CopyOnWriteArrayList<RecordedRun>()

        override fun isBinaryAvailable(): Boolean = true

        override fun run(
            systemPrompt: String,
            userInput: String,
            workDir: File?,
            resumeSessionId: String?,
            onToken: (String) -> Unit,
            onToolCall: (AgentToolCall) -> Unit,
            onStatus: (String) -> Unit,
            onThinking: (String) -> Unit,
            onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
            options: AgentRunOptions,
            onModeChanged: (AgentMode, String?) -> Unit,
        ): Result<String> {
            runs += RecordedRun(userInput, options)
            onToken("done")
            return Result.success("done")
        }
    }

    @Test
    fun `selected mode is remembered and never escalates for an agent that lacks it`() {
        withViewModel(RecordingAgent(setOf(AgentMode.ASK, AgentMode.PLAN, AgentMode.AUTOPILOT))) { viewModel, agent ->
            viewModel.selectMode(AgentMode.AGENT)

            assertEquals(AgentMode.AGENT, ApplicationPreferences.getAgentMode())
            assertEquals(AgentMode.PLAN, viewModel.effectiveMode)

            viewModel.sendMessage(agent, "look around")
            waitUntil { agent.runs.size == 1 && viewModel.modeNotice != null }

            assertEquals(AgentMode.PLAN, agent.runs.single().options.mode)
            assertEquals(AgentMode.AGENT, viewModel.selectedMode)
        }
    }

    @Test
    fun `a mode the agent cannot run in shows a notice instead of starting a turn`() {
        withViewModel(RecordingAgent(setOf(AgentMode.AGENT, AgentMode.AUTOPILOT))) { viewModel, agent ->
            viewModel.selectMode(AgentMode.ASK)

            viewModel.sendMessage(agent, "what does this do?")

            assertTrue(agent.runs.isEmpty())
            assertFalse(viewModel.isRunning)
            val modeLabel = LocalizationManager.getString(agentModeLabelKey(AgentMode.ASK))
            assertEquals(LocalizationManager.getString("agents.mode.unavailable", agent.name, modeLabel), viewModel.modeNotice)
        }
    }

    @Test
    fun `autopilot is confirmed once per conversation`() {
        withViewModel(RecordingAgent(AgentMode.entries.toSet())) { viewModel, _ ->
            viewModel.selectMode(AgentMode.AUTOPILOT)
            assertTrue(viewModel.isAutopilotConfirmationNeeded)

            viewModel.confirmAutopilot()
            assertFalse(viewModel.isAutopilotConfirmationNeeded)

            viewModel.startNewConversation()
            assertTrue(viewModel.isAutopilotConfirmationNeeded)

            viewModel.selectMode(AgentMode.AUTOPILOT, confirmed = true)
            assertFalse(viewModel.isAutopilotConfirmationNeeded)
        }
    }

    @Test
    fun `session approvals are kept within a conversation and reset for a new one`() {
        withViewModel(RecordingAgent(AgentMode.entries.toSet())) { viewModel, agent ->
            viewModel.sendMessage(agent, "one")
            waitUntil { agent.runs.size == 1 && !viewModel.isRunning }
            viewModel.sendMessage(agent, "two")
            waitUntil { agent.runs.size == 2 && !viewModel.isRunning }
            viewModel.startNewConversation()
            viewModel.sendMessage(agent, "three")
            waitUntil { agent.runs.size == 3 && !viewModel.isRunning }

            val gates = agent.runs.map { it.options.permissionGate }
            assertSame(gates[0], gates[1])
            assertNotSame(gates[1], gates[2])
        }
    }

    @Test
    fun `implement plan continues in agent mode after a plan turn`() {
        withViewModel(RecordingAgent(AgentMode.entries.toSet())) { viewModel, agent ->
            viewModel.selectMode(AgentMode.PLAN)
            viewModel.sendMessage(agent, "plan the change")
            waitUntil { viewModel.canImplementPlan }

            viewModel.implementPlan()
            waitUntil { agent.runs.size == 2 && !viewModel.isRunning }

            val prompt = LocalizationManager.getString("agents.plan.implement.prompt")
            assertNotEquals("agents.plan.implement.prompt", prompt)
            assertEquals(prompt, agent.runs[1].input)
            assertEquals(AgentMode.AGENT, agent.runs[1].options.mode)
            assertEquals(AgentMode.AGENT, viewModel.selectedMode)
            assertFalse(viewModel.canImplementPlan)
        }
    }

    private fun withViewModel(agent: RecordingAgent, block: (AgentRunViewModel, RecordingAgent) -> Unit) {
        val root = Files.createTempDirectory("askimo-agent-mode")
        try {
            AskimoHome.withTestBase(root).use {
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val viewModel = AgentRunViewModel(
                    workspace = database.getWorkspaceRepository().upsertByPath(root.toFile(), "test"),
                    skills = emptyList(),
                    historyRepo = database.getAgentRunHistoryRepository(),
                    allAgents = listOf(agent),
                )
                try {
                    waitUntil { viewModel.isSelectedAgentReady }
                    block(viewModel, agent)
                    // Run records are saved after isRunning clears; closing the database first leaks an error.
                    waitUntil { !viewModel.isRunning && database.getAgentRunHistoryRepository().countAll() == agent.runs.size }
                } finally {
                    viewModel.close()
                    database.close()
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Condition not met within 5 seconds")
            Thread.sleep(10)
        }
    }
}
