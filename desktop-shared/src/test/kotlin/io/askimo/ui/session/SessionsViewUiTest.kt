/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.db.Pageable
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Instant

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class SessionsViewUiTest {
    private val service: ChatSessionService = mock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val calls = CopyOnWriteArrayList<String>()
    private fun text(key: String) = LocalizationManager.getString(key)

    @AfterEach
    fun tearDown() = scope.cancel()

    private fun ComposeUiTest.show(sessions: List<ChatSession>): SessionsViewModel {
        whenever(service.getSessionsPagedWithoutProject(any(), any(), any())).thenReturn(Pageable(sessions, 1, 1, sessions.size, 10))
        whenever(service.searchSessionsWithoutProject(any(), any(), any(), any())).thenReturn(Pageable(emptyList(), 1, 1, 0, 10))
        val viewModel = SessionsViewModel(scope, service, mock(), { "new" })
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                sessionsView(viewModel, onResumeSession = { calls += it }, onNewChat = { calls += "new" })
            }
        }
        waitUntil(timeoutMillis = 5_000) { viewModel.pagedSessions != null && !viewModel.isLoading }
        waitForIdle()
        return viewModel
    }

    @Test
    fun `search and clear switch empty states and header starts chat`() = runComposeUiTest {
        val viewModel = show(emptyList())
        onNodeWithText(text("sessions.empty")).assertExists()
        onNodeWithText(text("chat.new")).performClick()
        assertEquals(listOf("new"), calls)
        onNodeWithText(text("sessions.search.placeholder")).performTextInput("missing")
        waitUntil(timeoutMillis = 5_000) { viewModel.searchQuery == "missing" && !viewModel.isLoading }
        onNodeWithText(LocalizationManager.getString("sessions.search.empty", "missing")).assertExists()
        onNodeWithContentDescription("Clear search").performClick()
        waitUntil(timeoutMillis = 5_000) { viewModel.searchQuery.isEmpty() && !viewModel.isLoading }
        onNodeWithText(text("sessions.empty")).assertExists()
    }

    @Test
    fun `sort and row actions operate on current sessions`() = runComposeUiTest {
        val alpha = ChatSession(id = "a", title = "Alpha", createdAt = Instant.fromEpochSeconds(100), updatedAt = Instant.fromEpochSeconds(300))
        val beta = ChatSession(id = "b", title = "Beta", createdAt = Instant.fromEpochSeconds(200), updatedAt = Instant.fromEpochSeconds(100))
        show(listOf(alpha, beta))
        fun top(title: String) = onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top("Alpha") < top("Beta"))
        onNodeWithText(text("sessions.col.created")).performClick()
        assertTrue(top("Beta") < top("Alpha"))
        onNodeWithText(text("sessions.col.created")).performClick()
        assertTrue(top("Alpha") < top("Beta"))
        onNodeWithText("Alpha").performClick()
        assertEquals(listOf("a"), calls)
        onAllNodesWithContentDescription("More options").onFirst().performClick()
        onNodeWithText(text("action.delete")).performClick()
        onNodeWithText(text("session.delete.confirm.cancel")).performClick()
        verify(service, never()).deleteSession(any())
        whenever(service.deleteSession("a")).thenReturn(true)
        onAllNodesWithContentDescription("More options").onFirst().performClick()
        onNodeWithText(text("action.delete")).performClick()
        onNodeWithText(text("session.delete.confirm.button")).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { verify(service).deleteSession("a") }.isSuccess
        }
    }

    @Test
    fun `pagination navigates and page size resets to first page`() = runComposeUiTest {
        val sessions = (1..12).map { ChatSession(id = "s$it", title = "Session $it") }
        val viewModel = show(sessions.take(10))
        whenever(service.getSessionsPagedWithoutProject(any(), any(), any())).thenAnswer { invocation ->
            val page = invocation.getArgument<Int>(0)
            val size = invocation.getArgument<Int>(1)
            Pageable(sessions.drop((page - 1) * size).take(size), page, (sessions.size + size - 1) / size, sessions.size, size)
        }
        viewModel.refresh()
        waitUntil(timeoutMillis = 5_000) { viewModel.pagedSessions?.totalPages == 2 && !viewModel.isLoading }
        onNodeWithContentDescription(text("table.page.next")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { viewModel.pagedSessions?.currentPage == 2 && !viewModel.isLoading }
        assertEquals(2, viewModel.pagedSessions?.items?.size)
        onNodeWithText("10").performScrollTo().performClick()
        onNodeWithText("20").performClick()
        waitUntil(timeoutMillis = 5_000) { viewModel.pagedSessions?.pageSize == 20 && !viewModel.isLoading }
        assertEquals(1, viewModel.pagedSessions?.currentPage)
        assertEquals(12, viewModel.pagedSessions?.items?.size)
        onNodeWithContentDescription(text("table.page.next")).assertDoesNotExist()
    }
}
