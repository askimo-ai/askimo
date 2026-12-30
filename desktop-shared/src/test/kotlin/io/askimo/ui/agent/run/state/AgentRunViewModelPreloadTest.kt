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
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class AgentRunViewModelPreloadTest {

    private class RecordingAgent : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Recording"
        override val installUrl = ""
        override val supportedModes = AgentMode.entries.toSet()
        val resumeSessionIds = CopyOnWriteArrayList<String?>()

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
            resumeSessionIds += resumeSessionId
            onToken("done")
            return Result.success("done")
        }
    }

    @Test
    fun `a conversation run by a known agent resumes its session and locks the picker`() {
        withViewModel { viewModel, agent, history, workspaceId ->
            val record = history.saved(workspaceId, agentId = AgentKind.CLAUDE.id, agentSessionId = "claude-session")

            runBlocking { viewModel.preload(record) }
            assertTrue(viewModel.isAgentSelectionLocked)
            assertEquals("claude-session", viewModel.activeAgentSessionId)

            viewModel.sendMessage(agent, "follow up")
            waitUntil { agent.resumeSessionIds.size == 1 && !viewModel.isRunning }
            assertEquals("claude-session", agent.resumeSessionIds.single())
        }
    }

    @Test
    fun `a conversation run by a removed agent starts a fresh session with any agent`() {
        withViewModel { viewModel, agent, history, workspaceId ->
            val record = history.saved(workspaceId, agentId = "codex", agentSessionId = "codex-thread")

            runBlocking { viewModel.preload(record) }
            assertFalse(viewModel.isAgentSelectionLocked)
            assertNull(viewModel.activeAgentSessionId)

            viewModel.sendMessage(agent, "follow up")
            waitUntil { agent.resumeSessionIds.size == 1 && !viewModel.isRunning }
            assertNull(agent.resumeSessionIds.single())
        }
    }

    private fun AgentRunHistoryRepository.saved(workspaceId: String, agentId: String, agentSessionId: String): AgentRunRecord {
        val record = AgentRunRecord(
            workspaceId = workspaceId,
            conversationId = "conversation-$agentId",
            title = "Earlier",
            userInput = "first",
            response = "answer",
            error = null,
            agentId = agentId,
            agentSessionId = agentSessionId,
            activityLog = emptyList(),
        )
        save(record)
        return record
    }

    private fun withViewModel(block: (AgentRunViewModel, RecordingAgent, AgentRunHistoryRepository, String) -> Unit) {
        val root = Files.createTempDirectory("askimo-agent-preload")
        try {
            AskimoHome.withTestBase(root).use {
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val history = database.getAgentRunHistoryRepository()
                val workspace = database.getWorkspaceRepository().upsertByPath(root.toFile(), "test")
                val agent = RecordingAgent()
                val viewModel = AgentRunViewModel(
                    workspace = workspace,
                    skills = emptyList(),
                    historyRepo = history,
                    allAgents = listOf(agent),
                )
                try {
                    waitUntil { viewModel.isSelectedAgentReady }
                    block(viewModel, agent, history, workspace.id)
                    // Run records are saved after isRunning clears; closing the database first leaks an error.
                    waitUntil { !viewModel.isRunning && history.countAll() == 1 + agent.resumeSessionIds.size }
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
