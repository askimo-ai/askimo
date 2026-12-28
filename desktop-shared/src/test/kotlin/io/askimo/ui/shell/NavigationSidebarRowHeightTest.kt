/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.askimo.core.chat.domain.ChatSession
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.FontSize
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class NavigationSidebarRowHeightTest {
    @Test
    fun `nav items use explicit hues and stable fallback hues`() {
        val explicit = SidebarNavItem(
            id = "projects",
            labelRes = "project.title",
            icon = Icons.AutoMirrored.Filled.Chat,
            isSelected = true,
            selectionHue = AppColors.CategoricalHue.BLUE,
            onClick = {},
        )
        val fallback = SidebarNavItem(
            id = "custom-section",
            labelRes = "custom.title",
            icon = Icons.AutoMirrored.Filled.Chat,
            isSelected = true,
            onClick = {},
        )

        assertEquals(AppColors.CategoricalHue.BLUE, sidebarNavSelectionHue(explicit))
        assertEquals(
            AppColors.CategoricalHue.forKey("custom-section"),
            sidebarNavSelectionHue(fallback),
        )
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
                                    icon = Icons.AutoMirrored.Filled.Chat,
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
