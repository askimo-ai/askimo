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
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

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

    private fun ComposeUiTest.show() {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                globalSearchDialog(onDismiss = {})
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.field(): SemanticsNodeInteraction = onAllNodes(hasSetTextAction()).onFirst()
}
