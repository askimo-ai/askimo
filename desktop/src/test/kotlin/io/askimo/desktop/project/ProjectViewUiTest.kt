/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.chat.service.ResourceCollectionService
import io.askimo.core.chat.service.SuggestionService
import io.askimo.core.context.AppContext
import io.askimo.core.context.AppContextParams
import io.askimo.core.context.ExecutionMode
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pins the project view (header and its menu, the embedding banner, the chats list and adding reference material)
 * through its UI, against a real database and the real event bus. No embedding model is configured, so nothing is
 * indexed; [ProjectViewActionsTest] covers the indexing decisions.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ProjectViewUiTest {
    private object NoSuggestions : SuggestionService {
        override fun suggest(input: String, sessionId: String?): String? = null
    }

    private val calls = CopyOnWriteArrayList<String>()
    private val events = CopyOnWriteArrayList<Event>()
    private val collector = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @BeforeEach
    fun setUp() {
        DatabaseManager.reset()
        DatabaseManager.initializeWithDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        AppContext.reset()
        AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams())
        startKoin {
            modules(
                module {
                    factory { (scope: CoroutineScope, projectId: String) -> ProjectViewModel(scope = scope, projectId = projectId) }
                    single { ChatDirectiveService(repository = DatabaseManager.getInstance().getChatDirectiveRepository()) }
                    single<SuggestionService> { NoSuggestions }
                    single { ResourceCollectionService() }
                },
            )
        }
        collector.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.collect { events += it }
        }
    }

    @AfterEach
    fun tearDown() {
        collector.cancel()
        stopKoin()
        AppContext.reset()
        DatabaseManager.reset()
    }

    @Test
    fun `the header shows the project, and both back controls go back`() = runComposeUiTest {
        val project = createProject()
        show(project)

        assertTrue(exists("Demo"))
        assertTrue(exists("about demo"))
        assertTrue(exists("D"))

        onNodeWithContentDescription(text("action.back")).performClick()
        onNode(hasText(text("projects.title")).and(hasClickAction())).performClick()
        waitForIdle()
        assertEquals(listOf("back", "back"), calls)
    }

    @Test
    fun `Edit in the project menu edits the project`() = runComposeUiTest {
        val project = createProject()
        show(project)

        chooseProjectMenuItem("project.edit")

        assertEquals(listOf("edit ${project.id}"), calls)
        assertFalse(exists(text("project.delete")))
    }

    @Test
    fun `Delete in the project menu asks first, and deletes only once confirmed`() = runComposeUiTest {
        val project = createProject()
        show(project)

        chooseProjectMenuItem("project.delete")
        assertTrue(exists(text("project.delete.confirm.title")))
        onNodeWithText(text("project.delete.confirm.cancel")).performClick()
        waitForIdle()
        assertFalse(exists(text("project.delete.confirm.title")))
        assertTrue(calls.isEmpty())

        chooseProjectMenuItem("project.delete")
        onNodeWithText(text("project.delete.confirm.button")).performClick()
        waitForIdle()
        assertEquals(listOf("delete ${project.id}"), calls)
        assertFalse(exists(text("project.delete.confirm.title")))
    }

    @Test
    fun `without an embedding model the banner links to the AI settings, and Re-index does nothing`() = runComposeUiTest {
        val project = createProject()
        show(project)

        assertTrue(exists(text("projects.rag.embedding.unsupported.provider")))
        onNodeWithText(text("projects.rag.embedding.switch.provider")).performClick()
        waitForIdle()
        assertEquals(listOf("ai settings"), calls)

        chooseProjectMenuItem("project.reindex")
        assertFalse(exists(text("panel.reindex.confirm.title")))
        assertTrue(events.none { it is ReIndexEvent || it is IndexingRequestedEvent })
    }

    @Test
    fun `a project without chats says so`() = runComposeUiTest {
        show(createProject())

        assertTrue(exists(text("project.no.chats")))
        assertFalse(exists(text("project.recent.chats")))
    }

    @Test
    fun `the project's chats are listed, a click resumes one, and Delete in its menu deletes it`() = runComposeUiTest {
        val project = createProject()
        createSession("s1", "First chat", project.id)
        createSession("s2", "Second chat", project.id)
        createSession("s3", "Other chat", projectId = null)
        show(project)
        waitUntil(timeoutMillis = 5_000) { exists("First chat") }

        assertTrue(exists(text("project.recent.chats")))
        assertTrue(exists("Second chat"))
        assertFalse(exists("Other chat"))

        onNodeWithText("First chat").performClick()
        waitForIdle()
        assertEquals(listOf("resume s1"), calls)

        onNodeWithText("Second chat").performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithContentDescription("More options").performClick()
        waitForIdle()
        onNodeWithText(text("action.delete")).performClick()
        waitForIdle()
        assertEquals(listOf("resume s1", "delete s2 ${project.id}"), calls)
    }

    @Test
    fun `adding reference material saves it and refreshes the project, without indexing when no embedding model is set`() = runComposeUiTest {
        withServer { url ->
            val project = createProject()
            show(project)

            onNodeWithContentDescription(text("projects.sources.add.tooltip")).performClick()
            waitForIdle()
            onNode(hasText(text("projects.sources.add.button")).and(hasClickAction())).performClick()
            waitForIdle()
            onNodeWithText(text("knowledge.source.type.url")).performClick()
            waitForIdle()
            onNode(hasSetTextAction().and(hasText(text("knowledgesource.dialog.url.label")))).performTextInput(url)
            onNodeWithText(text("knowledgesource.dialog.url.button.add")).performClick()
            waitUntil(timeoutMillis = 15_000) { !exists(text("knowledgesource.dialog.url.title")) }
            waitForIdle()
            onNodeWithText(text("projects.sources.add.dialog.button.add")).performClick()
            waitUntil(timeoutMillis = 5_000) { events.any { it is ProjectRefreshEvent } }

            val stored = DatabaseManager.getInstance().getProjectRepository().getProject(project.id)!!
            assertEquals(listOf(url), stored.knowledgeSources.map { it.resourceIdentifier })
            val refresh = events.filterIsInstance<ProjectRefreshEvent>().single()
            assertEquals(project.id, refresh.projectId)
            assertEquals("Knowledge sources added via dialog", refresh.reason)
            assertTrue(events.none { it is IndexingRequestedEvent })
            assertFalse(exists(text("projects.sources.add.dialog.title")))
        }
    }

    private fun ComposeUiTest.show(project: Project) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Box(Modifier.fillMaxSize()) {
                    projectView(
                        project = project,
                        onBack = { calls += "back" },
                        onStartChat = { projectId, _, message, _, _, _, _ -> calls += "chat $projectId $message" },
                        onResumeSession = { calls += "resume $it" },
                        onDeleteSession = { sessionId, projectId -> calls += "delete $sessionId $projectId" },
                        onRenameSession = { sessionId, _ -> calls += "rename $sessionId" },
                        onExportSession = { calls += "export $it" },
                        onEditProject = { calls += "edit $it" },
                        onDeleteProject = { calls += "delete $it" },
                        onNavigateToMcpSettings = { calls += "mcp settings" },
                        onNavigateToAiProviderSettings = { calls += "ai settings" },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.chooseProjectMenuItem(key: String) {
        onNodeWithContentDescription(text("project.menu.tooltip")).performClick()
        waitForIdle()
        onNodeWithText(text(key)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun createProject(): Project = DatabaseManager.getInstance().getProjectRepository().createProject(
        Project(id = "", name = "Demo", description = "about demo", knowledgeSources = emptyList()),
    )

    private fun createSession(id: String, title: String, projectId: String?) {
        DatabaseManager.getInstance().getChatSessionRepository().createSession(ChatSession(id = id, title = title, projectId = projectId))
    }

    private inline fun withServer(block: (url: String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        server.createContext("/doc") { exchange ->
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            block("http://localhost:${server.address.port}/doc")
        } finally {
            server.stop(0)
        }
    }
}
