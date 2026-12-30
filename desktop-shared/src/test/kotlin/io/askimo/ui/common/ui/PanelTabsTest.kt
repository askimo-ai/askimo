/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class PanelTabsTest {

    @Test
    fun `tabs stop growing at a max width and keep their close button`() {
        runComposeUiTest {
            var closes = 0
            setContent {
                themed {
                    panelHeader(
                        tabs = {
                            panelTabRow(selectedIndex = 0, tabCount = 3) {
                                tab("short", SHORT_TITLE)
                                tab("long", LONG_TITLE, onClose = { closes++ })
                                tab("longer", "$LONG_TITLE and it keeps going well past the first one")
                            }
                        },
                        actions = {},
                    )
                }
            }

            val shortWidth = widthOf("tab-short")
            val longWidth = widthOf("tab-long")
            assertTrue(shortWidth < longWidth, "short tab $shortWidth should be narrower than long tab $longWidth")
            assertEquals(longWidth, widthOf("tab-longer"))

            val tabBounds = onNodeWithTag("tab-long").fetchSemanticsNode().boundsInWindow
            val closeBounds = onNodeWithTag("close-long").fetchSemanticsNode().boundsInWindow
            assertTrue(
                closeBounds.left >= tabBounds.left && closeBounds.right <= tabBounds.right,
                "close button $closeBounds sticks out of the tab $tabBounds",
            )
            onNodeWithTag("close-long").performClick()
            assertEquals(1, closes)
        }
    }

    @Test
    fun `a cut-off title shows its full text in a tooltip and a short title shows none`() {
        runComposeUiTest {
            setContent {
                themed {
                    panelHeader(
                        tabs = {
                            panelTabRow(selectedIndex = 0, tabCount = 2) {
                                tab("short", SHORT_TITLE)
                                tab("long", LONG_TITLE)
                            }
                        },
                        actions = {},
                    )
                }
            }

            assertEquals(1, titleCount(SHORT_TITLE))
            onNodeWithText(SHORT_TITLE, useUnmergedTree = true).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1_000)
            assertEquals(1, titleCount(SHORT_TITLE))

            assertEquals(1, titleCount(LONG_TITLE))
            onNodeWithText(LONG_TITLE, useUnmergedTree = true).performMouseInput { moveTo(center) }
            waitUntil(timeoutMillis = 5_000) { titleCount(LONG_TITLE) == 2 }
        }
    }

    @Test
    fun `header keeps its height when the last tab closes`() {
        runComposeUiTest {
            var tabCount by mutableStateOf(1)
            setContent {
                themed {
                    panelHeader(
                        modifier = Modifier.testTag("header"),
                        tabs = {
                            panelTabRow(selectedIndex = 0, tabCount = tabCount) {
                                repeat(tabCount) { tab("$it", SHORT_TITLE) }
                            }
                        },
                        actions = {
                            panelAction(icon = Icons.Default.Add, contentDescription = "Add", onClick = {})
                        },
                    )
                }
            }

            val heightWithTab = onNodeWithTag("header").fetchSemanticsNode().size.height
            tabCount = 0
            waitForIdle()

            onNodeWithTag("tab-0").assertDoesNotExist()
            assertEquals(heightWithTab, onNodeWithTag("header").fetchSemanticsNode().size.height)
        }
    }

    private fun ComposeUiTest.widthOf(tag: String): Int = onNodeWithTag(tag).fetchSemanticsNode().size.width

    private fun ComposeUiTest.titleCount(title: String): Int = onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes().size

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings()) {
            // Room above the tabs, so a tooltip never has to cover the tab it describes.
            Box(Modifier.padding(top = 100.dp)) { content() }
        }
    }

    @Composable
    private fun tab(name: String, title: String, onClose: () -> Unit = {}) {
        panelTab(
            title = title,
            selected = false,
            onSelect = {},
            onClose = onClose,
            modifier = Modifier.testTag("tab-$name"),
            closeModifier = Modifier.testTag("close-$name"),
        )
    }

    private companion object {
        const val SHORT_TITLE = "zsh"
        const val LONG_TITLE = "A very long Quick Run title that cannot possibly fit in one tab"
    }
}
