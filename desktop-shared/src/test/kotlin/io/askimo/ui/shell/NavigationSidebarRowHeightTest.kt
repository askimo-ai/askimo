/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.askimo.core.chat.domain.ChatSession
import io.askimo.ui.common.hasInkOf
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.FontSize
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class NavigationSidebarRowHeightTest {
    @Test
    fun `sidebar content icons use the navigation row size`() {
        assertEquals(24.dp, sidebarContentIconSize(1f))
        assertEquals(30.dp, sidebarContentIconSize(1.25f))
    }

    @Test
    fun `pinned session rows draw the chat type icon`() {
        var icon: PixelMap? = null
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    Box(Modifier.width(280.dp)) {
                        pinnedSessionItem(
                            session = ChatSession(id = "pinnedChat", title = "Pinned chat"),
                            isSelected = false,
                            isChatInProgress = false,
                            onResumeSession = {},
                            onUnpin = {},
                            onDelete = {},
                            onRename = {},
                            onExport = {},
                        )
                    }
                }
            }
            icon = onNodeWithTag(PINNED_CHAT_ICON_TEST_TAG, useUnmergedTree = true).captureToImage().toPixelMap()
        }

        assertTrue(icon!!.hasInkOf(AppColors.ContentType.CHAT.hue.colors(false).fill))
    }

    @Test
    fun `an unselected nav row draws its type's icon in the type's color`() {
        AppColors.ContentType.entries.forEach { type ->
            listOf(false, true).forEach { isDark ->
                var icon: PixelMap? = null
                runComposeUiTest {
                    val item = SidebarNavItem(id = type.name, labelRes = "chat.new", type = type, isSelected = false, onClick = {})
                    setContent {
                        askimoTheme(if (isDark) darkColorScheme() else lightColorScheme(), FontSettings()) {
                            Box(Modifier.width(280.dp)) { sidebarNavItemRow(item) }
                        }
                    }
                    icon = onNodeWithTag(sidebarNavIconTag(item), useUnmergedTree = true).captureToImage().toPixelMap()
                }

                assertTrue(icon!!.hasInkOf(type.hue.colors(isDark).fill), "$type icon, isDark=$isDark")
            }
        }
    }

    @Test
    fun `session rows are as tall as nav rows at every font size, hovered or not`() {
        val heights = FontSize.entries.associateWith { fontSize -> rowHeights(fontSize) }

        val mismatched = heights.filterValues { rows -> rows.max() - rows.min() > 0.5f }
        assertEquals(emptyMap<FontSize, List<Float>>(), mismatched, "nav, session, hovered session heights: $heights")
    }

    private fun rowHeights(fontSize: FontSize): List<Float> {
        var heights = emptyList<Float>()
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings(fontSize = fontSize)) {
                    Column(Modifier.width(280.dp)) {
                        Box(Modifier.testTag(NAV_ROW)) {
                            sidebarNavItemRow(
                                SidebarNavItem(
                                    id = "chat",
                                    labelRes = "chat.new",
                                    type = AppColors.ContentType.CHAT,
                                    isSelected = false,
                                    onClick = {},
                                ),
                            )
                        }
                        listOf(SESSION_ROW to false, HOVERED_SESSION_ROW to true).forEach { (tag, hovered) ->
                            Box(Modifier.testTag(tag)) {
                                sessionDrawerItemContent(
                                    session = ChatSession(id = tag, title = "Quarterly planning notes"),
                                    isSelected = false,
                                    isChatInProgress = false,
                                    isHovered = hovered,
                                    onResumeSession = {},
                                    onMenuClick = {},
                                )
                            }
                        }
                    }
                }
            }

            heights = listOf(NAV_ROW, SESSION_ROW, HOVERED_SESSION_ROW).map { tag ->
                onNodeWithTag(tag).getUnclippedBoundsInRoot().height.value
            }
        }
        return heights
    }

    private companion object {
        const val NAV_ROW = "navRow"
        const val SESSION_ROW = "sessionRow"
        const val HOVERED_SESSION_ROW = "hoveredSessionRow"
    }
}
