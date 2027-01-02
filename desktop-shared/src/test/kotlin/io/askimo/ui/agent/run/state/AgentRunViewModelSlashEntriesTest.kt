/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentCancelledException
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentReadiness
import io.askimo.core.agent.AgentRunCancellation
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
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How the view model wires slash discovery to agent selection and readiness; the discovery rules are in [AgentSlashEntriesStateTest]. */
class AgentRunViewModelSlashEntriesTest {

    private class DiscoveringAgent(
        override val kind: AgentKind = AgentKind.CLAUDE,
        private val configured: Boolean = true,
        private val discover: (call: Int) -> Result<List<AgentSlashEntry>> = { Result.success(listOf(slashEntry("review"))) },
        private val runEntered: CountDownLatch? = null,
        private val releaseRun: CountDownLatch? = null,
    ) : ExternalAgent {
        override val name = kind.name
        override val installUrl = ""
        override val supportedModes = AgentMode.entries.toSet()
        val discoveries = AtomicInteger()
        val discoveredSkillCounts = CopyOnWriteArrayList<Int>()
        private val operationLock = ReentrantLock(true)

        override fun isBinaryAvailable() = true

        override fun isConfigured() = configured

        override fun discoverSlashEntries(workDir: File, askimoSkills: List<SkillDefinition>): Result<List<AgentSlashEntry>> = operationLock.withLock {
            discoveredSkillCounts += askimoSkills.size
            discover(discoveries.incrementAndGet())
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
        ): Result<String> = operationLock.withLock {
            if (options.cancellation.isCancelled) {
                Result.failure(AgentCancelledException())
            } else {
                runEntered?.countDown()
                releaseRun?.let { check(it.await(5, TimeUnit.SECONDS)) }
                Result.success("")
            }
        }

        override fun cancel(cancellation: AgentRunCancellation) {
            cancellation.cancel()
        }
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

    @Test
    fun `changed skills defer rediscovery until the active agent run ends`() {
        val runEntered = CountDownLatch(1)
        val releaseRun = CountDownLatch(1)
        val agent = DiscoveringAgent(
            discover = { call -> Result.success(listOf(slashEntry("command-$call"))) },
            runEntered = runEntered,
            releaseRun = releaseRun,
        )
        withViewModel(listOf(agent)) { viewModel ->
            waitUntil { agent.discoveries.get() == 1 && !viewModel.isLoadingSlashEntries }

            viewModel.sendMessage(agent, "hold the run")
            assertTrue(runEntered.await(5, TimeUnit.SECONDS))
            viewModel.updateSkills(listOf(skill("updated")))

            assertEquals(1, agent.discoveries.get())

            releaseRun.countDown()
            waitUntil { agent.discoveries.get() == 2 && !viewModel.isLoadingSlashEntries }
            assertEquals(1, agent.discoveredSkillCounts.last())
        }
    }

    @Test
    fun `discovery in another workspace waits for the shared agent run and keeps entries isolated`() {
        val runEntered = CountDownLatch(1)
        val releaseRun = CountDownLatch(1)
        val agent = DiscoveringAgent(
            discover = { call -> Result.success(listOf(slashEntry("command-$call"))) },
            runEntered = runEntered,
            releaseRun = releaseRun,
        )
        try {
            withViewModels(listOf(agent)) { (firstWorkspace, secondWorkspace) ->
                waitUntil {
                    listOf(firstWorkspace, secondWorkspace).all {
                        it.slashEntries.isNotEmpty() && !it.isLoadingSlashEntries
                    }
                }

                @Test
                fun `canceling a queued workspace turn does not cancel the active workspace`() {
                    val runEntered = CountDownLatch(1)
                    val releaseRun = CountDownLatch(1)
                    val agent = DiscoveringAgent(runEntered = runEntered, releaseRun = releaseRun)
                    try {
                        withViewModels(listOf(agent)) { (activeWorkspace, queuedWorkspace) ->
                            waitUntil { activeWorkspace.slashEntries.isNotEmpty() && queuedWorkspace.slashEntries.isNotEmpty() }

                            activeWorkspace.sendMessage(agent, "active")
                            assertTrue(runEntered.await(5, TimeUnit.SECONDS))

                            queuedWorkspace.sendMessage(agent, "queued")
                            waitUntil { queuedWorkspace.isRunning }
                            queuedWorkspace.cancelRun()

                            releaseRun.countDown()
                            waitUntil { !activeWorkspace.isRunning && !queuedWorkspace.isRunning }

                            assertTrue(queuedWorkspace.messages.lastOrNull()?.isCancelled == true)
                            assertFalse(activeWorkspace.messages.lastOrNull()?.isCancelled == true)
                        }
                    } finally {
                        releaseRun.countDown()
                    }
                }
                val firstWorkspaceEntries = firstWorkspace.slashEntries
                val secondWorkspaceEntries = secondWorkspace.slashEntries
                assertNotEquals(firstWorkspaceEntries, secondWorkspaceEntries)
                assertEquals(2, agent.discoveries.get())

                firstWorkspace.sendMessage(agent, "hold the run")
                assertTrue(runEntered.await(5, TimeUnit.SECONDS))
                secondWorkspace.refreshSlashEntries(force = true)
                waitUntil { secondWorkspace.isLoadingSlashEntries }
                Thread.sleep(100)
                assertEquals(2, agent.discoveries.get())

                releaseRun.countDown()
                waitUntil { agent.discoveries.get() == 3 && !secondWorkspace.isLoadingSlashEntries }

                assertEquals(firstWorkspaceEntries, firstWorkspace.slashEntries)
                assertNotEquals(secondWorkspaceEntries, secondWorkspace.slashEntries)
                assertEquals(listOf("command-3"), secondWorkspace.slashEntries.map { it.name })
            }
        } finally {
            releaseRun.countDown()
        }
    }

    @Test
    fun `changed skills rediscover after forced cancellation cleanup finishes`() {
        val runEntered = CountDownLatch(1)
        val releaseRun = CountDownLatch(1)
        val agent = DiscoveringAgent(runEntered = runEntered, releaseRun = releaseRun)
        try {
            withViewModel(listOf(agent), cancelTimeout = 100.milliseconds) { viewModel ->
                waitUntil { agent.discoveries.get() == 1 && !viewModel.isLoadingSlashEntries }

                viewModel.sendMessage(agent, "hold the run")
                assertTrue(runEntered.await(5, TimeUnit.SECONDS))
                viewModel.updateSkills(listOf(skill("updated")))
                viewModel.cancelRun()

                waitUntil { !viewModel.isRunning }
                assertEquals(1, agent.discoveries.get())

                releaseRun.countDown()
                waitUntil { agent.discoveries.get() == 2 && !viewModel.isLoadingSlashEntries }
                assertEquals(1, agent.discoveredSkillCounts.last())
            }
        } finally {
            releaseRun.countDown()
        }
    }

    private fun withViewModel(
        agents: List<DiscoveringAgent>,
        cancelTimeout: Duration = 5.seconds,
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
                    cancelTimeout = cancelTimeout,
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

    private fun withViewModels(
        agents: List<DiscoveringAgent>,
        count: Int = 2,
        block: (List<AgentRunViewModel>) -> Unit,
    ) {
        val root = Files.createTempDirectory("askimo-agent-slash-workspaces")
        try {
            AskimoHome.withTestBase(root).use {
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val viewModels = (1..count).map { index ->
                    val workspacePath = Files.createDirectory(root.resolve("workspace-$index")).toFile()
                    AgentRunViewModel(
                        workspace = database.getWorkspaceRepository().upsertByPath(workspacePath, "workspace-$index"),
                        skills = emptyList(),
                        historyRepo = database.getAgentRunHistoryRepository(),
                        allAgents = agents,
                    )
                }
                try {
                    block(viewModels)
                } finally {
                    viewModels.forEach(AgentRunViewModel::close)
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

        fun skill(name: String) = SkillDefinition(
            relativePath = "$name/skill.md",
            name = name,
            content = "Instructions for $name",
            absolutePath = Path.of("$name/skill.md"),
        )
    }
}
