/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalAction
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class AgentRunViewModelApprovalTest {

    /** Asks for one approval and blocks until it is resolved or the run is cancelled. */
    private class ApprovingAgent : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Approving"
        override val installUrl = ""
        override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet()
        val decision = CompletableFuture<String>()

        override fun isBinaryAvailable(): Boolean = true

        override fun cancel() {
            decision.complete("cancelled")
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
        ): Result<String> {
            onApprovalRequest?.invoke(approvalRequest("edit-1", name) { decision.complete(it) })
            decision.get(10, TimeUnit.SECONDS)
            return Result.success("done")
        }
    }

    /** Finishes at once and keeps its approval callback, so a test can call it after the turn. */
    private class LateApprovalAgent : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Late"
        override val installUrl = ""
        override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet()

        @Volatile
        var approvalCallback: ((AgentApprovalRequest) -> Unit)? = null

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
            approvalCallback = onApprovalRequest
            return Result.success("done")
        }
    }

    @Test
    fun `agent approval is denied after the agent timeout, not the chat setting`() {
        withViewModel(ApprovingAgent(), approvalTimeout = 100.milliseconds) { viewModel, agent ->
            viewModel.sendMessage(agent, "edit something")

            // Chat's models.toolApprovalTimeoutMs is 120 s, far beyond this wait.
            assertEquals("deny", agent.decision.get(5, TimeUnit.SECONDS))
            waitUntil { viewModel.pendingAgentApprovals.isEmpty() }
        }
    }

    @Test
    fun `stop still denies a pending approval`() {
        withViewModel(ApprovingAgent(), approvalTimeout = AGENT_APPROVAL_TIMEOUT) { viewModel, agent ->
            viewModel.sendMessage(agent, "edit something")
            waitUntil { viewModel.pendingAgentApprovals.isNotEmpty() }

            viewModel.cancelRun()

            assertEquals("deny", agent.decision.get(5, TimeUnit.SECONDS))
            waitUntil { viewModel.pendingAgentApprovals.isEmpty() && !viewModel.isRunning }
            assertTrue(agent.decision.isDone)
        }
    }

    @Test
    fun `an approval request after the turn ended is denied without a card`() {
        withViewModel(LateApprovalAgent(), approvalTimeout = AGENT_APPROVAL_TIMEOUT) { viewModel, agent ->
            viewModel.sendMessage(agent, "edit something")
            waitUntil { !viewModel.isRunning && agent.approvalCallback != null }

            val lateDecision = CompletableFuture<String>()
            agent.approvalCallback?.invoke(approvalRequest("late-1", agent.name) { lateDecision.complete(it) })

            assertEquals("deny", lateDecision.get(5, TimeUnit.SECONDS))
            assertTrue(viewModel.pendingAgentApprovals.isEmpty())
        }
    }

    private fun <A : ExternalAgent> withViewModel(agent: A, approvalTimeout: Duration, block: (AgentRunViewModel, A) -> Unit) {
        val root = Files.createTempDirectory("askimo-agent-approval")
        try {
            AskimoHome.withTestBase(root).use {
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val viewModel = AgentRunViewModel(
                    workspace = database.getWorkspaceRepository().upsertByPath(root.toFile(), "test"),
                    skills = emptyList(),
                    historyRepo = database.getAgentRunHistoryRepository(),
                    allAgents = listOf(agent),
                    approvalTimeout = approvalTimeout,
                )
                try {
                    waitUntil { viewModel.isSelectedAgentReady }
                    block(viewModel, agent)
                    // The run record is saved after isRunning clears; closing the database first leaks an error.
                    waitUntil { !viewModel.isRunning && database.getAgentRunHistoryRepository().countAll() == 1 }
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

private fun approvalRequest(requestId: String, agentName: String, onResolve: (String) -> Unit) = AgentApprovalRequest(
    requestId = requestId,
    agentName = agentName,
    toolName = "edit",
    detail = null,
    actions = listOf(
        AgentApprovalAction("allow", "agents.approval.allow", AgentApprovalEffect.ALLOW),
        AgentApprovalAction("deny", "agents.approval.deny", AgentApprovalEffect.DENY),
    ),
    onResolve = onResolve,
)
