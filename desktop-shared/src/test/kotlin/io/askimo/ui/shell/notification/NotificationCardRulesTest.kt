/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import io.askimo.core.event.Event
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
import io.askimo.core.event.user.LlamaModelDownloadCancelledEvent
import io.askimo.core.event.user.LlamaModelDownloadCompletedEvent
import io.askimo.core.event.user.LlamaModelDownloadFailedEvent
import io.askimo.core.event.user.LlamaModelDownloadStartedEvent
import io.askimo.core.event.user.WhisperModelDownloadCompletedEvent
import io.askimo.core.event.user.WhisperModelDownloadFailedEvent
import io.askimo.core.event.user.WhisperModelDownloadStartedEvent
import io.askimo.core.rag.container.IndexingContainerType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private val failure = IllegalStateException("boom")
private val queued = IndexingQueuedEvent("c", "Docs", IndexingContainerType.PROJECT, "Notes")
private val started = IndexingStartedEvent("c", "Docs", IndexingContainerType.PROJECT)
private val completed = IndexingCompletedEvent("c", "Docs", IndexingContainerType.PROJECT, filesIndexed = 3)
private val indexFailed = IndexingFailedEvent("c", "Docs", IndexingContainerType.PROJECT, "disk full")
private val removed = FileRemovedFromIndexEvent("c", "Docs", IndexingContainerType.PROJECT, "a.md")
private val whisperStarted = WhisperModelDownloadStartedEvent("t", "Large")
private val whisperDone = WhisperModelDownloadCompletedEvent("t", "Large")
private val whisperFailed = WhisperModelDownloadFailedEvent("t", "Large", "offline")
private val binaryStarted = LlamaBinaryDownloadStartedEvent("p", "macOS")
private val binaryDone = LlamaBinaryDownloadCompletedEvent("p", "macOS")
private val binaryFailed = LlamaBinaryDownloadFailedEvent("p", "macOS", "offline")
private val modelStarted = LlamaModelDownloadStartedEvent("f", "Gemma")
private val modelDone = LlamaModelDownloadCompletedEvent("f", "Gemma")
private val modelFailed = LlamaModelDownloadFailedEvent("f", "Gemma", "offline")
private val update = UpdateAvailableEvent("1.0.0", "2.0.0", "notes", "https://example.com")
private val shellError = ShellErrorEvent(cause = failure)

private fun agentFailure(
    operation: AgentFailureOperation = AgentFailureOperation.RUN,
    authRequired: Boolean = false,
    command: String? = null,
) = AgentFailureEvent(
    agentId = "a",
    agentName = "Claude",
    operation = operation,
    errorMessage = "broke",
    isAuthenticationRequired = authRequired,
    configurationCommand = command,
)

class NotificationIconTest {
    @Test
    fun `failures and errors get the error icon`() {
        listOf(shellError, agentFailure(), agentFailure(authRequired = true), indexFailed, whisperFailed, binaryFailed, modelFailed).forEach {
            assertEquals(NotificationIcon.ERROR, notificationIconFor(it), it::class.simpleName)
        }
    }

    @Test
    fun `an update gets the update icon`() {
        assertEquals(NotificationIcon.UPDATE, notificationIconFor(update))
    }

    @Test
    fun `a queued index gets the hourglass`() {
        assertEquals(NotificationIcon.QUEUED, notificationIconFor(queued))
    }

    @Test
    fun `work that has begun gets the spinner`() {
        listOf(started, whisperStarted, binaryStarted, modelStarted).forEach {
            assertEquals(NotificationIcon.IN_PROGRESS, notificationIconFor(it), it::class.simpleName)
        }
    }

    @Test
    fun `work that has finished gets the check mark`() {
        listOf(completed, whisperDone, binaryDone, modelDone).forEach {
            assertEquals(NotificationIcon.COMPLETED, notificationIconFor(it), it::class.simpleName)
        }
    }

    @Test
    fun `a file dropped from the index gets the bin`() {
        assertEquals(NotificationIcon.REMOVED, notificationIconFor(removed))
    }

    @Test
    fun `events the card does not know get no icon`() {
        val unknown: List<Event> = listOf(
            LlamaBinaryDownloadCancelledEvent("p"),
            LlamaModelDownloadCancelledEvent("f"),
            IndexingInProgressEvent("c", "Docs", IndexingContainerType.PROJECT, 1, 2, "r"),
        )

        unknown.forEach { assertNull(notificationIconFor(it), it::class.simpleName) }
    }

    @Test
    fun `each icon is drawn with its own vector`() {
        assertSame(Icons.Outlined.ErrorOutline, NotificationIcon.ERROR.imageVector)
        assertSame(Icons.Outlined.SystemUpdate, NotificationIcon.UPDATE.imageVector)
        assertSame(Icons.Outlined.HourglassEmpty, NotificationIcon.QUEUED.imageVector)
        assertSame(Icons.Outlined.Sync, NotificationIcon.IN_PROGRESS.imageVector)
        assertSame(Icons.Outlined.CheckCircleOutline, NotificationIcon.COMPLETED.imageVector)
        assertSame(Icons.Outlined.DeleteOutline, NotificationIcon.REMOVED.imageVector)
    }

    @Test
    fun `only the in-progress icon spins`() {
        assertTrue(NotificationIcon.IN_PROGRESS.isSpinning)
        NotificationIcon.entries.filter { it != NotificationIcon.IN_PROGRESS }.forEach {
            assertFalse(it.isSpinning, it.name)
        }
    }
}

class NotificationTitleTest {
    @Test
    fun `lifecycle events have a fixed title key`() {
        val expected = mapOf<Event, String>(
            queued to "event.indexing.queued",
            started to "event.indexing.started",
            completed to "event.indexing.completed",
            indexFailed to "event.indexing.failed",
            removed to "event.file.removed",
            whisperStarted to "event.whisper_download.started",
            whisperDone to "event.whisper_download.completed",
            whisperFailed to "event.whisper_download.failed",
            binaryStarted to "event.llama_download.binary.started",
            binaryDone to "event.llama_download.binary.completed",
            binaryFailed to "event.llama_download.binary.failed",
            modelStarted to "event.llama_download.model.started",
            modelDone to "event.llama_download.model.completed",
            modelFailed to "event.llama_download.model.failed",
        )

        expected.forEach { (event, key) -> assertEquals(key, notificationTitleKey(event), event::class.simpleName) }
    }

    @Test
    fun `events that name themselves or are unknown have no fixed title key`() {
        listOf(update, shellError, agentFailure(), LlamaBinaryDownloadCancelledEvent("p")).forEach {
            assertNull(notificationTitleKey(it), it::class.simpleName)
        }
    }

    @Test
    fun `signing in beats the operation that failed`() {
        assertEquals("event.agent.authentication.required", agentFailureTitleKey(agentFailure(authRequired = true)))
        assertEquals(
            "event.agent.authentication.required",
            agentFailureTitleKey(agentFailure(operation = AgentFailureOperation.SLASH_DISCOVERY, authRequired = true)),
        )
    }

    @Test
    fun `a failed command discovery and a failed run have their own titles`() {
        assertEquals("event.agent.discovery.failed", agentFailureTitleKey(agentFailure(operation = AgentFailureOperation.SLASH_DISCOVERY)))
        assertEquals("event.agent.run.failed", agentFailureTitleKey(agentFailure(operation = AgentFailureOperation.RUN)))
    }
}

class NotificationLabelTest {
    @Test
    fun `an index event is labelled with its container`() {
        listOf(queued, started, completed, indexFailed, removed).forEach {
            assertEquals("Docs", notificationLabel(it), it::class.simpleName)
        }
    }

    @Test
    fun `a Whisper download is labelled with its tier`() {
        listOf(whisperStarted, whisperDone, whisperFailed).forEach {
            assertEquals("Large", notificationLabel(it), it::class.simpleName)
        }
    }

    @Test
    fun `a llama engine download is labelled with its platform`() {
        listOf(binaryStarted, binaryDone, binaryFailed).forEach {
            assertEquals("macOS", notificationLabel(it), it::class.simpleName)
        }
    }

    @Test
    fun `a llama model download is labelled with its model`() {
        listOf(modelStarted, modelDone, modelFailed).forEach {
            assertEquals("Gemma", notificationLabel(it), it::class.simpleName)
        }
    }

    @Test
    fun `other events have no label`() {
        val others: List<Event> = listOf(
            update,
            shellError,
            agentFailure(),
            LlamaBinaryDownloadCancelledEvent("p"),
            IndexingInProgressEvent("c", "Docs", IndexingContainerType.PROJECT, 1, 2, "r"),
        )

        others.forEach { assertNull(notificationLabel(it), it::class.simpleName) }
    }
}

class NotificationErrorDetailTest {
    @Test
    fun `a shell error offers its stack trace`() {
        assertEquals(failure.stackTraceToString(), notificationErrorDetail(shellError))
    }

    @Test
    fun `a failed index offers its error message`() {
        assertEquals("disk full", notificationErrorDetail(indexFailed))
    }

    @Test
    fun `other failures offer nothing to expand`() {
        listOf(whisperFailed, binaryFailed, modelFailed, agentFailure(), update, started).forEach {
            assertNull(notificationErrorDetail(it), it::class.simpleName)
        }
    }
}

class AgentSetupCommandTest {
    @Test
    fun `a sign-in failure with a command offers it`() {
        assertEquals("claude login", agentSetupCommand(agentFailure(authRequired = true, command = "claude login")))
    }

    @Test
    fun `a failure without a command offers nothing`() {
        assertNull(agentSetupCommand(agentFailure(authRequired = true, command = null)))
    }

    @Test
    fun `a failure that is not about signing in still offers its command`() {
        assertEquals("goose configure", agentSetupCommand(agentFailure(authRequired = false, command = "goose configure")))
    }

    @Test
    fun `other events offer nothing`() {
        assertNull(agentSetupCommand(indexFailed))
        assertNull(agentSetupCommand(update))
    }
}

class UpdateVersionLabelTest {
    @Test
    fun `the label reads from the current to the latest version`() {
        assertEquals("v1.0.0 → v2.0.0", updateVersionLabel(update))
    }
}
