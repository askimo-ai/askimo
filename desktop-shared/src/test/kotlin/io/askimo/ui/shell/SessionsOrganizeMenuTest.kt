/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.chat.domain.Label
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.session.SessionGroupOption
import io.askimo.ui.session.SessionSortOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class SessionsOrganizeMenuTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `sort and group selections call back and close the menu`() = runComposeUiTest {
        var sort: SessionSortOption? = null
        var group: SessionGroupOption? = null
        showMenu(onSort = { sort = it }, onGroup = { group = it })

        openMenu()
        onNodeWithText(text("sidebar.sessions.sortBy")).performClick()
        onNodeWithText(text("sidebar.sessions.sort.titleAsc")).performClick()
        onNodeWithText(text("sidebar.sessions.sortBy")).assertDoesNotExist()
        assertEquals(SessionSortOption.TITLE_ASC, sort)

        openMenu()
        onNodeWithText(text("sidebar.sessions.groupBy")).performClick()
        onNodeWithText(text("sidebar.sessions.group.byDate")).performClick()
        onNodeWithText(text("sidebar.sessions.groupBy")).assertDoesNotExist()
        assertEquals(SessionGroupOption.BY_DATE, group)
    }

    @Test
    fun `label toggles keep the menu open while clear closes it`() = runComposeUiTest {
        val toggled = mutableListOf<String>()
        var cleared = 0
        showMenu(onToggleLabel = { toggled += it }, onClear = { cleared++ })

        openMenu()
        onNodeWithText(text("sidebar.sessions.filterByLabel")).performClick()
        onNodeWithText("Work").performClick()
        onNodeWithText("Work").assertExists().performClick()
        assertEquals(listOf("work", "work"), toggled)
        onNodeWithText(text("sidebar.sessions.filterByLabel.all")).performClick()
        onNodeWithText(text("sidebar.sessions.filterByLabel")).assertDoesNotExist()
        assertEquals(1, cleared)
    }

    @Test
    fun `selection mode closes the menu before invoking its callback`() = runComposeUiTest {
        var toggles = 0
        showMenu(onToggleSelection = { toggles++ })
        openMenu()
        onNodeWithText(text("sidebar.sessions.select")).performClick()
        onNodeWithText(text("sidebar.sessions.select")).assertDoesNotExist()
        assertEquals(1, toggles)
    }

    private fun ComposeUiTest.openMenu() {
        onNodeWithContentDescription(text("sidebar.sessions.organize.tooltip")).performClick()
    }

    private fun ComposeUiTest.showMenu(
        onSort: (SessionSortOption) -> Unit = {},
        onGroup: (SessionGroupOption) -> Unit = {},
        onToggleSelection: () -> Unit = {},
        onToggleLabel: (String) -> Unit = {},
        onClear: () -> Unit = {},
    ) {
        setContent {
            var selectedLabels by mutableStateOf(emptySet<String>())
            askimoTheme(lightColorScheme(), FontSettings()) {
                sessionsOrganizeMenu(
                    sortOption = SessionSortOption.LAST_UPDATED,
                    onSelectSort = onSort,
                    groupOption = SessionGroupOption.NONE,
                    onSelectGroup = onGroup,
                    selectionMode = false,
                    onToggleSelectionMode = onToggleSelection,
                    allLabels = listOf(Label(id = "work", name = "Work", color = "#FF0000")),
                    selectedLabelFilterIds = selectedLabels,
                    onToggleLabelFilter = {
                        selectedLabels = if (it in selectedLabels) selectedLabels - it else selectedLabels + it
                        onToggleLabel(it)
                    },
                    onClearLabelFilter = {
                        selectedLabels = emptySet()
                        onClear()
                    },
                )
            }
        }
    }
}
