/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.domain.Project
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ProjectsRefreshEvent
import io.askimo.core.event.internal.SessionsRefreshEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class SessionActionsMenuTest {
    private val calls = mutableListOf<String>()
    private fun text(key: String) = LocalizationManager.getString(key)

    @BeforeEach
    fun setup() {
        DatabaseManager.reset()
        DatabaseManager.getInstance().getChatSessionRepository().createSession(ChatSession(id = "s", title = "Session"))
    }

    @AfterEach
    fun cleanup() = DatabaseManager.reset()

    private fun ComposeUiTest.show() {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                sessionActionsMenu(
                    sessionId = "s",
                    onRenameSession = { calls += "rename $it" },
                    onExportSession = { calls += "export $it" },
                    onDeleteSession = { calls += "delete $it" },
                    onStarSession = { id, starred -> calls += "star $id $starred" },
                )
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.open() = onAllNodes(hasClickAction()).onFirst().performClick()

    @Test
    fun `menu invokes actions and deletion only after confirmation`() = runComposeUiTest {
        show()
        open()
        onNodeWithText(text("session.star")).performClick()
        assertEquals(listOf("star s true"), calls)
        open()
        onNodeWithText(text("session.unstar")).assertExists()
        onNodeWithText(text("action.rename")).performClick()
        open()
        onNodeWithText(text("session.export")).performClick()
        open()
        onNodeWithText(text("action.delete")).performClick()
        onNodeWithText(text("session.delete.confirm.cancel")).performClick()
        assertEquals(listOf("star s true", "rename s", "export s"), calls)
        open()
        onNodeWithText(text("action.delete")).performClick()
        onNodeWithText(text("session.delete.confirm.button")).performClick()
        assertEquals(listOf("star s true", "rename s", "export s", "delete s"), calls)
    }

    @Test
    fun `label toggles persist and project moves exclude the current project`() = runComposeUiTest {
        val db = DatabaseManager.getInstance()
        val labels = db.getLabelRepository()
        val projects = db.getProjectRepository()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val refreshes = CopyOnWriteArrayList<String>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<SessionsRefreshEvent>().collect { refreshes += "sessions:${it.reason}" }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<ProjectsRefreshEvent>().collect { refreshes += "projects:${it.reason}" }
        }
        try {
            labels.create(Label(id = "l", name = "Urgent", color = "#FF0000"))
            projects.createProject(Project(id = "p1", name = "Current", description = "", knowledgeSources = emptyList()))
            projects.createProject(Project(id = "p2", name = "Destination", description = "", knowledgeSources = emptyList()))
            db.getChatSessionRepository().updateSessionProject("s", "p1")
            show()
            open()
            onNodeWithText(text("session.labels")).performClick()
            onNodeWithText("Urgent").performClick()
            assertEquals(listOf("l"), labels.labelsForSession("s").map { it.id })
            onNodeWithText("Urgent").performClick()
            assertEquals(emptyList<String>(), labels.labelsForSession("s").map { it.id })
            onNodeWithText(text("session.labels")).performClick()
            onNodeWithText(text("session.move.to.project")).performClick()
            onNodeWithText("Current").assertDoesNotExist()
            onNodeWithText("Destination").performClick()
            assertEquals("p2", db.getChatSessionRepository().getSession("s")?.projectId)
            waitUntil(timeoutMillis = 5_000) { refreshes.count { it.contains("labels changed") } == 2 && refreshes.count { it.contains("moved to project p2") } == 2 }
        } finally {
            scope.cancel()
        }
    }
}
