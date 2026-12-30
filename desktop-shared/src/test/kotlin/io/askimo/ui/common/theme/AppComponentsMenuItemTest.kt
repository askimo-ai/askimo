/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.compose.ui.window.PopupPositionProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class AppComponentsMenuItemTest {

    @Test
    fun `a long label is cut on one line and the shortcut stays on the right`() = runComposeUiTest {
        val label = "Open the selected file in the external application configured for its type ".repeat(3)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                // The test window is narrower than a menu can grow.
                Box(Modifier.requiredWidth(800.dp)) {
                    Column(Modifier.width(IntrinsicSize.Max)) {
                        AppComponents.menuItem(
                            text = { AppComponents.menuItemLabel(label) },
                            onClick = {},
                            modifier = Modifier.testTag("row"),
                            trailingIcon = { Text("⌘⇧O", Modifier.testTag("shortcut"), style = AppTextStyles.hint) },
                        )
                    }
                }
            }
        }

        val row = onNodeWithTag("row").getUnclippedBoundsInRoot()
        val shortcut = onNodeWithTag("shortcut", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val layout = textLayout(onNodeWithText(label, useUnmergedTree = true))

        assertEquals(360f, row.width.value, 0.5f)
        assertTrue(shortcut.right <= row.right && shortcut.width > 0.dp, "shortcut $shortcut is not inside the row $row")
        assertEquals(1, layout.lineCount)
        assertTrue(layout.isLineEllipsized(0), "the label is not cut with an ellipsis")
        assertEquals(11.sp, layout.layoutInput.style.fontSize)
    }

    @Test
    fun `a short label keeps the menu at its minimum width`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column(Modifier.width(IntrinsicSize.Max)) {
                    AppComponents.menuItem(
                        text = { AppComponents.menuItemLabel("Copy") },
                        onClick = {},
                        modifier = Modifier.testTag("row"),
                    )
                }
            }
        }

        assertEquals(240f, onNodeWithTag("row").getUnclippedBoundsInRoot().width.value, 0.5f)
    }

    @Test
    fun `a Material dropdown item gets the menu text size`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                AppComponents.dropdownMenu(expanded = true, onDismissRequest = {}) {
                    DropdownMenuItem(text = { Text("Past week") }, onClick = {})
                    AppComponents.themedDropdownMenuItem(text = { Text("Past month") }, onClick = {}, isSelected = true)
                }
            }
        }

        listOf("Past week", "Past month").forEach { label ->
            assertEquals(11.sp, textLayout(onNodeWithText(label, useUnmergedTree = true)).layoutInput.style.fontSize, label)
        }
    }

    @Test
    fun `an anchored popup gives its menu items the menu text size`() = runComposeUiTest {
        val below = object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ) = IntOffset.Zero
        }
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                AppComponents.anchoredPopup(positionProvider = below, onDismissRequest = {}) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = {})
                }
            }
        }

        assertEquals(11.sp, textLayout(onNodeWithText("Open", useUnmergedTree = true)).layoutInput.style.fontSize)
    }

    private fun textLayout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }
}
