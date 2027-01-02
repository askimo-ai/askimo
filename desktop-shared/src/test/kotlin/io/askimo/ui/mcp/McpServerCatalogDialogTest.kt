/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.mcp.HttpConfig
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.TransportType
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class McpServerCatalogDialogTest {
    private val first = server("one", "Alpha", "Docs", tags = listOf("search"))
    private val duplicate = server("one", "Duplicate", "Second copy")
    private val second = server("two", "Beta", "Useful", author = "Author")
    private val sections = listOf(
        McpTemplateSection("First", listOf(first)),
        McpTemplateSection("Second", listOf(duplicate, second)),
        McpTemplateSection("Empty", emptyList()),
    )
    private val calls = mutableListOf<String>()
    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)
    private fun server(id: String, name: String, description: String, author: String? = null, tags: List<String> = emptyList()) = McpServerDefinition(id, name, description, TransportType.HTTP, httpConfig = HttpConfig("http://localhost"), author = author, tags = tags)

    private fun ComposeUiTest.show(manual: (() -> Unit)? = { calls += "manual" }) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                mcpServerCatalogDialog(sections, { calls += it.name }, manual, { calls += "dismiss" })
            }
        }
        waitForIdle()
    }

    @Test
    fun `all deduplicates entries and category search preserves source and selection`() = runComposeUiTest {
        show()
        onNodeWithText("Alpha").assertExists()
        onNodeWithText("Duplicate").assertDoesNotExist()
        onNodeWithText(text("mcp.catalog.card.source", "First")).assertExists()
        onNodeWithText(text("mcp.catalog.card.source", "Author")).assertExists()
        onNodeWithText("Empty").assertDoesNotExist()
        onNodeWithText("Second").performClick()
        onNodeWithText("Alpha").assertDoesNotExist()
        onNodeWithText("Duplicate").assertExists()
        onNode(hasSetTextAction()).performTextReplacement("  bEtA ")
        onNodeWithText("Duplicate").assertDoesNotExist()
        onNodeWithText("Beta").assertExists()
        onAllNodesWithText(text("mcp.catalog.card.configure")).onFirst().performClick()
        assertEquals(listOf("Beta"), calls)
    }

    @Test
    fun `tag search empty state and optional actions are preserved`() = runComposeUiTest {
        show(manual = null)
        onAllNodesWithText(text("mcp.catalog.action.manual")).assertCountEquals(0)
        val query = onNode(hasSetTextAction())
        query.performTextReplacement("search")
        onNodeWithText("Alpha").assertExists()
        onNodeWithText("Beta").assertDoesNotExist()
        query.performTextReplacement("not found")
        onNodeWithText(text("mcp.catalog.search.empty")).assertExists()
        onNodeWithText(text("mcp.catalog.action.cancel")).performClick()
        assertEquals(listOf("dismiss"), calls)
    }

    @Test
    fun `manual setup invokes its callback`() = runComposeUiTest {
        show()
        onNodeWithText(text("mcp.catalog.action.manual")).performClick()
        assertEquals(listOf("manual"), calls)
    }
}
