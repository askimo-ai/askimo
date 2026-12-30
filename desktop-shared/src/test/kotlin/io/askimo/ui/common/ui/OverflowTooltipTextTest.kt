/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class OverflowTooltipTextTest {

    @Test
    fun `a cut path shows whole in a tooltip, one that fits shows none, and the row's weight still sizes it`() {
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    // Room above the rows, so a tooltip never has to cover the text it describes.
                    Column(Modifier.padding(top = 100.dp)) {
                        Row(Modifier.width(200.dp).testTag("row")) {
                            overflowTooltipText(LONG_PATH, modifier = Modifier.weight(1f))
                            Box(Modifier.size(16.dp).testTag("after"))
                        }
                        overflowTooltipText(SHORT_PATH)
                    }
                }
            }

            val row = onNodeWithTag("row").fetchSemanticsNode().boundsInWindow
            val after = onNodeWithTag("after").fetchSemanticsNode().boundsInWindow
            assertEquals(with(density) { 16.dp.toPx() }, after.width, "the text squeezes the item after it")
            assertTrue(after.right <= row.right, "the item after the text $after is pushed out of the row $row")

            onNodeWithText(SHORT_PATH, useUnmergedTree = true).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1_000)
            assertEquals(1, count(SHORT_PATH))

            assertEquals(1, count(LONG_PATH))
            onNodeWithText(LONG_PATH, useUnmergedTree = true).performMouseInput { moveTo(center) }
            waitUntil(timeoutMillis = 5_000) { count(LONG_PATH) == 2 }
        }
    }

    private fun ComposeUiTest.count(text: String): Int = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().size

    private companion object {
        const val SHORT_PATH = "Main.kt"
        const val LONG_PATH = "src/main/kotlin/io/askimo/ui/agent/view/a-folder-with-a-long-name/Main.kt"
    }
}
