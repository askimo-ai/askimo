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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.shell.menu.AgentMenuActions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class ComposeTopMenuBarTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `chat file actions close the menu and invoke the chosen callback`() = runComposeUiTest {
        val actions = mutableListOf<String>()
        showMenu(onNewChat = { actions += "chat" }, onNewProject = { actions += "project" })

        onNodeWithText(text("menu.edit")).assertDoesNotExist()
        onNodeWithText(text("menu.file")).performClick()
        onNodeWithText(text("menu.new.project")).performClick()
        onNodeWithText(text("menu.new.project")).assertDoesNotExist()
        onNodeWithText(text("menu.file")).performClick()
        onNodeWithText(text("chat.new")).performClick()
        assertEquals(listOf("project", "chat"), actions)
    }

    @Test
    fun `agent menu responds to changing workspace state and omits chat-only actions`() = runComposeUiTest {
        var state by mutableStateOf(AgentMenuState())
        val commands = mutableListOf<AgentShellCommand>()
        val actions = AgentMenuActions(onCommand = commands::add, onOpenWorkspace = {})
        showMenu(mode = AppMode.AGENT, agent = actions, agentState = { state })

        onNodeWithText(text("menu.file")).performClick()
        onNodeWithText(text("menu.new.project")).assertDoesNotExist()
        onNodeWithText(text("menu.close.tab")).assertIsNotEnabled()
        runOnIdle { state = state.copy(hasActiveTab = true) }
        onNodeWithText(text("menu.close.tab")).performClick()
        assertEquals(listOf(AgentShellCommand.CLOSE_TAB), commands)
        onNodeWithText(text("menu.close.tab")).assertDoesNotExist()
        onNodeWithText(text("menu.edit")).assertExists()
        onNodeWithText(text("menu.git")).assertExists()
        onNodeWithText(text("menu.run")).assertDoesNotExist()
    }

    @Test
    fun `view and help actions close their menus and invoke callbacks`() = runComposeUiTest {
        val actions = mutableListOf<String>()
        showMenu(onToggleResources = { actions += "resources" }, onAbout = { actions += "about" })

        onNodeWithText(text("menu.view")).performClick()
        onNodeWithText(text("resourcecollections.title")).performClick()
        onNodeWithText(text("resourcecollections.title")).assertDoesNotExist()
        onNodeWithText(text("menu.help")).performClick()
        onNodeWithText(text("menu.about")).performClick()
        onNodeWithText(text("menu.about")).assertDoesNotExist()
        assertEquals(listOf("resources", "about"), actions)
    }

    private fun ComposeUiTest.showMenu(
        mode: AppMode = AppMode.CHAT,
        agent: AgentMenuActions? = null,
        agentState: () -> AgentMenuState = { AgentMenuState() },
        onNewChat: () -> Unit = {},
        onNewProject: () -> Unit = {},
        onToggleResources: () -> Unit = {},
        onAbout: () -> Unit = {},
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                composeTopMenuBar(
                    onShowAbout = onAbout,
                    onNewChat = onNewChat,
                    onNewProject = onNewProject,
                    onSearchInSessions = {},
                    onShowSettings = {},
                    onCheckForUpdates = {},
                    onToggleFullScreen = {},
                    onNavigateToDiscover = {},
                    onToggleSidebar = {},
                    onInvalidateCaches = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onShowGettingStarted = {},
                    onOpenTerminal = {},
                    onClearPreferences = {},
                    onTogglePlans = {},
                    onToggleAgents = {},
                    onToggleProjects = {},
                    onToggleResourceCollections = onToggleResources,
                    isPlansVisible = true,
                    isAgentsVisible = true,
                    isProjectsVisible = true,
                    isResourceCollectionsVisible = true,
                    isFullScreen = false,
                    onShowSystemDiagnostics = {},
                    onNavigateToBookmarks = {},
                    onSupportAskimo = {},
                    onShareFeedback = {},
                    onShowKeyboardShortcuts = {},
                    isSidebarExpanded = true,
                    onExit = {},
                    mode = mode,
                    agent = agent,
                    agentMenuState = agentState(),
                )
            }
        }
    }
}
