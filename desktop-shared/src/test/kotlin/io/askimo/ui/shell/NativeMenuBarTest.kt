/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.FrameWindowScope
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.common.AppMode
import io.askimo.ui.shell.menu.AgentMenuActions
import io.askimo.ui.util.Platform
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.Menu
import java.awt.MenuItem
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent

@AskimoTestHome
class NativeMenuBarTest {
    private fun text(key: String) = LocalizationManager.getString(key)

    @Test
    fun `native menus update independently and dispatch actions`() {
        assumeTrue(Platform.isMac && !GraphicsEnvironment.isHeadless())
        EventQueue.invokeAndWait {
            val first = ComposeWindow()
            val second = ComposeWindow()
            try {
                var newChats = 0
                var resourceToggles = 0
                val firstBar = WindowMenuBar()
                val secondBar = WindowMenuBar()
                firstBar.install(first, AppMode.CHAT, onNewChat = { newChats++ }, onToggleResources = { resourceToggles++ })
                secondBar.install(second, AppMode.CHAT)

                val newChatItem = first.menuBar.menu("menu.file").item("chat.new")
                assertEquals(KeyEvent.VK_N, newChatItem.shortcut.key)
                newChatItem.click()
                assertEquals(1, newChats)
                val view = first.menuBar.menu("menu.view")
                val resourceItem = (0 until view.itemCount).map { view.getItem(it) }
                    .single { it.label.endsWith(text("resourcecollections.title")) }
                assertEquals("✓ ${text("resourcecollections.title")}", resourceItem.label)
                resourceItem.click()
                assertEquals(1, resourceToggles)
                firstBar.updateResourceCollectionsMenuLabel(false)
                assertEquals("  ${text("resourcecollections.title")}", resourceItem.label)
                firstBar.updateSidebarMenuLabel(false)
                assertTrue(first.menuBar.menu("menu.view").hasItem("menu.view.show.sidebar"))
                assertTrue(second.menuBar.menu("menu.view").hasItem("menu.view.hide.sidebar"))
            } finally {
                first.dispose()
                second.dispose()
            }
        }
    }

    @Test
    fun `agent native sections rebuild when state changes`() {
        assumeTrue(Platform.isMac && !GraphicsEnvironment.isHeadless())
        EventQueue.invokeAndWait {
            val window = ComposeWindow()
            try {
                val bar = WindowMenuBar()
                bar.install(window, AppMode.AGENT, agent = AgentMenuActions(onCommand = {}, onOpenWorkspace = {}))
                val file = window.menuBar.menu("menu.file")
                assertFalse(file.hasItem("menu.new.project"))
                assertFalse(file.item("menu.close.tab").isEnabled)
                bar.updateAgentMenu(AgentMenuState(hasActiveTab = true))
                assertTrue(file.item("menu.close.tab").isEnabled)
                assertEquals(text("menu.edit"), window.menuBar.getMenu(1).label)
                bar.install(window, AppMode.AGENT, agent = AgentMenuActions(onCommand = {}, onOpenWorkspace = {}))
                assertTrue(window.menuBar.menu("menu.file").item("menu.close.tab").isEnabled)
            } finally {
                window.dispose()
            }
        }
    }

    private fun WindowMenuBar.install(
        window: ComposeWindow,
        mode: AppMode,
        agent: AgentMenuActions? = null,
        onNewChat: () -> Unit = {},
        onToggleResources: (() -> Unit)? = null,
    ) {
        val scope = mock<FrameWindowScope>()
        whenever(scope.window).thenReturn(window)
        setup(
            frameWindowScope = scope,
            onShowAbout = {},
            onNewChat = onNewChat,
            onNewProject = {},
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
            onToggleResourceCollections = onToggleResources,
            onNavigateToBookmarks = {},
            mode = mode,
            agent = agent,
        )
    }

    private fun java.awt.MenuBar.menu(key: String): Menu = (0 until menuCount).map { getMenu(it) }.single { it.label == text(key) }

    private fun Menu.hasItem(key: String) = (0 until itemCount).any { getItem(it).label == text(key) }

    private fun Menu.item(key: String): MenuItem = (0 until itemCount).map { getItem(it) }.single { it.label == text(key) }

    private fun MenuItem.click() {
        val event = ActionEvent(this, ActionEvent.ACTION_PERFORMED, actionCommand)
        actionListeners.forEach { it.actionPerformed(event) }
    }
}
