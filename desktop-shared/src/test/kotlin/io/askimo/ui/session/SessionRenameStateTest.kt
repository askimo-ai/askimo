/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@AskimoTestHome
@OptIn(ExperimentalCoroutinesApi::class)
class SessionRenameStateTest {
    private val service = mock<ChatSessionService>()
    private val events = mutableListOf<String>()

    private fun TestScope.newState() = SessionRenameState(
        scope = this,
        sessionService = service,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        onRenamed = { events += "renamed" },
        onRenameComplete = { events += "complete" },
        onError = { events += "error:$it" },
    )

    @Test
    fun `a missing session reports an error`() = runTest {
        val state = newState()

        state.showRenameDialog("gone")
        advanceUntilIdle()

        assertFalse(state.isRenameDialogVisible)
        assertEquals(listOf("error:${LocalizationManager.getString("sessions.error.not.found")}"), events)
    }

    @Test
    fun `a successful rename refreshes while the dialog is open, closes it, then completes`() = runTest {
        whenever(service.getSessionById("s1")).thenReturn(ChatSession(id = "s1", title = "Old"))
        whenever(service.renameTitle("s1", "New")).thenReturn(true)
        lateinit var state: SessionRenameState
        state = SessionRenameState(
            scope = this,
            sessionService = service,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            onRenamed = { events += "renamed(open=${state.isRenameDialogVisible})" },
            onRenameComplete = { events += "complete(open=${state.isRenameDialogVisible})" },
            onError = { events += "error:$it" },
        )
        state.showRenameDialog("s1")
        advanceUntilIdle()
        assertTrue(state.isRenameDialogVisible)
        assertEquals("s1", state.renameSessionId)
        assertEquals("Old", state.renameCurrentTitle)

        state.executeRename("New")
        advanceUntilIdle()

        assertEquals(listOf("renamed(open=true)", "complete(open=false)"), events)
        assertNull(state.renameSessionId)
        assertEquals("", state.renameCurrentTitle)
    }

    @Test
    fun `a rename that saves nothing keeps the dialog open and reports it`() = runTest {
        whenever(service.getSessionById("s1")).thenReturn(ChatSession(id = "s1", title = "Old"))
        val state = newState()
        state.showRenameDialog("s1")
        advanceUntilIdle()

        state.executeRename("New")
        advanceUntilIdle()

        assertTrue(state.isRenameDialogVisible)
        assertEquals(listOf("error:${LocalizationManager.getString("sessions.error.rename.failed")}"), events)
    }

    @Test
    fun `renaming without an open dialog does nothing`() = runTest {
        val state = newState()

        state.executeRename("New")
        advanceUntilIdle()

        verify(service, never()).renameTitle(any(), any())
        assertTrue(events.isEmpty())
    }
}
