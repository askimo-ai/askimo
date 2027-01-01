/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentSlashEntry
import io.askimo.core.agent.AgentSlashSource
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** How the view model wires slash discovery to agent selection and readiness; the discovery rules are in [AgentSlashEntriesStateTest]. */
class AgentRunViewModelSlashEntriesTest {

    private class DiscoveringAgent(
        override val kind: AgentKind = AgentKind.CLAUDE,
        private val configured: Boolean = true,
        private val discover: (call: Int) -> Result<List<AgentSlashEntry>> = { Result.success(listOf(slashEntry("review"))) },
    ) : ExternalAgent {
        override val name = kind.name
        override val installUrl = ""
        override val supportedModes = AgentMode.entries.toSet()
        val discoveries = AtomicInteger()

        override fun isBinaryAvailable() = true

        override fun isConfigured() = configured

        override fun discoverSlashEntries(workDir: File, askimoSkills: List<SkillDefinition>): Result<List<AgentSlashEntry>> = discover(discoveries.incrementAndGet())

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

    @Test
    fun `an agent that needs setup is not asked for entries`() {
        val agent = DiscoveringAgent(configured = false)
        withViewModel(listOf(agent)) { viewModel ->
            viewModel.selectAgent(agent.id)
            waitUntil { viewModel.agentStateMap[agent.id] == AgentReadiness.NEEDS_SETUP }

            viewModel.refreshSlashEntries(force = true)

            assertTrue(viewModel.slashEntries.isEmpty())
            assertFalse(viewModel.isLoadingSlashEntries)
            assertNull(viewModel.slashDiscoveryError)
            assertEquals(0, agent.discoveries.get())
        }
    }

    @Test
    fun `switching agents drops the previous agent's entries`() {
        val claude = DiscoveringAgent(discover = { Result.success(listOf(slashEntry("claude-command"))) })
        val copilot = DiscoveringAgent(kind = AgentKind.COPILOT, discover = { Result.success(listOf(slashEntry("copilot-command"))) })
        withViewModel(listOf(claude, copilot)) { viewModel ->
            waitUntil { viewModel.slashEntries.map { it.name } == listOf("claude-command") }

            viewModel.selectAgent(copilot.id)

            assertTrue(viewModel.slashEntries.isEmpty())
            waitUntil { viewModel.slashEntries.map { it.name } == listOf("copilot-command") && !viewModel.isLoadingSlashEntries }
        }
    }

    @Test
    fun `a discovery still running when a newer one finishes never replaces its entries`() {
        val releaseFirst = CountDownLatch(1)
        val firstReturned = CountDownLatch(1)
        val agent = DiscoveringAgent(
            discover = { call ->
                if (call == 1) {
                    releaseFirst.await(5, TimeUnit.SECONDS)
                    firstReturned.countDown()
                    Result.success(listOf(slashEntry("old")))
                } else {
                    Result.success(listOf(slashEntry("new")))
                }
            },
        )
        withViewModel(listOf(agent)) { viewModel ->
            waitUntil { agent.discoveries.get() == 1 }

            viewModel.refreshSlashEntries(force = true)
            waitUntil { viewModel.slashEntries.map { it.name } == listOf("new") && !viewModel.isLoadingSlashEntries }

            releaseFirst.countDown()
            assertTrue(firstReturned.await(5, TimeUnit.SECONDS))
            Thread.sleep(200)
            assertEquals(listOf("new"), viewModel.slashEntries.map { it.name })
            assertFalse(viewModel.isLoadingSlashEntries)
        }
    }

    private fun withViewModel(
        agents: List<DiscoveringAgent>,
        block: (AgentRunViewModel) -> Unit,
    ) {
        val root = Files.createTempDirectory("askimo-agent-slash")
        try {
            AskimoHome.withTestBase(root).use {
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val viewModel = AgentRunViewModel(
                    workspace = database.getWorkspaceRepository().upsertByPath(root.toFile(), "test"),
                    skills = emptyList(),
                    historyRepo = database.getAgentRunHistoryRepository(),
                    allAgents = agents,
                )
                try {
                    block(viewModel)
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

    private companion object {
        fun slashEntry(name: String) = AgentSlashEntry(name = name, source = AgentSlashSource.COMMAND, isInvocable = true)
    }
}
