/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.db.Pageable
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.BookmarkToggledEvent
import io.askimo.core.event.internal.SessionCreatedEvent
import io.askimo.core.event.internal.SessionTitleUpdatedEvent
import io.askimo.core.event.internal.SessionsRefreshEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.milliseconds

/** Characterizes [SessionsViewModel] end to end, including the members it forwards to its helpers. */
@AskimoTestHome
@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModelTest {
    private val service = mock<ChatSessionService>()
    private val sessionManager = mock<SessionManager>()
    private val viewModelScopes = mutableListOf<CoroutineScope>()

    @AfterEach
    fun tearDown() {
        viewModelScopes.forEach { it.cancel() }
    }

    private fun page(vararg sessions: ChatSession, current: Int = 1, total: Int = 1) = Pageable(sessions.toList(), current, total, sessions.size, 10)

    private fun TestScope.newViewModel(onCreateNewSession: () -> String = { "new" }, onRenameComplete: () -> Unit = {}): SessionsViewModel {
        whenever(service.getSessionsPagedWithoutProject(any(), any(), any())).thenReturn(page())
        whenever(service.searchSessionsWithoutProject(any(), any(), any(), any())).thenReturn(page())
        // Not backgroundScope: advanceUntilIdle() does not run background work.
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(dispatcher + Job()).also { viewModelScopes += it }
        val viewModel = SessionsViewModel(
            scope = scope,
            sessionService = service,
            sessionManager = sessionManager,
            onCreateNewSession = onCreateNewSession,
            onRenameComplete = onRenameComplete,
            ioDispatcher = dispatcher,
        )
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `startup loads the first page, the sidebar and starred sessions`() = runTest {
        val recent = ChatSession(id = "r1", title = "Recent")
        val starred = ChatSession(id = "s1", title = "Starred", isStarred = true)
        whenever(service.getSessionsWithoutProject(SessionsViewModel.MAX_SIDEBAR_SESSIONS)).thenReturn(listOf(recent))
        whenever(service.countSessionsWithoutProject()).thenReturn(7)
        whenever(service.getStarredSessions()).thenReturn(listOf(starred))

        val viewModel = newViewModel()

        assertEquals(listOf(recent), viewModel.recentSessions)
        assertEquals(7, viewModel.totalSessionCount)
        assertEquals(listOf(starred), viewModel.starredSessions)
        assertEquals(page(), viewModel.pagedSessions)
        assertFalse(viewModel.isLoading)
        assertNull(viewModel.errorMessage)
    }

    @Test
    fun `search waits for typing to pause and only runs the last query`() = runTest {
        val viewModel = newViewModel()

        viewModel.updateSearch("a")
        advanceTimeBy(100.milliseconds)
        viewModel.updateSearch("ab")
        advanceUntilIdle()

        verify(service, never()).searchSessionsWithoutProject(eq("a"), any(), any(), any())
        verify(service).searchSessionsWithoutProject(eq("ab"), eq(1), eq(10), any())
        assertEquals("ab", viewModel.searchQuery)
    }

    @Test
    fun `next and previous page respect the page bounds`() = runTest {
        val viewModel = newViewModel()
        whenever(service.getSessionsPagedWithoutProject(any(), any(), any())).thenReturn(page(current = 1, total = 2))
        viewModel.refresh()
        advanceUntilIdle()

        viewModel.previousPage()
        viewModel.nextPage()
        advanceUntilIdle()

        verify(service, never()).getSessionsPagedWithoutProject(eq(0), any(), any())
        verify(service).getSessionsPagedWithoutProject(eq(2), eq(10), any())
    }

    @Test
    fun `bulk delete removes the selection and leaves selection mode`() = runTest {
        val viewModel = newViewModel()
        viewModel.toggleSelectionMode()
        viewModel.toggleSessionSelected("a")
        viewModel.toggleSessionSelected("b")

        viewModel.bulkDeleteSelected()
        advanceUntilIdle()

        verify(service).deleteSessions(listOf("a", "b"))
        assertFalse(viewModel.isSelectionMode)
        assertTrue(viewModel.selectedSessionIds.isEmpty())
    }

    @Test
    fun `deleting the last active session starts a new one`() = runTest {
        whenever(service.deleteSession("s1")).thenReturn(true)
        var created = 0
        val viewModel = newViewModel(onCreateNewSession = {
            created++
            "fresh"
        })

        viewModel.deleteSessionWithCleanup("s1")
        advanceUntilIdle()

        verify(sessionManager).closeSession("s1")
        assertEquals(1, created)
        verify(sessionManager).switchToSession("fresh")
    }

    @Test
    fun `a title change updates the sidebar without reloading it`() = runTest {
        whenever(service.getSessionsWithoutProject(any(), any())).thenReturn(listOf(ChatSession(id = "s1", title = "Old")))
        val viewModel = newViewModel()

        EventBus.emit(SessionTitleUpdatedEvent(sessionId = "s1", newTitle = "New"))
        advanceUntilIdle()

        assertEquals("New", viewModel.recentSessions.single().title)
        verify(service, times(1)).getSessionsWithoutProject(any(), any())
    }

    @Test
    fun `bookmark toggles adjust the badge count and drop it at zero`() = runTest {
        val viewModel = newViewModel()

        EventBus.emit(BookmarkToggledEvent(sessionId = "s1", delta = 1))
        advanceUntilIdle()
        assertEquals(mapOf("s1" to 1), viewModel.bookmarkCountsBySession)

        EventBus.emit(BookmarkToggledEvent(sessionId = "s1", delta = -1))
        advanceUntilIdle()
        assertEquals(emptyMap<String, Int>(), viewModel.bookmarkCountsBySession)

        EventBus.emit(BookmarkToggledEvent(sessionId = "s1", delta = -2))
        advanceUntilIdle()
        assertEquals(emptyMap<String, Int>(), viewModel.bookmarkCountsBySession)
    }

    @Test
    fun `title changes update matching paged and recent sessions without a reload`() = runTest {
        val old = ChatSession(id = "s1", title = "Old")
        val other = ChatSession(id = "s2", title = "Other")
        whenever(service.getSessionsWithoutProject(any(), any())).thenReturn(listOf(old, other))
        val viewModel = newViewModel()
        whenever(service.getSessionsPagedWithoutProject(any(), any(), any())).thenReturn(page(old, other))
        viewModel.refresh()
        advanceUntilIdle()
        EventBus.emit(SessionTitleUpdatedEvent(sessionId = "s1", newTitle = "New"))
        advanceUntilIdle()

        assertEquals(listOf("New", "Other"), viewModel.recentSessions.map { it.title })
        assertEquals(listOf("New", "Other"), viewModel.pagedSessions!!.items.map { it.title })
        verify(service, times(2)).getSessionsWithoutProject(any(), any())
        verify(service, times(2)).getSessionsPagedWithoutProject(any(), any(), any())
    }

    @Test
    fun `creation refreshes only unprojected sessions while refresh updates recent and starred`() = runTest {
        newViewModel()
        EventBus.emit(SessionCreatedEvent("in-project", "p"))
        advanceUntilIdle()
        verify(service, times(1)).getSessionsWithoutProject(any(), any())
        EventBus.emit(SessionCreatedEvent("unprojected", null))
        advanceUntilIdle()
        verify(service, times(2)).getSessionsWithoutProject(any(), any())
        verify(service, times(1)).getStarredSessions()
        EventBus.emit(SessionsRefreshEvent("test"))
        advanceUntilIdle()
        verify(service, times(3)).getSessionsWithoutProject(any(), any())
        verify(service, times(2)).getStarredSessions()
    }

    @Test
    fun `forwarded label, rename and export members reach their helpers`() = runTest {
        val urgent = Label(id = "l1", name = "Urgent", color = "#FF0000")
        val session = ChatSession(id = "s1", title = "Plan")
        whenever(service.getSessionsWithoutProject(any(), any())).thenReturn(listOf(session))
        whenever(service.listLabels()).thenReturn(listOf(urgent))
        whenever(service.getSessionById("s1")).thenReturn(session)
        whenever(service.renameTitle("s1", "Renamed")).thenReturn(true)
        var renameCompleted = 0
        val viewModel = newViewModel(onRenameComplete = { renameCompleted++ })

        assertEquals(listOf(urgent), viewModel.allLabels)
        viewModel.toggleSessionLabel("s1", "l1")
        assertEquals(listOf(urgent), viewModel.labelsBySessionId["s1"])
        viewModel.toggleLabelFilter("l1")
        assertEquals(listOf(session), viewModel.sidebarVisibleSessions)

        viewModel.rename.showRenameDialog("s1")
        advanceUntilIdle()
        assertTrue(viewModel.isRenameDialogVisible)
        assertEquals("Plan", viewModel.renameCurrentTitle)
        viewModel.rename.executeRename("Renamed")
        advanceUntilIdle()
        assertFalse(viewModel.isRenameDialogVisible)
        assertEquals(1, renameCompleted)

        viewModel.export.exportSession("missing")
        advanceUntilIdle()
        assertEquals(LocalizationManager.getString("sessions.error.not.found"), viewModel.errorMessage)
        assertFalse(viewModel.isExportDialogVisible)
    }
}
