/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.context.MessageRole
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
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/** Pins what Enter does in the global search field. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class GlobalSearchDialogUiTest {

    // The singleton may still point at the home of an earlier test class.
    @BeforeEach
    fun openDatabaseInTestHome() = DatabaseManager.reset()

    @AfterEach
    fun closeDatabase() = DatabaseManager.reset()

    @Test
    fun `Enter searches the typed text`() = runComposeUiTest {
        val db = DatabaseManager.getInstance()
        db.getChatSessionRepository().createSession(ChatSession(id = "s1", title = "Release notes"))
        db.getChatMessageRepository().addMessage(
            ChatMessage(id = "m1", sessionId = "s1", role = MessageRole.USER, content = "where is the needle"),
        )
        show()

        field().performTextInput("needle")
        field().performKeyInput { pressKey(Key.Enter) }

        val oneResult = LocalizationManager.getString("global.search.results.count", 1)
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText(oneResult)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `Enter with a blank query does not search`() = runComposeUiTest {
        show()

        field().performTextInput("   ")
        field().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()

        onNodeWithText(LocalizationManager.getString("global.search.initial.message")).assertExists()
    }

    @Test
    fun `search applies filters and sort only when requested and navigates to result`() = runComposeUiTest {
        val db = DatabaseManager.getInstance()
        db.getChatSessionRepository().createSession(ChatSession(id = "s1", title = "Old session"))
        db.getChatSessionRepository().createSession(ChatSession(id = "s2", title = "Recent session"))
        db.getChatMessageRepository().addMessage(
            ChatMessage(id = "m1", sessionId = "s1", role = MessageRole.USER, content = "old needle", createdAt = Clock.System.now() - 20.days),
        )
        db.getChatMessageRepository().addMessage(
            ChatMessage(id = "m2", sessionId = "s2", role = MessageRole.ASSISTANT, content = "recent needle"),
        )
        val navigations = mutableListOf<Pair<String, String>>()
        var dismissals = 0
        show(onDismiss = { dismissals++ }, onNavigate = { session, message -> navigations += session to message })

        field().performTextInput("needle")
        onNodeWithText(text("global.search.button")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText(text("global.search.results.count.plural", 2))).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onNodeWithText("Recent session").getUnclippedBoundsInRoot().top < onNodeWithText("Old session").getUnclippedBoundsInRoot().top)

        onNodeWithText(text("global.search.sort.date.newest")).performClick()
        onNodeWithText(text("global.search.sort.date.oldest")).performClick()
        assertTrue(onNodeWithText("Recent session").getUnclippedBoundsInRoot().top < onNodeWithText("Old session").getUnclippedBoundsInRoot().top)
        onNodeWithText(text("global.search.button")).performClick()
        waitUntil(timeoutMillis = 5_000) {
            onNodeWithText("Old session").getUnclippedBoundsInRoot().top < onNodeWithText("Recent session").getUnclippedBoundsInRoot().top
        }

        onNodeWithText(text("global.search.date.all.time")).performClick()
        onNodeWithText(text("global.search.date.last.7.days")).performClick()
        onNodeWithText("Old session").assertExists()
        onNodeWithText(text("global.search.button")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText(text("global.search.results.count", 1))).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Old session").assertDoesNotExist()
        onNodeWithText("Recent session").performClick()
        assertEquals(listOf("s2" to "m2"), navigations)
        assertEquals(0, dismissals)
        onNodeWithText(text("dialog.cancel")).performClick()
        assertEquals(1, dismissals)
    }

    @Test
    fun `blank query disables search and a completed search can show no results`() = runComposeUiTest {
        show()
        onNodeWithText(text("global.search.button")).assertIsNotEnabled()
        field().performTextInput("missing")
        onNodeWithText(text("global.search.button")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText(text("global.search.no.results"))).fetchSemanticsNodes().isNotEmpty() }
        field().performTextReplacement("")
        onNodeWithText(text("global.search.button")).assertIsNotEnabled()
        onNodeWithText(text("global.search.no.results")).assertExists()
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun ComposeUiTest.show(
        onDismiss: () -> Unit = {},
        onNavigate: (String, String) -> Unit = { _, _ -> },
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                globalSearchDialog(onDismiss = onDismiss, onNavigateToMessage = onNavigate)
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.field(): SemanticsNodeInteraction = onAllNodes(hasSetTextAction()).onFirst()
}
