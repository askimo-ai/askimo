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
import io.askimo.core.agent.changes.service.WorkspaceChangeTracker
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class AgentRunViewModelChangeReviewTest {

    /** Writes a file, reports the tool call, and keeps the turn running until [release]. */
    private class WritingAgent : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Writing"
        override val installUrl = ""
        override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet()
        val release = CountDownLatch(1)

        override fun isBinaryAvailable(): Boolean = true

        override fun cancel() {
            release.countDown()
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
            File(checkNotNull(workDir), "src/new.txt").apply { parentFile.mkdirs() }.writeText("created")
            onToolCall(AgentToolCall(name = "create"))
            release.await(30, TimeUnit.SECONDS)
            return Result.success("done")
        }
    }

    @Test
    fun `files the agent changes are listed while the turn still runs and stay after it`() {
        val root = Files.createTempDirectory("askimo-agent-changes")
        try {
            AskimoHome.withTestBase(root.resolve("home")).use {
                val workspace = root.resolve("workspace").toFile().apply { mkdirs() }
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val agent = WritingAgent()
                val viewModel = AgentRunViewModel(
                    workspace = database.getWorkspaceRepository().upsertByPath(workspace, "test"),
                    skills = emptyList(),
                    historyRepo = database.getAgentRunHistoryRepository(),
                    allAgents = listOf(agent),
                    changeTrackerFactory = { WorkspaceChangeTracker.create(it) },
                )
                try {
                    waitUntil { viewModel.isSelectedAgentReady }
                    viewModel.sendMessage(agent, "create a file")

                    waitUntil { viewModel.changeReview.state.value.entries.isNotEmpty() }
                    assertTrue(viewModel.isRunning)
                    assertTrue(viewModel.changeReview.state.value.isTurnRunning)
                    assertEquals(listOf("src/new.txt"), viewModel.changeReview.state.value.entries.map { it.path })

                    agent.release.countDown()
                    waitUntil { !viewModel.isRunning && !viewModel.changeReview.state.value.isTurnRunning }
                    assertEquals(listOf("src/new.txt"), viewModel.changeReview.state.value.entries.map { it.path })
                    // The run record is saved after isRunning clears; closing the database first leaks an error.
                    waitUntil { database.getAgentRunHistoryRepository().countAll() == 1 }
                } finally {
                    agent.release.countDown()
                    viewModel.close()
                    database.close()
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `stop and deny during a turn stops the agent and puts its files back`() {
        val root = Files.createTempDirectory("askimo-agent-changes")
        try {
            AskimoHome.withTestBase(root.resolve("home")).use {
                val workspace = root.resolve("workspace").toFile().apply { mkdirs() }
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val agent = WritingAgent()
                val viewModel = AgentRunViewModel(
                    workspace = database.getWorkspaceRepository().upsertByPath(workspace, "test"),
                    skills = emptyList(),
                    historyRepo = database.getAgentRunHistoryRepository(),
                    allAgents = listOf(agent),
                    changeTrackerFactory = { WorkspaceChangeTracker.create(it) },
                )
                try {
                    waitUntil { viewModel.isSelectedAgentReady }
                    viewModel.sendMessage(agent, "create a file")
                    waitUntil { viewModel.changeReview.state.value.entries.isNotEmpty() }

                    viewModel.stopAndDeny(null)

                    waitUntil { !viewModel.isRunning && viewModel.changeReview.state.value.entries.isEmpty() }
                    assertEquals(0L, agent.release.count, "the agent was stopped")
                    assertFalse(File(workspace, "src/new.txt").exists())
                    waitUntil { database.getAgentRunHistoryRepository().countAll() == 1 }
                } finally {
                    agent.release.countDown()
                    viewModel.close()
                    database.close()
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Condition not met within 20 seconds")
            Thread.sleep(20)
        }
    }
}
