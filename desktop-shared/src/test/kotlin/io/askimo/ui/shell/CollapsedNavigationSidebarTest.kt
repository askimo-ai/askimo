/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.hasInkOf
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
class CollapsedNavigationSidebarTest {

    @Test
    fun `the collapsed new chat icon uses the chat content type color`() {
        listOf(false, true).forEach { isDark ->
            var icon: PixelMap? = null
            runComposeUiTest {
                setContent {
                    askimoTheme(if (isDark) darkColorScheme() else lightColorScheme(), FontSettings()) {
                        collapsedNavigationSidebar(
                            animatedWidth = COLLAPSED_NAVIGATION_SIDEBAR_WIDTH,
                            navItems = emptyList(),
                            isSessionsSelected = false,
                            onToggleExpand = {},
                            onNewChat = {},
                            onNavigateToSessions = {},
                            userProfileContent = {},
                        )
                    }
                }
                icon = onNodeWithContentDescription(
                    LocalizationManager.getString("chat.new"),
                    useUnmergedTree = true,
                ).captureToImage().toPixelMap()
            }

            assertTrue(
                icon!!.hasInkOf(AppColors.ContentType.CHAT.hue.colors(isDark).fill),
                "New Chat icon, isDark=$isDark",
            )
        }
    }

    @Test
    fun `the collapsed rail has a border down its right edge and none inside`() {
        listOf(false, true).forEach { isDark ->
            var rail: PixelMap? = null
            var border = Color.Unspecified

            runComposeUiTest {
                setContent {
                    askimoTheme(if (isDark) darkColorScheme() else lightColorScheme(), FontSettings()) {
                        border = AppColors.codeBlockBorderColor()
                        Box(Modifier.testTag(RAIL)) {
                            collapsedNavigationSidebar(
                                animatedWidth = COLLAPSED_NAVIGATION_SIDEBAR_WIDTH,
                                navItems = emptyList(),
                                isSessionsSelected = false,
                                onToggleExpand = {},
                                onNewChat = {},
                                onNavigateToSessions = {},
                                userProfileContent = {},
                            )
                        }
                    }
                }
                rail = onNodeWithTag(RAIL).captureToImage().toPixelMap()
            }

            val pixels = rail!!
            val edge = pixels.width - 1
            val theme = if (isDark) "dark" else "light"
            // The header, the middle and the bottom of the rail.
            listOf(10, pixels.height / 2, pixels.height - 10).forEach { y ->
                assertTrue(pixels[edge, y].isCloseTo(border), "right edge at y=$y, $theme theme: ${pixels[edge, y]}")
                assertTrue(!pixels[edge - 3, y].isCloseTo(border), "inside the rail at y=$y, $theme theme")
            }
            assertEquals(COLLAPSED_NAVIGATION_SIDEBAR_WIDTH.value.toInt(), pixels.width)
        }
    }

    private fun Color.isCloseTo(other: Color) = abs(red - other.red) < TOLERANCE && abs(green - other.green) < TOLERANCE && abs(blue - other.blue) < TOLERANCE

    private companion object {
        const val RAIL = "rail"
        const val TOLERANCE = 0.01f
    }
}
