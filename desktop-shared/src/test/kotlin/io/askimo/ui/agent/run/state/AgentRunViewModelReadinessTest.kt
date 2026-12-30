/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentRunViewModelReadinessTest {

    @Test
    fun `readiness probing does not block view model construction`() {
        val database = DatabaseManager.getInMemoryTestInstance(this)
        val executor = Executors.newSingleThreadExecutor()
        val probeStarted = CountDownLatch(1)
        val releaseProbe = CountDownLatch(1)
        var future: Future<AgentRunViewModel>? = null
        var viewModel: AgentRunViewModel? = null
        val blockingAgent = object : ExternalAgent {
            override val kind = AgentKind.CLAUDE
            override val name = "Blocking"
            override val installUrl = ""

            override fun isBinaryAvailable(): Boolean {
                probeStarted.countDown()
                releaseProbe.await()
                return false
            }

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
            ): Result<String> = Result.success("")
        }

        try {
            future = executor.submit<AgentRunViewModel> {
                AgentRunViewModel(
                    workspace = Workspace(name = "test", path = "."),
                    skills = emptyList(),
                    historyRepo = database.getAgentRunHistoryRepository(),
                    allAgents = listOf(blockingAgent),
                )
            }
            viewModel = future.get(5, TimeUnit.SECONDS)
            assertTrue(probeStarted.await(5, TimeUnit.SECONDS), "background readiness probe did not start")
            assertEquals(emptyMap(), viewModel.agentStateMap)

            releaseProbe.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (viewModel.agentStateMap[AgentKind.CLAUDE.id] == null && System.nanoTime() < deadline) {
                Thread.sleep(10)
            }
            assertEquals(AgentReadiness.NOT_INSTALLED, viewModel.agentStateMap[AgentKind.CLAUDE.id])
        } finally {
            releaseProbe.countDown()
            if (viewModel == null) {
                runCatching { future?.get(2, TimeUnit.SECONDS) }
                    .onSuccess { viewModel = it }
            }
            viewModel?.close()
            executor.shutdownNow()
            database.close()
        }
    }
}
