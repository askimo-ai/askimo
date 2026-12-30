/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class TerminalTabTest {

    @Test
    fun `right-click menu opens above the tab and Rename Session renames it`() {
        runComposeUiTest {
            val tab = setTerminalTab()

            onNodeWithText("Terminal 1").performMouseInput { rightClick() }

            val menuBottom = onNodeWithText("Close").fetchSemanticsNode().boundsInWindow.bottom
            val tabTop = onNodeWithTag("tab").fetchSemanticsNode().boundsInWindow.top
            assertTrue(menuBottom <= tabTop, "menu bottom $menuBottom overlaps tab top $tabTop")
            assertEquals(0, tab.selections)

            onNodeWithText("Rename Session").performClick()

            onAllNodesWithText("Rename Session").assertCountEquals(0)
            val field = onNode(hasSetTextAction())
            field.assertIsFocused()
            field.performTextReplacement("Build server")
            field.performKeyInput { pressKey(Key.Enter) }

            assertEquals("Build server", tab.title)
            assertNull(tab.popup)
            onNodeWithText("Build server").assertIsDisplayed()
        }
    }

    @Test
    fun `right-click anywhere on the tab opens the menu and Close closes the tab`() {
        runComposeUiTest {
            val tab = setTerminalTab()

            onNodeWithTag("tab").performMouseInput { rightClick(Offset(2f, 2f)) }
            onNodeWithText("Close").performClick()

            assertEquals(1, tab.closes)
            assertNull(tab.popup)
            onAllNodesWithText("Rename Session").assertCountEquals(0)
        }
    }

    private class TabHost {
        var title by mutableStateOf("Terminal 1")
        var popup by mutableStateOf<TerminalTabPopup?>(null)
        var selections = 0
        var closes = 0
    }

    private fun ComposeUiTest.setTerminalTab(): TabHost {
        val host = TabHost()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column {
                    Spacer(Modifier.height(200.dp))
                    terminalTab(
                        title = host.title,
                        selected = true,
                        popup = host.popup,
                        onPopupChange = { host.popup = it },
                        onSelect = { host.selections++ },
                        onRename = { host.title = it },
                        onClose = { host.closes++ },
                        modifier = Modifier.testTag("tab"),
                    )
                }
            }
        }
        return host
    }
}
