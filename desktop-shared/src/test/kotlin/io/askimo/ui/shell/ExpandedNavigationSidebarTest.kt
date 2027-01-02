/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.session.SessionManager
import io.askimo.ui.session.SessionsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

@AskimoTestHome
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ExpandedNavigationSidebarTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `search selection and pinned navigation retain their behavior`() {
        val scope = CoroutineScope(StandardTestDispatcher() + Job())
        val viewModel = SessionsViewModel(scope, mock<ChatSessionService>(), mock<SessionManager>(), onCreateNewSession = { "new" })
        val resumed = mutableListOf<String>()
        try {
            runComposeUiTest {
                var sessionsExpanded by mutableStateOf(true)
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        Box(Modifier.width(320.dp).height(800.dp)) {
                            navigationSidebar(
                                isExpanded = true,
                                width = 320.dp,
                                navItems = emptyList(),
                                isSessionsExpanded = sessionsExpanded,
                                projectsState = object : ProjectsSidebarState {
                                    override val projects = emptyList<Project>()
                                },
                                pinnedState = object : PinnedSidebarState {
                                    override val starredSessions = listOf(ChatSession(id = "pinned", title = "Pinned conversation", isStarred = true))
                                },
                                sessionsViewModel = viewModel,
                                currentSessionId = null,
                                onToggleExpand = {},
                                onNewChat = {},
                                onToggleSessions = { sessionsExpanded = !sessionsExpanded },
                                onNavigateToSessions = {},
                                onResumeSession = { resumed += it },
                                onDeleteSession = {},
                                onStarSession = { _, _ -> },
                                onRenameSession = { _, _ -> },
                                onExportSession = {},
                                showMoveToProject = false,
                                userProfileContent = {},
                            )
                        }
                    }
                }

                onNodeWithText("Pinned conversation").performClick()
                waitForIdle()
                assertEquals(listOf("pinned"), resumed)

                onNodeWithContentDescription(text("sidebar.sessions.search.tooltip")).performClick()
                onNodeWithText(text("sidebar.sessions.search.placeholder")).performTextInput("query")
                assertEquals("query", viewModel.sidebarSearchQuery)
                onNodeWithText(text("chat.sessions").uppercase()).performClick()
                onNodeWithText(text("sidebar.sessions.search.placeholder")).assertDoesNotExist()
                assertEquals("query", viewModel.sidebarSearchQuery)
                onNodeWithText(text("chat.sessions").uppercase()).performClick()
                onNodeWithContentDescription(text("sidebar.sessions.search.tooltip")).performClick()
                assertEquals("", viewModel.sidebarSearchQuery)
                onNodeWithContentDescription(text("sidebar.sessions.search.tooltip")).performClick()
                onNodeWithText(text("sidebar.sessions.search.placeholder")).performTextInput("another query")
                onNodeWithContentDescription(text("action.cancel")).performClick()
                assertEquals("", viewModel.sidebarSearchQuery)
                onNodeWithText(text("sidebar.sessions.search.placeholder")).assertDoesNotExist()

                onNodeWithContentDescription(text("sidebar.sessions.organize.tooltip")).performClick()
                onNodeWithText(text("sidebar.sessions.select")).performClick()
                assertTrue(viewModel.isSelectionMode)
                onNodeWithContentDescription(text("sidebar.sessions.selectAll")).assertExists()
            }
        } finally {
            scope.cancel()
        }
    }
}
