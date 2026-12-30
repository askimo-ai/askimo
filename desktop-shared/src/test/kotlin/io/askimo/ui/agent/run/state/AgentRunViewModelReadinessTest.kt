/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.snapshots.Snapshot
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.run.view.runAgentSetup
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@AskimoTestHome
class AgentRunViewModelReadinessTest {

    private class TestAgent(private val binaryAvailable: () -> Boolean = { true }) : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Claude Code"
        override val installUrl = ""
        override val configurationCommand = "claude auth login"
        override val supportedModes = AgentMode.entries.toSet()

        override fun isBinaryAvailable() = binaryAvailable()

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
        ): Result<String> = Result.failure(IllegalStateException("Not logged in · Please run /login"))
    }

    @Test
    fun `setup allows retry in the same conversation and another sign-in failure restores the warning`() {
        withFailedRun { viewModel, agent, completed ->
            val conversation = viewModel.activeConversationId
            val transcript = viewModel.messages

            runAgentSetup(agent, agent.configurationCommand, "agent-3")

            viewModel.awaitReadiness(AgentReadiness.READY)
            assertTrue(viewModel.isSelectedAgentReady)
            assertEquals(conversation, viewModel.activeConversationId)
            assertEquals(transcript, viewModel.messages)

            viewModel.sendMessage(agent, "retry")
            assertTrue(completed.tryAcquire(5, TimeUnit.SECONDS))
            assertEquals(AgentReadiness.NEEDS_SETUP, viewModel.agentStateMap[agent.id])
        }
    }

    @Test
    fun `a new conversation does not inherit the previous sign-in failure`() {
        withFailedRun { viewModel, _, _ ->
            viewModel.startNewConversation()

            viewModel.awaitReadiness(AgentReadiness.READY)
            assertTrue(viewModel.isSelectedAgentReady)
        }
    }

    @Test
    fun `a new conversation rechecks installation instead of assuming setup succeeded`() {
        val installed = AtomicBoolean(true)
        withFailedRun(TestAgent(installed::get)) { viewModel, _, _ ->
            installed.set(false)
            viewModel.startNewConversation()

            viewModel.awaitReadiness(AgentReadiness.NOT_INSTALLED)
        }
    }

    private fun withFailedRun(
        agent: TestAgent = TestAgent(),
        block: (AgentRunViewModel, TestAgent, Semaphore) -> Unit,
    ) {
        val database = DatabaseManager.getInMemoryTestInstance(this)
        val completed = Semaphore(0)
        val viewModel = AgentRunViewModel(
            workspace = database.getWorkspaceRepository().upsertByPath(AskimoHome.base().toFile(), "test"),
            skills = emptyList(),
            historyRepo = database.getAgentRunHistoryRepository(),
            onRunCompleted = { completed.release() },
            allAgents = listOf(agent),
        )
        try {
            viewModel.awaitReadiness(AgentReadiness.READY)
            viewModel.sendMessage(agent, "hello")
            assertTrue(completed.tryAcquire(5, TimeUnit.SECONDS))
            assertEquals(AgentReadiness.NEEDS_SETUP, viewModel.agentStateMap[agent.id])
            block(viewModel, agent, completed)
        } finally {
            viewModel.close()
            database.close()
        }
    }

    private fun AgentRunViewModel.awaitReadiness(expected: AgentReadiness) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (agentStateMap[AgentKind.CLAUDE.id] != expected && System.nanoTime() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(expected, agentStateMap[AgentKind.CLAUDE.id])
    }

    @Test
    fun `readiness probing is nonblocking and readable before the creating composition is applied`() {
        val database = DatabaseManager.getInMemoryTestInstance(this)
        val executor = Executors.newSingleThreadExecutor()
        val probeStarted = CountDownLatch(1)
        val releaseProbe = CountDownLatch(1)
        var future: Future<AgentRunViewModel>? = null
        var viewModel: AgentRunViewModel? = null
        val blockingAgent = TestAgent {
            probeStarted.countDown()
            releaseProbe.await()
            false
        }

        val composition = Snapshot.takeMutableSnapshot()
        try {
            future = executor.submit<AgentRunViewModel> {
                composition.enter {
                    AgentRunViewModel(
                        workspace = Workspace(name = "test", path = "."),
                        skills = emptyList(),
                        historyRepo = database.getAgentRunHistoryRepository(),
                        allAgents = listOf(blockingAgent),
                    )
                }
            }
            viewModel = future.get(5, TimeUnit.SECONDS)
            assertTrue(probeStarted.await(5, TimeUnit.SECONDS), "background readiness probe did not start")
            assertEquals(emptyMap(), viewModel.agentStateMap)

            releaseProbe.countDown()
            viewModel.awaitReadiness(AgentReadiness.NOT_INSTALLED)
            composition.apply().check()
            assertEquals(AgentReadiness.NOT_INSTALLED, viewModel.agentStateMap[blockingAgent.id])
        } finally {
            releaseProbe.countDown()
            if (viewModel == null) {
                runCatching { future?.get(2, TimeUnit.SECONDS) }
                    .onSuccess { viewModel = it }
            }
            viewModel?.close()
            composition.dispose()
            executor.shutdownNow()
            database.close()
        }
    }
}
