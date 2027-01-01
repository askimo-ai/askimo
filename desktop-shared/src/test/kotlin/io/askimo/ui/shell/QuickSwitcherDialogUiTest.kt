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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Pins the quick switcher through its UI: the filtered list, the arrow keys and what opens a session. The
 * selection bounds are pinned in [QuickSwitcherSelectionTest].
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class QuickSwitcherDialogUiTest {
    private val sessions = listOf(
        ChatSession(id = "a", title = "Alpha plan"),
        ChatSession(id = "b", title = "Beta notes"),
        ChatSession(id = "c", title = "Gamma plan"),
    )

    private val noResults get() = LocalizationManager.getString("sidebar.quickSwitcher.noResults")

    private class Switcher(val selected: MutableList<String>, var dismissed: Int = 0)

    private fun ComposeUiTest.show(list: List<ChatSession> = sessions): Switcher {
        val switcher = Switcher(mutableListOf())
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                quickSwitcherDialog(
                    sessions = list,
                    onDismiss = { switcher.dismissed++ },
                    onSelectSession = { switcher.selected += it },
                )
            }
        }
        waitForIdle()
        return switcher
    }

    private fun ComposeUiTest.field(): SemanticsNodeInteraction = onNode(hasSetTextAction())

    private fun ComposeUiTest.press(key: Key) {
        field().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    @Test
    fun `every session is listed and the empty message is not shown`() = runComposeUiTest {
        show()

        sessions.forEach { onNodeWithText(it.title).assertExists() }
        onNodeWithText(noResults).assertDoesNotExist()
    }

    @Test
    fun `typing narrows the list to titles containing the text, ignoring case`() = runComposeUiTest {
        show()

        field().performTextInput("PLAN")
        waitForIdle()

        onNodeWithText("Alpha plan").assertExists()
        onNodeWithText("Gamma plan").assertExists()
        onNodeWithText("Beta notes").assertDoesNotExist()
    }

    @Test
    fun `a query that matches nothing shows the empty message and Enter opens nothing`() = runComposeUiTest {
        val switcher = show()

        field().performTextInput("zzz")
        waitForIdle()
        press(Key.Enter)

        onNodeWithText(noResults).assertExists()
        assertEquals(emptyList<String>(), switcher.selected)
    }

    @Test
    fun `Enter opens the first session`() = runComposeUiTest {
        val switcher = show()

        press(Key.Enter)

        assertEquals(listOf("a"), switcher.selected)
    }

    @Test
    fun `Down then Enter opens the second session`() = runComposeUiTest {
        val switcher = show()

        press(Key.DirectionDown)
        press(Key.Enter)

        assertEquals(listOf("b"), switcher.selected)
    }

    @Test
    fun `Enter opens the first of the narrowed sessions`() = runComposeUiTest {
        val switcher = show()

        field().performTextInput("gamma")
        waitForIdle()
        press(Key.Enter)

        assertEquals(listOf("c"), switcher.selected)
    }

    @Test
    fun `a key press opens a session once, and other keys do nothing`() = runComposeUiTest {
        val switcher = show()

        press(Key.Tab)
        press(Key.Escape)
        assertEquals(emptyList<String>(), switcher.selected)

        press(Key.Enter)
        assertEquals(listOf("a"), switcher.selected)
    }

    @Test
    fun `clicking a session opens it whatever is highlighted`() = runComposeUiTest {
        val switcher = show()

        onNodeWithText("Gamma plan").performClick()

        assertEquals(listOf("c"), switcher.selected)
    }

    @Test
    fun `the close button dismisses without choosing`() = runComposeUiTest {
        val switcher = show()

        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()

        assertEquals(1, switcher.dismissed)
        assertEquals(emptyList<String>(), switcher.selected)
    }
}
