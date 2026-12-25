/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import javax.swing.JPanel

@OptIn(ExperimentalTestApi::class)
class TerminalFreezeTest {
    @Test
    fun `frozen content shows a snapshot taken at each freeze instead of the live view`() {
        var frozen by mutableStateOf(false)
        var snapshots = 0

        runComposeUiTest {
            setContent {
                freezableContent(
                    frozen = frozen,
                    snapshot = {
                        snapshots++
                        solidImage(java.awt.Color.RED)
                    },
                    modifier = Modifier.size(40.dp).testTag("area"),
                ) {
                    Box(Modifier.fillMaxSize().background(Color.Blue).testTag("live"))
                }
            }

            onNodeWithTag("live").assertExists()
            assertEquals(0, snapshots)

            frozen = true
            waitForIdle()
            onNodeWithTag("live").assertDoesNotExist()
            assertEquals(1, snapshots)
            assertEquals(Color.Red, onNodeWithTag("area").captureToImage().centerPixel())

            frozen = false
            waitForIdle()
            onNodeWithTag("live").assertExists()

            frozen = true
            waitForIdle()
            assertEquals(2, snapshots)
        }
    }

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

            for (kind in listOf("alertDialog", "scaffoldDialog", "scaffoldDialogLazyColumn", "anchoredPopup", "dropdownMenu")) {
                assertFalse(TerminalFreeze.isActive, kind)
                shown = kind
                waitForIdle()
                assertTrue(TerminalFreeze.isActive, "the terminal would paint over the $kind")
                shown = null
                waitForIdle()
            }
            assertFalse(TerminalFreeze.isActive)
        }
    }

    @Test
    fun `snapshot paints the component at its size`() {
        val panel = JPanel().apply {
            background = java.awt.Color.RED
            setSize(40, 20)
        }

        val image = requireNotNull(panel.snapshot())

        assertEquals(40, image.width)
        assertEquals(20, image.height)
        assertEquals(Color.Red, image.centerPixel())
        assertNull(JPanel().snapshot())
    }

    private fun solidImage(color: java.awt.Color): ImageBitmap {
        val image = BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        graphics.color = color
        graphics.fillRect(0, 0, image.width, image.height)
        graphics.dispose()
        return image.toComposeImageBitmap()
    }

    private fun ImageBitmap.centerPixel(): Color = toPixelMap()[width / 2, height / 2]
}
