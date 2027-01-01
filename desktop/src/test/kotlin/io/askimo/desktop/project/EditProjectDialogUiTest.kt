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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import io.askimo.core.chat.domain.ChatDirective
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.db.DatabaseManager
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress

/** Pins the edit project dialog's source menu and default directive picker through its UI. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class EditProjectDialogUiTest {
    private val directiveChoices = mutableListOf<String?>()
    private val saves = mutableListOf<Pair<String, List<KnowledgeSourceConfig>>>()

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
    fun `the default directive picker shows the current one, and each choice is saved right away`() = runComposeUiTest {
        val concise = saveDirective("Concise")
        val detailed = saveDirective("Detailed")
        val project = createProject(defaultDirectiveId = concise.id)
        show(project)

        onNodeWithText("Concise").performClick()
        waitForIdle()
        onNodeWithText("Detailed").performClick()
        waitForIdle()
        assertEquals(listOf<String?>(detailed.id), directiveChoices)

        onNodeWithText("Detailed").performClick()
        waitForIdle()
        onNodeWithText(text("project.dialog.defaultDirective.none")).performClick()
        waitForIdle()
        assertEquals(listOf(detailed.id, null), directiveChoices)
        assertTrue(exists(text("project.dialog.defaultDirective.none")))
        assertTrue(saves.isEmpty())
    }

    @Test
    fun `a URL added through the source menu is saved with the project`() = runComposeUiTest {
        withServer { url ->
            val project = createProject()
            show(project)

            onNode(hasText(text("project.new.dialog.sources.add")).and(hasClickAction())).performClick()
            waitForIdle()
            onNodeWithText(text("knowledge.source.type.url")).performClick()
            waitForIdle()
            onNode(hasSetTextAction().and(hasText(text("knowledgesource.dialog.url.label")))).performTextInput(url)
            onNodeWithText(text("knowledgesource.dialog.url.button.add")).performClick()
            waitUntil(timeoutMillis = 15_000) { !exists(text("knowledgesource.dialog.url.title")) }
            waitForIdle()
            onNode(hasText(text("action.save")).and(hasClickAction())).performClick()
            waitUntil(timeoutMillis = 5_000) { saves.isNotEmpty() }

            assertEquals("Demo", saves.single().first)
            assertEquals(listOf(url), saves.single().second.map { it.resourceIdentifier })
        }
    }

    private fun ComposeUiTest.show(project: Project) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Box(Modifier.fillMaxSize()) {
                    editProjectDialog(
                        projectId = project.id,
                        onDismiss = {},
                        onSave = { _, name, _, sources -> saves += name to sources },
                        onSetDefaultDirective = { _, directiveId -> directiveChoices += directiveId },
                    )
                }
            }
        }
        waitUntil(timeoutMillis = 5_000) { exists(text("action.save")) }
        waitForIdle()
    }

    private fun ComposeUiTest.exists(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun saveDirective(name: String): ChatDirective = DatabaseManager.getInstance().getChatDirectiveRepository().save(ChatDirective(name = name, content = "Be brief"))

    private fun createProject(defaultDirectiveId: String? = null): Project = DatabaseManager.getInstance().getProjectRepository().createProject(
        Project(id = "", name = "Demo", description = "about demo", knowledgeSources = emptyList(), defaultDirectiveId = defaultDirectiveId),
    )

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
