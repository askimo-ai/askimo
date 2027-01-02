/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.service.ProjectService
import io.askimo.core.context.AppContext
import io.askimo.core.context.AppContextParams
import io.askimo.core.context.ExecutionMode
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.openai.OpenAiSettings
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Instant

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ProjectsViewUiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val calls = CopyOnWriteArrayList<String>()
    private lateinit var viewModel: ProjectsViewModel

    @BeforeEach
    fun setUp() {
        DatabaseManager.reset()
        DatabaseManager.initializeWithDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        AppContext.reset()
        AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams())
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        AppContext.reset()
        DatabaseManager.reset()
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)
    private fun ComposeUiTest.exists(value: String) = onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()

    private fun createProject(name: String, created: Long, modified: Long): Project = DatabaseManager.getInstance().getProjectRepository().createProject(
        Project(
            id = name,
            name = name,
            description = "About $name",
            knowledgeSources = emptyList(),
            createdAt = Instant.fromEpochSeconds(created),
            updatedAt = Instant.fromEpochSeconds(modified),
        ),
    )

    private fun ComposeUiTest.show() {
        val repository = DatabaseManager.getInstance().getProjectRepository()
        viewModel = ProjectsViewModel(scope, ProjectService(repository))
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                projectsView(
                    viewModel = viewModel,
                    onSelectProject = { calls += "select $it" },
                    onEditProject = { calls += "edit $it" },
                    onNewProject = { calls += "new" },
                    onNavigateToAiProviderSettings = { calls += "settings" },
                )
            }
        }
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedProjects != null && !viewModel.isLoading }
        waitForIdle()
    }

    @Test
    fun `search and clear switch between empty states and header actions`() = runComposeUiTest {
        show()
        onNodeWithText(text("projects.empty")).assertExists()
        onNodeWithText(text("project.new")).performClick()
        assertEquals(listOf("new"), calls)
        onNodeWithText(text("projects.rag.embedding.switch.provider")).performClick()
        assertEquals(listOf("new", "settings"), calls)

        onNodeWithText(text("projects.search.placeholder")).performTextInput("missing")
        waitUntil(timeoutMillis = 10_000) { exists(text("projects.search.empty", "missing")) }
        onNodeWithContentDescription("Clear search").performClick()
        waitUntil(timeoutMillis = 10_000) { exists(text("projects.empty")) }
    }

    @Test
    fun `sort headers order the current page and rows select projects`() = runComposeUiTest {
        createProject("Alpha", created = 100, modified = 300)
        createProject("Beta", created = 200, modified = 100)
        createProject("Gamma", created = 300, modified = 200)
        show()
        fun top(name: String) = onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top

        assertTrue(top("Alpha") < top("Gamma"))
        assertTrue(top("Gamma") < top("Beta"))
        onNodeWithText(text("projects.col.created")).performClick()
        assertTrue(top("Gamma") < top("Beta"))
        assertTrue(top("Beta") < top("Alpha"))
        onNodeWithText(text("projects.col.created")).performClick()
        assertTrue(top("Alpha") < top("Beta"))
        assertTrue(top("Beta") < top("Gamma"))
        onNodeWithText("Beta").performClick()
        assertEquals(listOf("select Beta"), calls)
        onNodeWithText(text("projects.search.placeholder")).performTextInput("Alpha")
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedProjects?.items?.map { it.name } == listOf("Alpha") }
        onNodeWithText("Beta").assertDoesNotExist()
        onNodeWithContentDescription("Clear search").performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedProjects?.items?.size == 3 && !viewModel.isLoading }
    }

    @Test
    fun `row actions star edit disable reindex and confirm deletion`() = runComposeUiTest {
        createProject("Demo", created = 100, modified = 200)
        show()
        val repository = DatabaseManager.getInstance().getProjectRepository()
        onNodeWithContentDescription("Star project").performClick()
        waitUntil(timeoutMillis = 10_000) { repository.getProject("Demo")?.isStarred == true && !viewModel.isLoading }
        onNodeWithContentDescription("Unstar project").assertExists()

        fun openMenu() = onNodeWithContentDescription("More options").performClick()
        openMenu()
        onNodeWithText(text("project.reindex")).assertIsNotEnabled()
        onNodeWithText(text("action.edit")).performClick()
        assertEquals(listOf("edit Demo"), calls)
        openMenu()
        onNodeWithText(text("action.unpin")).performClick()
        waitUntil(timeoutMillis = 10_000) { repository.getProject("Demo")?.isStarred == false && !viewModel.isLoading }
        openMenu()
        onNodeWithText(text("action.delete")).performClick()
        onNodeWithText(text("project.delete.confirm.cancel")).performClick()
        assertTrue(repository.getProject("Demo") != null)
        openMenu()
        onNodeWithText(text("action.delete")).performClick()
        onNodeWithText(text("project.delete.confirm.button")).performClick()
        waitUntil(timeoutMillis = 10_000) { repository.getProject("Demo") == null }
        assertFalse(exists(text("project.delete.confirm.title")))
        assertEquals(listOf("edit Demo"), calls)
    }

    @Test
    fun `configured embedding enables reindex and dispatches the selected project`() = runComposeUiTest {
        createProject("Demo", created = 100, modified = 200)
        val provider = ProviderInstance("test", "Test", ModelProvider.OPENAI, OpenAiSettings(embeddingModel = "embedding"))
        AppContext.reset()
        AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams(currentInstanceId = provider.id, providerInstances = mutableListOf(provider)))
        val events = CopyOnWriteArrayList<ReIndexEvent>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<ReIndexEvent>().collect { events += it }
        }
        show()
        assertTrue(viewModel.isEmbeddingModelConfigured)
        onNodeWithContentDescription("More options").performClick()
        onNodeWithText(text("project.reindex")).assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 10_000) { events.isNotEmpty() }
        assertEquals(listOf("Demo"), events.map { it.containerId })
        assertFalse(exists(text("project.reindex")))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `pagination navigates and page size resets to first page`() = runComposeUiTest {
        repeat(12) { index -> createProject("Project $index", created = index.toLong(), modified = index.toLong()) }
        show()
        onNodeWithContentDescription(text("table.page.next")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedProjects?.currentPage == 2 && !viewModel.isLoading }
        waitForIdle()
        assertEquals(2, viewModel.pagedProjects?.items?.size)
        onNodeWithContentDescription(text("table.page.previous")).performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedProjects?.currentPage == 1 && !viewModel.isLoading }
        waitForIdle()
        onNodeWithContentDescription(text("table.page.next")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedProjects?.currentPage == 2 && !viewModel.isLoading }
        waitForIdle()
        onNodeWithText("10").performScrollTo().performClick()
        onNodeWithText("20").performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedProjects?.pageSize == 20 && !viewModel.isLoading }
        assertEquals(1, viewModel.pagedProjects?.currentPage)
        assertEquals(12, viewModel.pagedProjects?.items?.size)
        onNodeWithContentDescription(text("table.page.next")).assertDoesNotExist()
    }

    @Test
    fun `error hides the table and retry reloads it without hiding pagination controls`() = runComposeUiTest {
        createProject("Demo", created = 100, modified = 200)
        show()
        runOnIdle { viewModel.deleteProject("missing") }
        waitUntil(timeoutMillis = 10_000) { viewModel.errorMessage != null }
        onNodeWithText("Demo").assertDoesNotExist()
        onNodeWithText(text("table.page.size.label")).assertExists()
        onNodeWithText(text("action.retry")).performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.errorMessage == null && !viewModel.isLoading }
        onNodeWithText("Demo").assertExists()
    }
}
