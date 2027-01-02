/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.service.ProjectService
import io.askimo.core.db.DatabaseManager
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.shell.notification.toastHost
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import java.net.InetSocketAddress

/** Pins the new project dialog through its UI, against a real database. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class NewProjectDialogUiTest {
    private val calls = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        DatabaseManager.reset()
        DatabaseManager.initializeWithDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
    }

    @AfterEach
    fun tearDown() {
        DatabaseManager.reset()
    }

    @Test
    fun `a blank name shows an error, and typing clears it`() = runComposeUiTest {
        show()

        clickCreate()
        assertTrue(exists(text("project.new.dialog.error.empty.name")))

        nameField().performTextInput("D")
        waitForIdle()
        assertFalse(exists(text("project.new.dialog.error.empty.name")))
        assertTrue(calls.isEmpty())
        assertTrue(storedProjects().isEmpty())
    }

    @Test
    fun `Create saves the trimmed name and description with the chosen default directive, then closes and opens the project`() = runComposeUiTest {
        val directive = saveDirective("Concise")
        show()

        nameField().performTextInput("  Demo  ")
        descriptionField().performTextInput("about demo")
        onNodeWithText(text("project.dialog.defaultDirective.none")).performClick()
        waitForIdle()
        onNodeWithText("Concise").performClick()
        waitForIdle()
        clickCreate()
        awaitCalls(3)

        val project = storedProjects().single()
        assertEquals("Demo", project.name)
        assertEquals("about demo", project.description)
        assertEquals(directive.id, project.defaultDirectiveId)
        assertEquals(listOf("created Demo|about demo", "dismissed", "opened ${project.id}"), calls)
    }

    @Test
    fun `None leaves the project without a default directive`() = runComposeUiTest {
        saveDirective("Concise")
        show()

        nameField().performTextInput("Demo")
        onNodeWithText(text("project.dialog.defaultDirective.none")).performClick()
        waitForIdle()
        onNodeWithText("Concise").performClick()
        waitForIdle()
        onNodeWithText("Concise").performClick()
        waitForIdle()
        onNodeWithText(text("project.dialog.defaultDirective.none")).performClick()
        waitForIdle()
        clickCreate()
        awaitCalls(3)

        val project = storedProjects().single()
        assertNull(project.defaultDirectiveId)
        assertNull(project.description)
    }

    @Test
    fun `an added URL is saved with the project, and a removed one is not`() = runComposeUiTest {
        withServer { url ->
            show()
            nameField().performTextInput("Demo")

            addUrl("$url?first")
            addUrl("$url?second")
            onAllNodesWithContentDescription("Remove")[0].performClick()
            waitForIdle()
            clickCreate()
            awaitCalls(3)

            assertEquals(listOf("$url?second"), storedProjects().single().knowledgeSources.map { it.resourceIdentifier })
        }
    }

    @Test
    fun `a failed create keeps the dialog open and says that creating the project failed, and why`() = runComposeUiTest {
        val failingService = mock<ProjectService> {
            on { createProject(any(), anyOrNull(), any()) } doThrow IllegalStateException("disk full")
        }
        show(projectService = failingService)

        nameField().performTextInput("Demo")
        clickCreate()
        waitUntil(timeoutMillis = 5_000) { exists(text("project.new.dialog.error.create.failed", "disk full")) }

        assertTrue(calls.isEmpty())
        assertTrue(exists(text("project.new.dialog.title")))
    }

    @Test
    fun `Create shows a toast that the project was created`() = runComposeUiTest {
        show()

        nameField().performTextInput("Demo")
        clickCreate()

        waitUntil(timeoutMillis = 5_000) { exists(text("project.created.toast.message", "Demo")) }
        assertTrue(exists(text("project.created.toast.title")))
    }

    @Test
    fun `Create closes the dialog right away when there is no project to open`() = runComposeUiTest {
        show(canOpenProject = false)

        nameField().performTextInput("Demo")
        clickCreate()
        awaitCalls(1)

        assertEquals(listOf("created Demo|null", "dismissed"), calls)
    }

    private fun ComposeUiTest.show(
        canOpenProject: Boolean = true,
        projectService: ProjectService = ProjectService(DatabaseManager.getInstance().getProjectRepository()),
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Box(Modifier.fillMaxSize()) {
                    var isVisible by remember { mutableStateOf(true) }
                    if (isVisible) {
                        newProjectDialog(
                            onDismiss = {
                                calls += "dismissed"
                                isVisible = false
                            },
                            onCreateProject = { name, description -> calls += "created $name|$description" },
                            onNavigateToProject = if (canOpenProject) {
                                { projectId -> calls += "opened $projectId" }
                            } else {
                                null
                            },
                            projectService = projectService,
                        )
                    }
                    toastHost()
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.nameField() = onNode(hasSetTextAction().and(hasText(text("project.new.dialog.name.label"))))

    private fun ComposeUiTest.descriptionField() = onNode(hasSetTextAction().and(hasText(text("project.new.dialog.description.label"))))

    private fun ComposeUiTest.clickCreate() {
        onNode(hasText(text("project.new.dialog.button.create")).and(hasClickAction())).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.addUrl(url: String) {
        onNode(hasText(text("project.new.dialog.sources.add")).and(hasClickAction())).performClick()
        waitForIdle()
        onNodeWithText(text("knowledge.source.type.url")).performClick()
        waitForIdle()
        onNode(hasSetTextAction().and(hasText(text("knowledgesource.dialog.url.label")))).performTextInput(url)
        onNodeWithText(text("knowledgesource.dialog.url.button.add")).performClick()
        waitUntil(timeoutMillis = 15_000) { !exists(text("knowledgesource.dialog.url.title")) }
        waitForIdle()
    }

    private fun ComposeUiTest.awaitCalls(count: Int) = waitUntil(timeoutMillis = 5_000) { calls.size >= count }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun saveDirective(name: String): ChatDirective = DatabaseManager.getInstance().getChatDirectiveRepository().save(ChatDirective(name = name, content = "Be brief"))

    private fun storedProjects(): List<Project> = DatabaseManager.getInstance().getProjectRepository().getAllProjects()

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
