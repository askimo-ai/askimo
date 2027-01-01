/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentCancelledException
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.AgentUsage
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What a finished, failed or cancelled turn leaves in the transcript and in the run history. */
class AgentRunViewModelHistoryTest {

    private class StreamCallbacks(
        val token: (String) -> Unit,
        val toolCall: (AgentToolCall) -> Unit,
        val status: (String) -> Unit,
        val thinking: (String) -> Unit,
    )

    /** Runs [script]; [cancel] releases [stopped] only when [stopsOnCancel]. */
    private class ScriptedAgent(
        override val lastExecutionUsage: AgentUsage? = null,
        override val lastExecutionSessionId: String? = null,
        private val stopsOnCancel: Boolean = true,
        private val script: ScriptedAgent.(StreamCallbacks) -> Result<String>,
    ) : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Scripted"
        override val installUrl = ""
        override val supportedModes = AgentMode.entries.toSet()
        val stopped = CountDownLatch(1)

        override fun isBinaryAvailable() = true

        override fun cancel() {
            if (stopsOnCancel) stopped.countDown()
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
        ): Result<String> = script(StreamCallbacks(onToken, onToolCall, onStatus, onThinking))
    }

    @Test
    fun `a finished turn keeps its tools, text and usage`() {
        val agent = ScriptedAgent(
            lastExecutionUsage = AgentUsage(inputTokens = 10, outputTokens = 20, totalTokens = 30, durationMs = 400),
            lastExecutionSessionId = "session-1",
        ) { stream ->
            stream.thinking("plan")
            stream.toolCall(AgentToolCall(name = "read", rawInput = "a.txt"))
            stream.status("reading")
            stream.token("Hello")
            stream.token(" world")
            Result.success("Hello world")
        }
        withViewModel(agent) { viewModel, history ->
            viewModel.sendMessage(agent, "say hello")
            waitUntil { !viewModel.isRunning && history.countAll() == 1 }

            val record = history.findByConversationId(viewModel.activeConversationId).single()
            assertEquals("say hello", record.userInput)
            assertEquals("Hello world", record.response)
            assertNull(record.error)
            assertFalse(record.isCancelled)
            assertEquals(agent.id, record.agentId)
            assertEquals("session-1", record.agentSessionId)
            assertEquals(listOf("read"), record.activityLog)
            assertEquals(listOf("tool:read:DONE", "text:Hello", "text: world"), record.contentBlocks.map(::describe))
            assertEquals(30, record.totalTokens)
            assertEquals(400L, record.durationMs)

            val reply = viewModel.messages.last()
            assertEquals("Hello world", reply.content)
            assertFalse(reply.isFailed)
            assertEquals(30, reply.totalTokens)
            assertEquals(
                listOf("ThinkingGroup", "ToolGroup", "StatusGroup", "TokenGroup"),
                viewModel.completedGroups.getValue(checkNotNull(reply.id)).map(::describe),
            )
            assertEquals("session-1", viewModel.activeAgentSessionId)
        }
    }

    @Test
    fun `a failed turn is saved with its error`() {
        val agent = ScriptedAgent { Result.failure(IllegalStateException("boom")) }
        withViewModel(agent) { viewModel, history ->
            viewModel.sendMessage(agent, "break")
            waitUntil { !viewModel.isRunning && history.countAll() == 1 }

            val record = history.findByConversationId(viewModel.activeConversationId).single()
            assertEquals("boom", record.error)
            assertEquals("", record.response)
            assertFalse(record.isCancelled)
            val reply = viewModel.messages.last()
            assertEquals("boom", reply.content)
            assertTrue(reply.isFailed)
        }
    }

    @Test
    fun `a cancelled turn is saved as cancelled, not failed`() {
        val agent = ScriptedAgent { stream ->
            stream.token("partial")
            stopped.await(5, TimeUnit.SECONDS)
            Result.failure(AgentCancelledException())
        }
        withViewModel(agent) { viewModel, history ->
            viewModel.sendMessage(agent, "long task")
            waitUntil { viewModel.timeline.any { it is TurnTimelineEntry.Token } }

            viewModel.cancelRun()
            waitUntil { !viewModel.isRunning && history.countAll() == 1 }

            val record = history.findByConversationId(viewModel.activeConversationId).single()
            assertTrue(record.isCancelled)
            assertNull(record.error)
            assertEquals("partial", record.response)
            val reply = viewModel.messages.last()
            assertTrue(reply.isCancelled)
            assertFalse(reply.isFailed)
            assertEquals("partial", reply.content)
        }
    }

    @Test
    fun `a turn that ignores cancel is finished as cancelled after the cancel timeout`() {
        val agent = ScriptedAgent(stopsOnCancel = false) { stream ->
            stream.token("partial")
            stream.toolCall(AgentToolCall(name = "edit"))
            stopped.await(10, TimeUnit.SECONDS)
            Result.success("too late")
        }
        withViewModel(agent, cancelTimeout = 100.milliseconds) { viewModel, history ->
            viewModel.sendMessage(agent, "stubborn task")
            waitUntil { viewModel.timeline.any { it is TurnTimelineEntry.Tool } }

            viewModel.cancelRun()
            waitUntil { !viewModel.isRunning && history.countAll() == 1 }

            val record = history.findByConversationId(viewModel.activeConversationId).single()
            assertTrue(record.isCancelled)
            assertNull(record.error)
            assertEquals("stubborn task", record.userInput)
            assertEquals("partial", record.response)
            assertEquals(listOf("edit"), record.activityLog)
            assertEquals(listOf("text:partial", "tool:edit:DONE"), record.contentBlocks.map(::describe))
            val reply = viewModel.messages.last()
            assertTrue(reply.isCancelled)
            assertEquals("partial", reply.content)

            agent.stopped.countDown()
            Thread.sleep(200)
            assertEquals(1, history.countAll())
        }
    }

    private fun withViewModel(
        agent: ScriptedAgent,
        cancelTimeout: Duration = AGENT_CANCEL_TIMEOUT,
        block: (AgentRunViewModel, AgentRunHistoryRepository) -> Unit,
    ) {
        val root = Files.createTempDirectory("askimo-agent-history")
        try {
            AskimoHome.withTestBase(root).use {
                val database = DatabaseManager.getInMemoryTestInstance(this)
                val history = database.getAgentRunHistoryRepository()
                val viewModel = AgentRunViewModel(
                    workspace = database.getWorkspaceRepository().upsertByPath(root.toFile(), "test"),
                    skills = emptyList(),
                    historyRepo = history,
                    allAgents = listOf(agent),
                    cancelTimeout = cancelTimeout,
                )
                try {
                    waitUntil { viewModel.isSelectedAgentReady }
                    block(viewModel, history)
                } finally {
                    agent.stopped.countDown()
                    viewModel.close()
                    database.close()
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun describe(entry: TurnTimelineEntry): String = when (entry) {
        is TurnTimelineEntry.Tool -> "tool:${entry.toolCall.toolName}:${entry.toolCall.status}"
        is TurnTimelineEntry.Token -> "text:${entry.text}"
        is TurnTimelineEntry.Thinking -> "thinking:${entry.text}"
        is TurnTimelineEntry.Status -> "status:${entry.text}"
    }

    private fun describe(group: TurnTimelineGroup): String = group::class.simpleName.orEmpty()

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Condition not met within 5 seconds")
            Thread.sleep(10)
        }
    }
}
