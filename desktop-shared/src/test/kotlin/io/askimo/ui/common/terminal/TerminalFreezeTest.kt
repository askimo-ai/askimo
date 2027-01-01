/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.terminal

import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAskimoWindowId
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class TerminalFreezeTest {

    @Test
    fun `shared dialogs, menus and popups freeze the terminal while shown`() {
        val topLeft = object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ) = IntOffset.Zero
        }
        var shown by mutableStateOf<String?>(null)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    when (shown) {
                        "alertDialog" -> AppComponents.alertDialog(onDismissRequest = {}, confirmButton = {})

                        "scaffoldDialog" -> AppComponents.scaffoldDialog(onDismissRequest = {}) { Text("Body") }

                        "scaffoldDialogFixedBody" -> AppComponents.scaffoldDialogFixedBody(onDismissRequest = {}) { Text("Body") }

                        "scaffoldDialogLazyColumn" -> AppComponents.scaffoldDialogLazyColumn(onDismissRequest = {}) {
                            item { Text("Row") }
                        }

                        "anchoredPopup" -> AppComponents.anchoredPopup(positionProvider = topLeft, onDismissRequest = {}) {
                            Text("Popup")
                        }
                    }
                    AppComponents.dropdownMenu(expanded = shown == "dropdownMenu", onDismissRequest = {}) {
                        Text("Item")
                    }
                }
            }

            for (kind in listOf("alertDialog", "scaffoldDialog", "scaffoldDialogFixedBody", "scaffoldDialogLazyColumn", "anchoredPopup", "dropdownMenu")) {
                assertFalse(TerminalFreeze.isActive(AskimoWindowId.Main), kind)
                shown = kind
                waitForIdle()
                assertTrue(TerminalFreeze.isActive(AskimoWindowId.Main), "the terminal would paint over the $kind")
                shown = null
                waitForIdle()
            }
            assertFalse(TerminalFreeze.isActive(AskimoWindowId.Main))
        }
    }

    @Test
    fun `a dialog freezes only the terminal of its own window`() {
        val agentWindow = AskimoWindowId.Agent()
        var isShown by mutableStateOf(false)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    CompositionLocalProvider(LocalAskimoWindowId provides agentWindow) {
                        if (isShown) AppComponents.alertDialog(onDismissRequest = {}, confirmButton = {})
                    }
                }
            }

            isShown = true
            waitForIdle()
            assertTrue(TerminalFreeze.isActive(agentWindow))
            assertFalse(TerminalFreeze.isActive(AskimoWindowId.Main))
            isShown = false
            waitForIdle()
            assertFalse(TerminalFreeze.isActive(agentWindow))
        }
    }
}
