/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AppContextMenuTest {
    @Test
    fun `submenu hover and item selection close the menu before invoking callback`() = runComposeUiTest {
        val state = ContextMenuState().apply { status = ContextMenuState.Status.Open(Rect(80f, 80f, 80f, 80f)) }
        val events = mutableListOf<String>()
        val items = listOf(
            AppContextMenuItem("Edit", icon = Icons.Default.Edit, shortcut = "⌘E", group = "edit") { events += "edit" },
            AppContextMenuItem("Unavailable", group = "edit", enabled = false, description = "Not available") { events += "disabled" },
            AppContextSubmenuItem(
                "More",
                listOf(
                    AppContextMenuItem("Child") {
                        events += if (state.status is ContextMenuState.Status.Closed) "closed" else "open"
                    },
                ),
                group = "other",
            ),
            AppContextSubmenuItem("Empty submenu", emptyList(), group = "other"),
            ContextMenuItem("Plain") { events += "plain" },
        )
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { AppContextMenuRepresentation.Representation(state) { items } } }
        onNodeWithText("⌘E").assertExists()
        onNodeWithText("Not available").assertExists()
        onNodeWithText("Unavailable").assertIsNotEnabled()
        onNodeWithText("Empty submenu").assertIsNotEnabled()
        onAllNodesWithText("Child").assertCountEquals(0)
        onNodeWithText("More").performMouseInput { moveTo(center) }
        onNodeWithText("Child").assertExists()
        onNodeWithText("Edit").performMouseInput { moveTo(center) }
        onAllNodesWithText("Child").assertCountEquals(0)
        onNodeWithText("More").performClick()
        onNodeWithText("Child").performClick()
        assertEquals(listOf("closed"), events)
        assertTrue(state.status is ContextMenuState.Status.Closed)
    }

    @Test
    fun `empty menu closes itself`() = runComposeUiTest {
        val state = ContextMenuState().apply { status = ContextMenuState.Status.Open(Rect(80f, 80f, 80f, 80f)) }
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { AppContextMenuRepresentation.Representation(state) { emptyList() } } }
        waitForIdle()
        assertTrue(state.status is ContextMenuState.Status.Closed)
    }

    @Test
    fun `arrow keys move focus past disabled entries`() = runComposeUiTest {
        val state = ContextMenuState().apply { status = ContextMenuState.Status.Open(Rect(80f, 80f, 80f, 80f)) }
        val items = listOf(
            AppContextMenuItem("First") {},
            AppContextMenuItem("Disabled", enabled = false) {},
            AppContextMenuItem("Last") {},
        )
        setContent { askimoTheme(lightColorScheme(), FontSettings()) { AppContextMenuRepresentation.Representation(state) { items } } }
        onNodeWithText("First").requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithText("Last").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithText("First").assertIsFocused()
    }
}
