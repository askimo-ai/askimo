/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.AgentFailureOperation
import io.askimo.core.event.user.FileRemovedFromIndexEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingInProgressEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadCancelledEvent
import io.askimo.core.event.user.LlamaBinaryDownloadCompletedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadFailedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadStartedEvent
import io.askimo.core.event.user.LlamaModelDownloadCompletedEvent
import io.askimo.core.event.user.LlamaModelDownloadFailedEvent
import io.askimo.core.event.user.LlamaModelDownloadStartedEvent
import io.askimo.core.event.user.WhisperModelDownloadCompletedEvent
import io.askimo.core.event.user.WhisperModelDownloadFailedEvent
import io.askimo.core.event.user.WhisperModelDownloadStartedEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.util.TimeUtil.formatInstantDisplay
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAskimoWindowId
import kotlinx.coroutines.flow.filterIsInstance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pins [notificationEventCard] through its UI: the title, label and details each kind of event gets, the
 * expandable error details, the agent sign-in button and the update actions.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class NotificationEventCardUiTest {
    private val failure = IllegalStateException("boom")

    private class Card(val log: MutableList<String> = mutableListOf())

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun ComposeUiTest.show(
        event: Event,
        windowId: AskimoWindowId = AskimoWindowId.Main,
        runCodes: MutableList<RunCodeEvent> = CopyOnWriteArrayList(),
    ): Card {
        val card = Card()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                LaunchedEffect(Unit) {
                    EventBus.internalEvents.filterIsInstance<RunCodeEvent>().collect { runCodes += it }
                }
                CompositionLocalProvider(LocalAskimoWindowId provides windowId) {
                    notificationEventCard(
                        event = event,
                        onShowUpdateDetails = { card.log += "details" },
                        onDismissPopup = { card.log += "dismiss" },
                        onRemoveEvent = { card.log += "remove" },
                    )
                }
            }
        }
        waitForIdle()
        return card
    }

    private fun ComposeUiTest.assertShown(text: String) = onNodeWithText(text).assertExists()

    private fun ComposeUiTest.assertHidden(text: String) = onNodeWithText(text).assertDoesNotExist()

    private fun ComposeUiTest.click(text: String) {
        onNodeWithText(text).performClick()
        waitForIdle()
    }

    private fun each(cases: List<Event>, check: ComposeUiTest.(Event) -> Unit) {
        cases.forEach { event -> runComposeUiTest { check(event) } }
    }

    private val queued = IndexingQueuedEvent("c1", "Docs", IndexingContainerType.PROJECT, "Notes")
    private val started = IndexingStartedEvent("c1", "Docs", IndexingContainerType.PROJECT)
    private val completed = IndexingCompletedEvent("c1", "Docs", IndexingContainerType.PROJECT, filesIndexed = 7)
    private val indexFailed = IndexingFailedEvent("c1", "Docs", IndexingContainerType.PROJECT, "disk full")
    private val removed = FileRemovedFromIndexEvent("c1", "Docs", IndexingContainerType.PROJECT, "a.md")
    private val whisperStarted = WhisperModelDownloadStartedEvent("large", "Whisper Large")
    private val whisperDone = WhisperModelDownloadCompletedEvent("large", "Whisper Large")
    private val whisperFailed = WhisperModelDownloadFailedEvent("large", "Whisper Large", "offline")
    private val binaryStarted = LlamaBinaryDownloadStartedEvent("mac", "macOS arm64")
    private val binaryDone = LlamaBinaryDownloadCompletedEvent("mac", "macOS arm64")
    private val binaryFailed = LlamaBinaryDownloadFailedEvent("mac", "macOS arm64", "offline")
    private val modelStarted = LlamaModelDownloadStartedEvent("m.gguf", "Gemma 4B")
    private val modelDone = LlamaModelDownloadCompletedEvent("m.gguf", "Gemma 4B")
    private val modelFailed = LlamaModelDownloadFailedEvent("m.gguf", "Gemma 4B", "offline")
    private val update = UpdateAvailableEvent("1.0.0", "2.0.0", "line one\nline two", "not a valid uri")

    private fun agentFailure(
        operation: AgentFailureOperation = AgentFailureOperation.RUN,
        authRequired: Boolean = false,
        hint: String? = null,
        command: String? = null,
    ) = AgentFailureEvent(
        agentId = "a1",
        agentName = "Claude",
        operation = operation,
        errorMessage = "it broke",
        isAuthenticationRequired = authRequired,
        configurationHint = hint,
        configurationCommand = command,
    )

    @Test
    fun `every kind of event has its own title`() {
        val titles = listOf(
            update to text("event.update.available"),
            ShellErrorEvent(cause = failure) to text("event.shell.error"),
            ShellErrorEvent(cause = failure, title = "Custom title") to "Custom title",
            agentFailure(authRequired = true) to text("event.agent.authentication.required", "Claude"),
            agentFailure(operation = AgentFailureOperation.SLASH_DISCOVERY) to text("event.agent.discovery.failed", "Claude"),
            agentFailure() to text("event.agent.run.failed", "Claude"),
            agentFailure(operation = AgentFailureOperation.SLASH_DISCOVERY, authRequired = true) to text("event.agent.authentication.required", "Claude"),
            queued to text("event.indexing.queued"),
            started to text("event.indexing.started"),
            completed to text("event.indexing.completed"),
            indexFailed to text("event.indexing.failed"),
            removed to text("event.file.removed"),
            whisperStarted to text("event.whisper_download.started"),
            whisperDone to text("event.whisper_download.completed"),
            whisperFailed to text("event.whisper_download.failed"),
            binaryStarted to text("event.llama_download.binary.started"),
            binaryDone to text("event.llama_download.binary.completed"),
            binaryFailed to text("event.llama_download.binary.failed"),
            modelStarted to text("event.llama_download.model.started"),
            modelDone to text("event.llama_download.model.completed"),
            modelFailed to text("event.llama_download.model.failed"),
            LlamaBinaryDownloadCancelledEvent("mac") to "LlamaBinaryDownloadCancelledEvent",
        )

        titles.forEach { (event, title) ->
            runComposeUiTest {
                show(event)

                assertShown(title)
            }
        }
    }

    @Test
    fun `an event is labelled with the container, tier, platform or model it concerns`() {
        val labels = listOf(
            queued to "Docs",
            started to "Docs",
            completed to "Docs",
            indexFailed to "Docs",
            removed to "Docs",
            whisperStarted to "Whisper Large",
            whisperDone to "Whisper Large",
            whisperFailed to "Whisper Large",
            binaryStarted to "macOS arm64",
            binaryDone to "macOS arm64",
            binaryFailed to "macOS arm64",
            modelStarted to "Gemma 4B",
            modelDone to "Gemma 4B",
            modelFailed to "Gemma 4B",
        )

        labels.forEach { (event, label) ->
            runComposeUiTest {
                show(event)

                assertShown(label)
            }
        }
    }

    @Test
    fun `every event carries its timestamp`() {
        each(listOf(update, queued, completed, whisperFailed, binaryStarted, modelDone, ShellErrorEvent(cause = failure))) { event ->
            show(event)

            assertShown(formatInstantDisplay(event.timestamp))
        }
    }

    @Test
    fun `an event shows its own details`() {
        each(
            listOf(
                queued,
                started,
                indexFailed,
                removed,
                whisperStarted,
                whisperDone,
                whisperFailed,
                binaryStarted,
                binaryDone,
                binaryFailed,
                modelStarted,
                modelDone,
                modelFailed,
                ShellErrorEvent(cause = failure),
                ShellErrorEvent(cause = failure, errorMessage = "custom message"),
                LlamaBinaryDownloadCancelledEvent("mac"),
            ),
        ) { event ->
            show(event)

            assertShown(event.getDetails())
        }
    }

    @Test
    fun `a finished index reports its file count in place of its details`() = runComposeUiTest {
        show(completed)

        assertShown(text("event.indexing.files_indexed", 7))
        assertHidden(completed.getDetails())
    }

    @Test
    fun `an agent failure shows the hint when signing in is needed, and the error otherwise`() {
        runComposeUiTest {
            show(agentFailure(authRequired = true, hint = "run claude login"))
            assertShown("run claude login")
            assertHidden("it broke")
        }
        runComposeUiTest {
            show(agentFailure(authRequired = true, hint = "  "))
            assertShown("it broke")
        }
        runComposeUiTest {
            show(agentFailure(hint = "run claude login"))
            assertShown("it broke")
            assertHidden("run claude login")
        }
    }

    @Test
    fun `an update shows the versions but not its details`() = runComposeUiTest {
        show(update)

        assertShown("v1.0.0 → v2.0.0")
        assertHidden(update.getDetails())
    }

    @Test
    fun `Clear removes the event and leaves the popup open`() {
        each(listOf(update, queued, ShellErrorEvent(cause = failure), agentFailure(), LlamaBinaryDownloadCancelledEvent("mac"))) { event ->
            val card = show(event)

            click(text("event.notification.clear"))

            assertEquals(listOf("remove"), card.log)
        }
    }

    @Test
    fun `a background error hides its stack trace until asked`() = runComposeUiTest {
        show(ShellErrorEvent(cause = failure))
        val trace = failure.stackTraceToString()
        assertShown(text("event.shell.error.cause.show"))
        assertHidden(trace)

        click(text("event.shell.error.cause.show"))

        assertShown(trace)
        assertShown(text("event.shell.error.cause.hide"))
        assertHidden(text("event.shell.error.cause.show"))

        click(text("event.shell.error.cause.hide"))

        assertHidden(trace)
        assertShown(text("event.shell.error.cause.show"))
    }

    @Test
    fun `a failed index hides its error until asked`() = runComposeUiTest {
        show(indexFailed)
        assertShown(text("event.shell.error.cause.show"))
        assertHidden("disk full")

        click(text("event.shell.error.cause.show"))

        assertShown("disk full")

        click(text("event.shell.error.cause.hide"))

        assertHidden("disk full")
    }

    @Test
    fun `only the two error kinds offer expandable details`() {
        each(
            listOf(
                queued,
                started,
                completed,
                removed,
                whisperFailed,
                binaryFailed,
                modelFailed,
                update,
                agentFailure(),
                LlamaBinaryDownloadCancelledEvent("mac"),
            ),
        ) {
            show(it)

            assertHidden(text("event.shell.error.cause.show"))
        }
    }

    @Test
    fun `the Set up button runs the setup command in this window and closes the popup`() = runComposeUiTest {
        val runCodes = CopyOnWriteArrayList<RunCodeEvent>()
        val card = show(
            agentFailure(authRequired = true, command = "claude auth login"),
            windowId = AskimoWindowId.Agent("agent-7"),
            runCodes = runCodes,
        )

        click(text("agents.setup.action", "Claude"))
        waitUntil(timeoutMillis = 5_000) { runCodes.isNotEmpty() }

        assertEquals(listOf("dismiss"), card.log)
        assertEquals(1, runCodes.size)
        assertEquals("a1", runCodes.single().setupAgentId)
        assertEquals("claude auth login", runCodes.single().code)
        assertEquals("bash", runCodes.single().language)
        assertEquals(true, runCodes.single().canExecute)
        assertEquals("agent-7", runCodes.single().windowId)
        assertEquals(text("agents.setup.terminal.title", "Claude"), runCodes.single().terminalTitle)
    }

    @Test
    fun `the Set up button is offered for any failure of an agent with a setup command`() = runComposeUiTest {
        show(agentFailure(authRequired = false, command = "goose configure"))

        assertShown(text("agents.setup.action", "Claude"))
    }

    @Test
    fun `the Set up button needs a setup command`() {
        each(
            listOf(
                agentFailure(authRequired = true, command = null),
                agentFailure(),
                indexFailed,
            ),
        ) {
            show(it)

            assertHidden(text("agents.setup.action", "Claude"))
        }
    }

    @Test
    fun `the update offers release notes and a download`() = runComposeUiTest {
        show(update)

        assertShown(text("event.details.action"))
        assertShown(text("event.update.download"))
    }

    @Test
    fun `Release Notes opens the details and then closes the popup`() = runComposeUiTest {
        val card = show(update)

        click(text("event.details.action"))

        assertEquals(listOf("details", "dismiss"), card.log)
    }

    @Test
    fun `Download removes the update and closes the popup even when the browser cannot open`() = runComposeUiTest {
        val card = show(update)

        click(text("event.update.download"))

        assertEquals(listOf("remove", "dismiss"), card.log)
    }

    @Test
    fun `other events do not offer the update actions`() {
        each(listOf(queued, ShellErrorEvent(cause = failure), agentFailure(authRequired = true, command = "x"))) {
            show(it)

            assertHidden(text("event.details.action"))
            assertHidden(text("event.update.download"))
        }
    }

    @Test
    fun `an event nobody renders still gets a title and details`() = runComposeUiTest {
        val unrendered = IndexingInProgressEvent(
            containerId = "c1",
            containerName = "Docs",
            containerType = IndexingContainerType.PROJECT,
            filesIndexed = 1,
            totalFiles = 2,
            resourceId = "r1",
        )

        show(unrendered)

        assertShown("IndexingInProgressEvent")
        assertShown(unrendered.getDetails())
        assertHidden("Docs")
    }
}
