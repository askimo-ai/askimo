/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.event.system.UpdateAvailableEvent
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.AgentFailureOperation
import io.askimo.core.event.user.FileRemovedFromIndexEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.event.user.LlamaBinaryDownloadCancelledEvent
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
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.preferences.AccountPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@AskimoTestHome
class NotificationStateTest {
    @Test
    fun `indexing events replace in place and distinguish container types`() {
        val state = NotificationState()
        val project = IndexingContainerType.PROJECT
        val collection = IndexingContainerType.RESOURCE_COLLECTION
        state.onInternalEvent(IndexingQueuedEvent("id", "Docs", project, "Other"))
        state.onInternalEvent(IndexingStartedEvent("id", "Resources", collection))
        val completed = IndexingCompletedEvent("id", "Docs", project, filesIndexed = 2)
        state.onInternalEvent(completed)

        assertEquals(2, state.unreadCount)
        assertEquals(2, state.events.size)
        assertSame(completed, state.events[1].event)
        assertFalse(state.isPopupVisible)

        state.onInternalEvent(IndexingFailedEvent("id", "Docs", project, "failed"))
        assertTrue(state.isPopupVisible)
        assertEquals(2, state.unreadCount)
    }

    @Test
    fun `download lifecycle replacements and cancellations preserve unread count`() {
        val state = NotificationState()
        state.onInternalEvent(WhisperModelDownloadStartedEvent("tier", "Whisper"))
        state.onInternalEvent(LlamaBinaryDownloadStartedEvent("platform", "Engine"))
        state.onInternalEvent(LlamaModelDownloadStartedEvent("file", "Model"))
        state.onInternalEvent(WhisperModelDownloadCompletedEvent("tier", "Whisper"))
        state.onInternalEvent(LlamaModelDownloadCompletedEvent("file", "Model"))
        assertFalse(state.isPopupVisible)
        state.onInternalEvent(LlamaBinaryDownloadFailedEvent("platform", "Engine", "offline"))
        assertTrue(state.isPopupVisible)
        state.onInternalEvent(LlamaBinaryDownloadCancelledEvent("platform"))
        state.onInternalEvent(LlamaModelDownloadCancelledEvent("file"))
        assertEquals(1, state.events.size)
        assertEquals(3, state.unreadCount)
        state.removeEvent(state.events.single())
        assertEquals(2, state.unreadCount)
        state.clear()
        assertEquals(0, state.unreadCount)
    }

    @Test
    fun `whisper and model failures replace their in-progress cards and open popup`() {
        val lifecycles = listOf(
            WhisperModelDownloadStartedEvent("tier", "Whisper") to WhisperModelDownloadFailedEvent("tier", "Whisper", "offline"),
            LlamaModelDownloadStartedEvent("file", "Model") to LlamaModelDownloadFailedEvent("file", "Model", "offline"),
        )
        lifecycles.forEach { (started, failed) ->
            val state = NotificationState()
            state.onInternalEvent(started)
            state.onInternalEvent(failed)
            assertSame(failed, state.events.single().event)
            assertEquals(1, state.unreadCount)
            assertTrue(state.isPopupVisible)
        }
    }

    @Test
    fun `unique events cap the list without capping unread count`() {
        val state = NotificationState()
        val event = FileRemovedFromIndexEvent("id", "Docs", IndexingContainerType.PROJECT, "file")
        repeat(101) { state.onInternalEvent(event) }

        assertEquals(100, state.events.size)
        assertEquals(101, state.unreadCount)
        assertEquals(100, state.events.map { it.id }.toSet().size)
    }

    @Test
    fun `agent failures deduplicate and shell errors open popup`() {
        val state = NotificationState()
        val failure = AgentFailureEvent("agent", "Agent", AgentFailureOperation.RUN, "failed", false)
        state.onUserEvent(failure)
        val retry = failure.copy(errorMessage = "retry failed")
        state.onUserEvent(retry)
        assertEquals(1, state.unreadCount)
        assertSame(retry, state.events.single().event)
        assertFalse(state.isPopupVisible)

        state.onUserEvent(ShellErrorEvent(cause = IllegalStateException("error")))
        assertTrue(state.isPopupVisible)
        assertEquals(2, state.unreadCount)
    }

    @Test
    fun `update persistence depends on dismissal path`() {
        val state = NotificationState()
        val update = UpdateAvailableEvent("1", "2", "", "https://example.com")
        state.onUserEvent(update)
        assertTrue(state.isPopupVisible)
        state.closePopup()
        assertNull(AccountPreferences.device().getDismissedUpdateVersion())
        state.togglePopup()
        state.togglePopup()
        assertEquals("2", AccountPreferences.device().getDismissedUpdateVersion())
        state.onUserEvent(update)
        assertFalse(state.isPopupVisible)
        assertEquals(2, state.unreadCount)
    }
}
