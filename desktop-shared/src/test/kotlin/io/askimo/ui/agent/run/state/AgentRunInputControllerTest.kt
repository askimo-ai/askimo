/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.AgentRunOptions
import io.askimo.core.agent.AgentToolCall
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import org.junit.jupiter.api.BeforeEach
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@AskimoTestHome
class AgentRunInputControllerTest {

    private val agent = RecordingAgent()
    private lateinit var attachments: AgentAttachmentSet
    private var searches = 0
    private var activeFileResets = 0
    private var voiceCancels = 0
    private var voiceToggles = 0

    @BeforeEach
    fun setUp() {
        attachments = AgentAttachmentSet(AskimoHome.base().toFile())
    }

    @Test
    fun `sending runs the trimmed goal and clears the draft, attachments and recording`() {
        val file = AskimoHome.base().resolve("Main.kt").toFile().apply { writeText("") }
        attachments = attachments.addAll(listOf(file))
        withController { viewModel, input ->
            viewModel.draftInput = TextFieldValue("  fix it  ")

            input.sendMessage()

            assertTrue(agent.started.await(5, TimeUnit.SECONDS))
            val prompt = agent.inputs.single()
            assertTrue(prompt.startsWith("fix it\n"), prompt)
            assertTrue(prompt.contains("`Main.kt`"), "the selected attachments go with the goal: $prompt")
            assertEquals("", viewModel.draftInput.text)
            assertTrue(attachments.isEmpty)
            assertEquals(1, voiceCancels)
        }
    }

    @Test
    fun `a blank goal is not sent`() {
        withController { viewModel, input ->
            viewModel.draftInput = TextFieldValue("   ")

            input.sendMessage()

            assertFalse(input.isRunButtonEnabled)
            assertFalse(agent.started.await(200, TimeUnit.MILLISECONDS))
            assertEquals(0, voiceCancels)
        }
    }

    @Test
    fun `choosing autopilot asks first and confirming selects it`() {
        withController { viewModel, input ->
            viewModel.selectMode(AgentMode.AGENT)

            input.selectMode(AgentMode.AUTOPILOT)
            assertEquals(AutopilotConfirmReason.SELECT, input.autopilotConfirmReason)
            assertEquals(AgentMode.AGENT, viewModel.selectedMode)

            input.confirmAutopilot()

            assertNull(input.autopilotConfirmReason)
            assertEquals(AgentMode.AUTOPILOT, viewModel.selectedMode)
            assertTrue(viewModel.isAutopilotConfirmed)
        }
    }

    @Test
    fun `cancelling the autopilot question keeps the mode`() {
        withController { viewModel, input ->
            viewModel.selectMode(AgentMode.AGENT)
            input.selectMode(AgentMode.AUTOPILOT)

            input.dismissAutopilotConfirmation()

            assertNull(input.autopilotConfirmReason)
            assertEquals(AgentMode.AGENT, viewModel.selectedMode)
        }
    }

    @Test
    fun `with auto-send on a finished dictation sends the whole goal`() {
        withController { viewModel, input ->
            input.updateVoiceSettings(isEnabled = true, autoSend = true)
            viewModel.draftInput = TextFieldValue("fix")

            input.onVoiceTranscript("the bug")

            assertTrue(agent.started.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("fix the bug"), agent.inputs)
        }
    }

    @Test
    fun `without auto-send a finished dictation stays in the draft`() {
        withController { viewModel, input ->
            input.updateVoiceSettings(isEnabled = true, autoSend = false)
            viewModel.draftInput = TextFieldValue("fix")

            input.onVoiceTranscript("the bug")

            assertEquals(TextFieldValue("fix the bug", selection = TextRange(11)), viewModel.draftInput)
            assertFalse(agent.started.await(200, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun `live captions replace the previous caption after the typed text`() {
        withController { viewModel, input ->
            viewModel.draftInput = TextFieldValue("fix")

            input.onLiveTranscript("the", isRecording = true)
            assertEquals("fix the", viewModel.draftInput.text)
            input.onLiveTranscript("the bug", isRecording = true)
            assertEquals("fix the bug", viewModel.draftInput.text)
            input.onLiveTranscript("ignored", isRecording = false)
            assertEquals("fix the bug", viewModel.draftInput.text)

            input.onVoiceTranscript("the bugs")
            assertEquals("fix the bugs", viewModel.draftInput.text)

            input.onVoiceIdle()
            input.onLiveTranscript("now", isRecording = true)
            assertEquals("fix the bugs now", viewModel.draftInput.text)
        }
    }

    @Test
    fun `the attach shortcut opens the file search while idle`() {
        withController { _, input ->
            assertTrue(input.searchFiles())
            assertEquals(1, searches)
        }
    }

    @Test
    fun `the voice shortcut toggles recording only when voice input is on`() {
        withController { _, input ->
            assertFalse(input.toggleVoiceRecording())
            assertEquals(0, voiceToggles)

            input.updateVoiceSettings(isEnabled = true, autoSend = false)

            assertTrue(input.toggleVoiceRecording())
            assertEquals(1, voiceToggles)
        }
    }

    @Test
    fun `a new conversation request clears the composer once per request`() {
        val file = AskimoHome.base().resolve("Main.kt").toFile().apply { writeText("") }
        attachments = attachments.addAll(listOf(file))
        withController { viewModel, input ->
            viewModel.draftInput = TextFieldValue("draft")

            input.startNewConversation(requestKey = 1)

            assertEquals("", viewModel.draftInput.text)
            assertTrue(attachments.isEmpty)
            assertEquals(1, activeFileResets)
            assertEquals(1, voiceCancels)

            viewModel.draftInput = TextFieldValue("again")
            input.startNewConversation(requestKey = 1)
            assertEquals("again", viewModel.draftInput.text)
        }
    }

    private fun withController(block: (AgentRunViewModel, AgentRunInputController) -> Unit) {
        val database = DatabaseManager.getInMemoryTestInstance(this)
        val viewModel = AgentRunViewModel(
            workspace = database.getWorkspaceRepository().upsertByPath(AskimoHome.base().toFile(), "test"),
            skills = emptyList(),
            historyRepo = database.getAgentRunHistoryRepository(),
            allAgents = listOf(agent),
        )
        try {
            waitUntil { viewModel.isSelectedAgentReady }
            val input = AgentRunInputController(
                viewModel = { viewModel },
                attachmentContext = {
                    AgentAttachmentContext(
                        attachments = attachments,
                        onAttachmentsChange = { attachments = it },
                        onResetActiveFileSelection = { activeFileResets++ },
                        onSearchFiles = { searches++ },
                    )
                },
            )
            input.bindVoiceRecording(cancel = { voiceCancels++ }, toggle = { voiceToggles++ })
            block(viewModel, input)
        } finally {
            viewModel.close()
            database.close()
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("condition not met within 5s")
            Thread.sleep(10)
        }
    }

    private class RecordingAgent : ExternalAgent {
        override val kind = AgentKind.CLAUDE
        override val name = "Claude"
        override val installUrl = ""
        override val supportedModes = AgentMode.entries.toSet()
        val inputs = CopyOnWriteArrayList<String>()
        val started = CountDownLatch(1)

        override fun isBinaryAvailable() = true

        override fun isConfigured() = true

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
            inputs += userInput
            started.countDown()
            return Result.success("done")
        }
    }
}
