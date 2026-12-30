/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.ui.window.FrameWindowScope
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.config.AppConfig
import io.askimo.core.config.FeatureFlags
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.util.AskimoHome
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.shell.menu.AgentMenuActions
import io.askimo.ui.shell.menu.AwtMenuSection
import io.askimo.ui.shell.menu.MenuEntry
import io.askimo.ui.shell.menu.agentEditMenuEntries
import io.askimo.ui.shell.menu.agentFileMenuEntries
import io.askimo.ui.shell.menu.agentGitMenuEntries
import io.askimo.ui.shell.menu.agentRunMenuEntries
import io.askimo.ui.shell.menu.agentViewMenuEntries
import io.askimo.ui.util.Platform
import java.awt.Desktop
import java.awt.Frame
import java.awt.Menu
import java.awt.MenuBar
import java.awt.MenuItem
import java.awt.MenuShortcut
import java.awt.Window
import java.awt.event.KeyEvent
import java.net.URI

internal val AppMode.newConversationMenuKey: String
    get() = when (this) {
        AppMode.CHAT -> "chat.new"
        AppMode.AGENT -> "menu.new.agent.conversation"
    }

/**
 * The main window's menu bar. Agent windows create their own [WindowMenuBar].
 */
object NativeMenuBar : WindowMenuBar(isMainWindow = true)

/**
 * Native menu bar for one window, with its own item-update state so windows never overwrite each other.
 * - macOS: each window's frame carries its own menu bar; the system shows the active window's one.
 * - Windows/Linux: Native AWT menu bar is disabled (Compose UI handles actions)
 *
 * Only the main window ([isMainWindow]) installs the macOS About and Quit handlers, which are app-wide.
 */
open class WindowMenuBar(private val isMainWindow: Boolean = false) {
    private var updateSidebarMenuItem: ((Boolean) -> Unit)? = null

    private fun menuLabel(key: String, vararg args: Any): String = LocalizationManager.getString(key, *args)

    fun updateSidebarMenuLabel(isSidebarExpanded: Boolean) {
        updateSidebarMenuItem?.invoke(isSidebarExpanded)
    }

    private var updatePlansMenuItem: ((Boolean) -> Unit)? = null
    private var updateSkillsMenuItem: ((Boolean) -> Unit)? = null
    private var updateProjectsMenuItem: ((Boolean) -> Unit)? = null
    private var updateResourceCollectionsMenuItem: ((Boolean) -> Unit)? = null

    fun updatePlansMenuLabel(isVisible: Boolean) {
        updatePlansMenuItem?.invoke(isVisible)
    }

    fun updateSkillsMenuLabel(isVisible: Boolean) {
        updateSkillsMenuItem?.invoke(isVisible)
    }

    fun updateProjectsMenuLabel(isVisible: Boolean) {
        updateProjectsMenuItem?.invoke(isVisible)
    }

    fun updateResourceCollectionsMenuLabel(isVisible: Boolean) {
        updateResourceCollectionsMenuItem?.invoke(isVisible)
    }

    // Kept across menu rebuilds so new Agent items start with the current state.
    private var agentMenuState = AgentMenuState()
    private var agentMenuSections: List<AwtMenuSection> = emptyList()
    private val agentMenuLabel: (String) -> String = { key -> menuLabel(key) }

    /** Refreshes the Agent items (enabled and checked states, Switch Workspace) from the window's Agent view. */
    fun updateAgentMenu(state: AgentMenuState) {
        agentMenuState = state
        agentMenuSections.forEach { it.update(state) }
    }

    fun setup(
        frameWindowScope: FrameWindowScope,
        onShowAbout: () -> Unit,
        onNewChat: () -> Unit,
        onNewProject: () -> Unit,
        onSearchInSessions: () -> Unit,
        onShowSettings: () -> Unit,
        onCheckForUpdates: () -> Unit,
        onToggleFullScreen: () -> Unit,
        onNavigateToDiscover: () -> Unit,
        onToggleSidebar: (() -> Unit)?,
        onInvalidateCaches: () -> Unit,
        onExportBackup: () -> Unit,
        onImportBackup: () -> Unit,
        onShowGettingStarted: () -> Unit,
        onOpenTerminal: () -> Unit,
        onClearPreferences: () -> Unit = {},
        onClearAccountPreferences: () -> Unit = {},
        onTogglePlans: (() -> Unit)? = null,
        onToggleAgents: (() -> Unit)? = null,
        onToggleProjects: (() -> Unit)? = null,
        onToggleResourceCollections: (() -> Unit)? = null,
        isPlansVisible: Boolean = true,
        isAgentsVisible: Boolean = true,
        isProjectsVisible: Boolean = true,
        isResourceCollectionsVisible: Boolean = true,
        isFullScreen: Boolean = false,
        onShowSystemDiagnostics: () -> Unit = {},
        onNavigateToBookmarks: () -> Unit,
        onSupportAskimo: () -> Unit = {},
        onShareFeedback: () -> Unit = {},
        onShowKeyboardShortcuts: () -> Unit = {},
        mode: AppMode = AppMode.CHAT,
        agent: AgentMenuActions? = null,
        onNewAgentWindow: (() -> Unit)? = null,
        onQuitRequest: (() -> Unit)? = null,
    ) {
        val window = frameWindowScope.window

        // Use native AWT menu bar only on macOS to avoid CJK glyph issues on some platforms.
        if (Platform.isMac) {
            setupAWTMenuBar(
                window,
                onShowAbout,
                onNewChat,
                onNewProject,
                onSearchInSessions,
                onShowSettings,
                onCheckForUpdates,
                onToggleFullScreen,
                onNavigateToDiscover,
                onToggleSidebar,
                onInvalidateCaches,
                onExportBackup,
                onImportBackup,
                onShowGettingStarted,
                onOpenTerminal,
                onClearPreferences,
                onClearAccountPreferences,
                onTogglePlans,
                onToggleAgents,
                onToggleProjects,
                onToggleResourceCollections,
                isPlansVisible,
                isAgentsVisible,
                isProjectsVisible,
                isResourceCollectionsVisible,
                isFullScreen,
                onShowSystemDiagnostics,
                onNavigateToBookmarks,
                onSupportAskimo,
                onShareFeedback,
                onShowKeyboardShortcuts,
                mode,
                agent,
                onNewAgentWindow,
            )

            // Register About handler in the macOS application menu.
            if (isMainWindow) setupMacAboutHandler(onShowAbout)
            if (isMainWindow && onQuitRequest != null) setupMacQuitHandler(onQuitRequest)
        }
    }

    /** Adds a section of Agent items at the end of [menu], filled from the current state. */
    private fun MutableList<AwtMenuSection>.addAgentSection(menu: Menu, build: (AgentMenuState) -> List<MenuEntry>) {
        val section = AwtMenuSection(menu, menu.itemCount, build)
        section.update(agentMenuState)
        add(section)
    }

    private fun setupMacAboutHandler(onShowAbout: () -> Unit) {
        try {
            if (Desktop.isDesktopSupported()) {
                val desktop = Desktop.getDesktop()

                // Set About handler (appears in app menu on macOS)
                if (desktop.isSupported(Desktop.Action.APP_ABOUT)) {
                    desktop.setAboutHandler { onShowAbout() }
                }
            }
        } catch (_: Exception) {
        }
    }

    /** Routes Cmd+Q, the app menu's Quit and the Dock's Quit to [onQuitRequest], which may ask first. */
    private fun setupMacQuitHandler(onQuitRequest: () -> Unit) {
        try {
            if (Desktop.isDesktopSupported()) {
                val desktop = Desktop.getDesktop()
                if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
                    desktop.setQuitHandler { _, response ->
                        response.cancelQuit()
                        onQuitRequest()
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun setupAWTMenuBar(
        window: Window,
        onShowAbout: () -> Unit,
        onNewChat: () -> Unit,
        onNewProject: () -> Unit,
        onSearchInSessions: () -> Unit,
        onShowSettings: () -> Unit,
        onCheckForUpdates: () -> Unit,
        onToggleFullScreen: () -> Unit,
        onNavigateToDiscover: () -> Unit,
        onToggleSidebar: (() -> Unit)?,
        onInvalidateCaches: () -> Unit,
        onExportBackup: () -> Unit,
        onImportBackup: () -> Unit,
        onShowGettingStarted: () -> Unit,
        onOpenTerminal: () -> Unit,
        onClearPreferences: () -> Unit,
        onClearAccountPreferences: () -> Unit,
        onTogglePlans: (() -> Unit)?,
        onToggleSkills: (() -> Unit)?,
        onToggleProjects: (() -> Unit)?,
        onToggleResourceCollections: (() -> Unit)?,
        isPlansVisible: Boolean,
        isSkillsVisible: Boolean,
        isProjectsVisible: Boolean,
        isResourceCollectionsVisible: Boolean,
        isFullScreen: Boolean,
        onShowSystemDiagnostics: () -> Unit,
        onNavigateToBookmarks: () -> Unit,
        onSupportAskimo: () -> Unit,
        onShareFeedback: () -> Unit,
        onShowKeyboardShortcuts: () -> Unit,
        mode: AppMode,
        agent: AgentMenuActions?,
        onNewAgentWindow: (() -> Unit)?,
    ) {
        if (window !is Frame) return

        val menuBar = MenuBar()
        val sections = mutableListOf<AwtMenuSection>()

        val fileMenu = Menu(menuLabel("menu.file"))

        val newChatItem = MenuItem(
            menuLabel(mode.newConversationMenuKey),
            MenuShortcut(KeyEvent.VK_N),
        )
        newChatItem.addActionListener {
            onNewChat()
        }
        fileMenu.add(newChatItem)

        if (onNewAgentWindow != null) {
            val newAgentWindowItem = MenuItem(menuLabel("menu.new.agent.window"))
            newAgentWindowItem.addActionListener { onNewAgentWindow() }
            fileMenu.add(newAgentWindowItem)
        }

        if (mode == AppMode.CHAT) {
            val newProjectItem = MenuItem(
                menuLabel("menu.new.project"),
                MenuShortcut(KeyEvent.VK_N, true), // Shift+Ctrl+N (or Shift+Cmd+N on Mac)
            )
            newProjectItem.addActionListener {
                onNewProject()
            }
            fileMenu.add(newProjectItem)
        }

        fileMenu.addSeparator()

        if (agent != null) {
            sections.addAgentSection(fileMenu) { agentFileMenuEntries(it, agent, agentMenuLabel) }
            fileMenu.addSeparator()
        }

        if (mode == AppMode.CHAT) {
            val searchSessionsItem = MenuItem(
                menuLabel("menu.search.sessions"),
                MenuShortcut(KeyEvent.VK_F, true), // Shift+Ctrl+F (or Shift+Cmd+F on Mac)
            )
            searchSessionsItem.addActionListener {
                onSearchInSessions()
            }
            fileMenu.add(searchSessionsItem)
            fileMenu.addSeparator()
        }

        val exportBackupItem = MenuItem(
            menuLabel("menu.export.backup"),
            MenuShortcut(KeyEvent.VK_E, true), // Shift+Ctrl+E (or Shift+Cmd+E on Mac)
        )
        exportBackupItem.addActionListener {
            onExportBackup()
        }
        fileMenu.add(exportBackupItem)

        val importBackupItem = MenuItem(
            menuLabel("menu.import.backup"),
            MenuShortcut(KeyEvent.VK_I, true), // Shift+Ctrl+I (or Shift+Cmd+I on Mac)
        )
        importBackupItem.addActionListener {
            onImportBackup()
        }
        fileMenu.add(importBackupItem)

        fileMenu.addSeparator()

        val invalidateCachesItem = MenuItem(
            menuLabel("menu.invalidate.caches"),
        )
        invalidateCachesItem.addActionListener {
            onInvalidateCaches()
        }
        fileMenu.add(invalidateCachesItem)

        val clearPreferencesItem = MenuItem(
            menuLabel("menu.clear.preferences"),
        )
        clearPreferencesItem.addActionListener {
            onClearPreferences()
        }
        fileMenu.add(clearPreferencesItem)

        fileMenu.addSeparator()

        val settingsItem = MenuItem(
            menuLabel("settings.title"),
            MenuShortcut(KeyEvent.VK_COMMA),
        )
        settingsItem.addActionListener {
            onShowSettings()
        }
        fileMenu.add(settingsItem)

        menuBar.add(fileMenu)

        // Edit only holds Agent items until Cut/Copy/Paste are added for both modes.
        if (agent != null) {
            val editMenu = Menu(menuLabel("menu.edit"))
            sections.addAgentSection(editMenu) { agentEditMenuEntries(it, agent, agentMenuLabel) }
            menuBar.add(editMenu)
        }

        val viewMenu = Menu(menuLabel("menu.view"))

        val appearanceMenu = Menu(menuLabel("menu.view.appearance"))

        val systemThemeItem = MenuItem("")
        val lightThemeItem = MenuItem("")
        val darkThemeItem = MenuItem("")

        // Helper function to update all theme menu items
        fun updateThemeMenuItems() {
            val currentTheme = ThemePreferences.themeMode.value
            systemThemeItem.label = (if (currentTheme == ThemeMode.SYSTEM) "✓ " else "  ") +
                menuLabel("menu.view.appearance.system")
            lightThemeItem.label = (if (currentTheme == ThemeMode.LIGHT) "✓ " else "  ") +
                menuLabel("menu.view.appearance.light")
            darkThemeItem.label = (if (currentTheme == ThemeMode.DARK) "✓ " else "  ") +
                menuLabel("menu.view.appearance.dark")
        }

        // Initialize labels
        updateThemeMenuItems()

        systemThemeItem.addActionListener {
            ThemePreferences.setThemeMode(ThemeMode.SYSTEM)
            updateThemeMenuItems()
        }
        appearanceMenu.add(systemThemeItem)

        lightThemeItem.addActionListener {
            ThemePreferences.setThemeMode(ThemeMode.LIGHT)
            updateThemeMenuItems()
        }
        appearanceMenu.add(lightThemeItem)

        darkThemeItem.addActionListener {
            ThemePreferences.setThemeMode(ThemeMode.DARK)
            updateThemeMenuItems()
        }
        appearanceMenu.add(darkThemeItem)

        viewMenu.add(appearanceMenu)

        // Separator after Appearance group
        viewMenu.addSeparator()

        if (agent != null) {
            sections.addAgentSection(viewMenu) { agentViewMenuEntries(it, agent, agentMenuLabel) }
            viewMenu.addSeparator()
        }

        // Discover — standalone menu item
        val discoverItemGo = MenuItem(
            menuLabel("menu.view.discover"),
            MenuShortcut(KeyEvent.VK_D),
        )
        discoverItemGo.addActionListener { onNavigateToDiscover() }
        viewMenu.add(discoverItemGo)

        if (FeatureFlags.arePlansEnabled && onTogglePlans != null) {
            val plansToggleItem = MenuItem("")
            val updatePlansMenuItemFunc: (Boolean) -> Unit = { visible ->
                plansToggleItem.label = (if (visible) "✓ " else "  ") +
                    menuLabel("menu.view.plans")
            }
            updatePlansMenuItem = updatePlansMenuItemFunc
            updatePlansMenuItemFunc(isPlansVisible)
            plansToggleItem.addActionListener { onTogglePlans() }
            viewMenu.add(plansToggleItem)
        }

        if (FeatureFlags.areAgentsEnabled && onToggleSkills != null) {
            val skillsToggleItem = MenuItem("")
            val updateSkillsMenuItemFunc: (Boolean) -> Unit = { visible ->
                skillsToggleItem.label = (if (visible) "✓ " else "  ") +
                    menuLabel("menu.view.agents.sidebar")
            }
            updateSkillsMenuItem = updateSkillsMenuItemFunc
            updateSkillsMenuItemFunc(isSkillsVisible)
            skillsToggleItem.addActionListener { onToggleSkills() }
            viewMenu.add(skillsToggleItem)
        }

        if (FeatureFlags.areProjectsEnabled && onToggleProjects != null) {
            val projectsToggleItem = MenuItem("")
            val updateProjectsMenuItemFunc: (Boolean) -> Unit = { visible ->
                projectsToggleItem.label = (if (visible) "✓ " else "  ") +
                    menuLabel("menu.view.projects")
            }
            updateProjectsMenuItem = updateProjectsMenuItemFunc
            updateProjectsMenuItemFunc(isProjectsVisible)
            projectsToggleItem.addActionListener { onToggleProjects() }
            viewMenu.add(projectsToggleItem)
        }

        if (onToggleResourceCollections != null) {
            val resourceCollectionsToggleItem = MenuItem("")
            val updateResourceCollectionsMenuItemFunc: (Boolean) -> Unit = { visible ->
                resourceCollectionsToggleItem.label = (if (visible) "✓ " else "  ") +
                    menuLabel("resourcecollections.title")
            }
            updateResourceCollectionsMenuItem = updateResourceCollectionsMenuItemFunc
            updateResourceCollectionsMenuItemFunc(isResourceCollectionsVisible)
            resourceCollectionsToggleItem.addActionListener { onToggleResourceCollections.invoke() }
            viewMenu.add(resourceCollectionsToggleItem)
        }

        viewMenu.addSeparator()

        // Agent windows have no sidebar.
        if (onToggleSidebar != null) {
            val toggleSidebarItem = MenuItem("")

            val updateSidebarMenuItemFunc: (Boolean) -> Unit = { isSidebarExpanded ->
                toggleSidebarItem.label = if (isSidebarExpanded) {
                    menuLabel("menu.view.hide.sidebar")
                } else {
                    menuLabel("menu.view.show.sidebar")
                }
            }

            updateSidebarMenuItem = updateSidebarMenuItemFunc

            updateSidebarMenuItemFunc(true)

            toggleSidebarItem.addActionListener {
                onToggleSidebar()
            }
            viewMenu.add(toggleSidebarItem)
        } else {
            updateSidebarMenuItem = null
        }

        val fullScreenItem = MenuItem(
            if (isFullScreen) {
                menuLabel("menu.view.exit.fullscreen")
            } else {
                menuLabel("menu.view.fullscreen")
            },
        )
        fullScreenItem.addActionListener {
            onToggleFullScreen()
        }
        viewMenu.add(fullScreenItem)

        // Bookmarks — navigate to the global Bookmarks view
        viewMenu.addSeparator()
        val bookmarksItem = MenuItem(
            menuLabel("menu.view.bookmarks"),
            MenuShortcut(KeyEvent.VK_B, true), // Shift+Cmd+B on Mac, Shift+Ctrl+B on others
        )
        bookmarksItem.addActionListener { onNavigateToBookmarks() }
        viewMenu.add(bookmarksItem)

        menuBar.add(viewMenu)

        if (agent != null) {
            val gitMenu = Menu(menuLabel("menu.git"))
            sections.addAgentSection(gitMenu) { agentGitMenuEntries(it, agent, agentMenuLabel) }
            menuBar.add(gitMenu)
        }

        val quickRunActions = agent?.quickRuns
        if (quickRunActions != null) {
            val runMenu = Menu(menuLabel("menu.run"))
            sections.addAgentSection(runMenu) { agentRunMenuEntries(it, agent, quickRunActions, agentMenuLabel) }
            menuBar.add(runMenu)
        }

        // Terminal Menu
        val terminalMenu = Menu(menuLabel("menu.terminal"))

        val newTerminalItem = MenuItem(
            menuLabel("menu.terminal.new"),
            MenuShortcut(KeyEvent.VK_T, true), // Shift+Ctrl+T (or Shift+Cmd+T on Mac)
        )
        newTerminalItem.addActionListener {
            onOpenTerminal()
        }
        terminalMenu.add(newTerminalItem)

        menuBar.add(terminalMenu)

        // Help Menu
        val helpMenu = Menu(menuLabel("menu.help"))

        val docsItem = MenuItem(menuLabel("menu.documentation"))
        docsItem.addActionListener {
            val _ = runCatching {
                if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/"))
            }
        }
        helpMenu.add(docsItem)

        // Getting started
        val gettingStartedItem = MenuItem(menuLabel("menu.help.gettingstarted"))
        gettingStartedItem.addActionListener {
            onShowGettingStarted()
        }
        helpMenu.add(gettingStartedItem)

        // Share Feedback — opens the inline feedback dialog
        val shareFeedbackItem = MenuItem(menuLabel("system.share.feedback"))
        shareFeedbackItem.addActionListener {
            onShareFeedback()
        }
        helpMenu.add(shareFeedbackItem)

        helpMenu.addSeparator()

        // Release Notes
        val releaseNotesItem = MenuItem(menuLabel("menu.help.release.notes"))
        releaseNotesItem.addActionListener {
            val _ = runCatching {
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop()
                        .browse(URI("https://$DOMAIN/docs/changelogs/"))
                }
            }
        }
        helpMenu.add(releaseNotesItem)

        // Forum & Help — community Q&A and help section
        val forumItem = MenuItem(menuLabel("menu.help.forum"))
        forumItem.addActionListener {
            val _ = runCatching {
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().browse(URI("https://$DOMAIN/forum/section/?s=help"))
                }
            }
        }
        helpMenu.add(forumItem)

        // Support Askimo — opens the star/share prompt (star + share in one place)
        val supportAskimoItem = MenuItem(menuLabel("menu.help.support.askimo"))
        supportAskimoItem.addActionListener { onSupportAskimo() }
        helpMenu.add(supportAskimoItem)

        helpMenu.addSeparator()

        // Check for Updates
        val checkUpdatesItem = MenuItem(menuLabel("menu.help.check.updates"))
        checkUpdatesItem.addActionListener {
            onCheckForUpdates()
        }
        helpMenu.add(checkUpdatesItem)

        // Open Model Capabilities File
        val modelCapabilitiesItem = MenuItem(menuLabel("menu.help.model.capabilities"))
        modelCapabilitiesItem.addActionListener {
            val _ = runCatching {
                val file = AskimoHome.base().resolve("model-capabilities-cache.json").toFile()
                if (file.exists() && Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(file)
                }
            }
        }
        helpMenu.add(modelCapabilitiesItem)

        // System Diagnostics — live CPU/memory and session telemetry
        val systemDiagnosticsItem = MenuItem(menuLabel("menu.help.diagnostics"))
        systemDiagnosticsItem.addActionListener {
            onShowSystemDiagnostics()
        }
        helpMenu.add(systemDiagnosticsItem)

        // Clear Account Preferences (Developer Tools — only shown when developer mode is active)
        val devConfig = AppConfig.developer
        if (devConfig.isEnabled && devConfig.isActive) {
            val clearAccountPrefsItem = MenuItem(menuLabel("menu.dev.clear.account.preferences"))
            clearAccountPrefsItem.addActionListener {
                onClearAccountPreferences()
            }
            helpMenu.add(clearAccountPrefsItem)
        }

        helpMenu.addSeparator()

        // Keyboard Shortcuts — quick-access cheat sheet popup
        val keyboardShortcutsItem = MenuItem(
            menuLabel("menu.help.shortcuts"),
            MenuShortcut(KeyEvent.VK_SLASH),
        )
        keyboardShortcutsItem.addActionListener {
            onShowKeyboardShortcuts()
        }
        helpMenu.add(keyboardShortcutsItem)

        val aboutItem = MenuItem(menuLabel("menu.about"))
        aboutItem.addActionListener {
            onShowAbout()
        }
        helpMenu.add(aboutItem)

        menuBar.add(helpMenu)

        // Set the native menu bar
        window.menuBar = menuBar
        agentMenuSections = sections
    }
}
