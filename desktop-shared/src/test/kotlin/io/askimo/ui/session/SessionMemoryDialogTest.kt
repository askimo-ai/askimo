/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.SessionMemory
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class SessionMemoryDialogTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    private fun ComposeUiTest.show(id: String?, load: suspend (String) -> SessionMemory?, dismiss: () -> Unit = {}) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                sessionMemoryDialog(id, load, dismiss)
            }
        }
        waitForIdle()
    }

    @Test
    fun `missing session displays not found and can be closed`() = runComposeUiTest {
        var dismissals = 0
        show(null, { error("must not load a null id") }, { dismissals++ })
        onNodeWithText(text("developer.session.memory.not.found")).assertExists()
        onNodeWithText(text("action.close")).performClick()
        assertEquals(1, dismissals)
    }

    @Test
    fun `messages are newest first and paged with a reset for new memory`() = runComposeUiTest {
        val messages = (1..6).joinToString(prefix = "[", postfix = "]") { """{"type":"user","content":"message-$it"}""" }
        var id by mutableStateOf("first")
        val requests = mutableListOf<String>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                sessionMemoryDialog(id, {
                    requests += it
                    SessionMemory(it, "summary words", if (it == "first") messages else """[{"type":"user","content":"replacement"}]""")
                }, {})
            }
        }
        waitForIdle()
        onNodeWithText("message-6").assertExists()
        onNodeWithText("message-1").assertDoesNotExist()
        onNodeWithText("1 / 2").assertExists()
        onNodeWithContentDescription("Previous page").assertIsNotEnabled()
        onNodeWithContentDescription("Next page").performClick()
        onNodeWithText("message-1").assertExists()
        onNodeWithText("2 / 2").assertExists()
        runOnIdle { id = "second" }
        waitForIdle()
        onNodeWithText("replacement").assertExists()
        onNodeWithText("1 / 1").assertExists()
        assertEquals(listOf("first", "second"), requests)
    }

    @Test
    fun `loading and invalid messages use existing fallbacks`() = runComposeUiTest {
        val response = CompletableDeferred<SessionMemory?>()
        show("s", { response.await() })
        onNodeWithText(text("developer.session.memory.loading")).assertExists()
        response.complete(SessionMemory("s", "{invalid", "invalid"))
        waitForIdle()
        onNodeWithText("{invalid").assertExists()
        onNodeWithText(text("developer.session.memory.empty")).assertExists()
    }
}
