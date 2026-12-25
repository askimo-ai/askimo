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
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePreferences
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
 * Native menu bar handler that provides OS-specific menu implementations.
 * - macOS: Uses system/native menu bar at the top of screen
 * - Windows/Linux: Native AWT menu bar is disabled (Compose UI handles actions)
 */
object NativeMenuBar {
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

    // Kept across menu rebuilds so a new Edit menu starts with the current state.
    private var isEditorFindEnabled = false
    private var editorFindMenuItems: List<MenuItem> = emptyList()

    /** Enables Find and Replace only while the Agent editor shows a file they can search. */
    fun updateEditorFindMenuItems(enabled: Boolean) {
        isEditorFindEnabled = enabled
        editorFindMenuItems.forEach { it.isEnabled = enabled }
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
        onToggleSidebar: () -> Unit,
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
        onNavigateToChat: (() -> Unit)? = null,
        onNavigateToAgents: (() -> Unit)? = null,
        mode: AppMode = AppMode.CHAT,
        onFind: () -> Unit = {},
        onReplace: () -> Unit = {},
        onFindInFiles: () -> Unit = {},
        onReplaceInFiles: () -> Unit = {},
        onGoToFile: () -> Unit = {},
        onGoToDefinition: () -> Unit = {},
        onFindUsages: () -> Unit = {},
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
                onNavigateToChat,
                onNavigateToAgents,
                mode,
                onFind,
                onReplace,
                onFindInFiles,
                onReplaceInFiles,
                onGoToFile,
                onGoToDefinition,
                onFindUsages,
            )

            // Register About handler in the macOS application menu.
            setupMacAboutHandler(onShowAbout)
        }
    }

    /**
     * Edit menu. It only holds Agent items for now, so it is omitted (null) in Chat mode.
     * Cut/Copy/Paste will later go here for both modes, with the Agent items still mode-gated.
     */
    private fun buildEditMenu(
        mode: AppMode,
        onFind: () -> Unit,
        onReplace: () -> Unit,
        onFindInFiles: () -> Unit,
        onReplaceInFiles: () -> Unit,
        onGoToFile: () -> Unit,
        onGoToDefinition: () -> Unit,
        onFindUsages: () -> Unit,
    ): Menu? {
        val editMenu = Menu(menuLabel("menu.edit"))
        editorFindMenuItems = emptyList()

        if (mode == AppMode.AGENT) {
            val findItem = MenuItem(
                menuLabel("menu.find"),
                MenuShortcut(KeyEvent.VK_F), // Cmd+F
            )
            findItem.addActionListener { onFind() }
            editMenu.add(findItem)

            val replaceItem = MenuItem(
                menuLabel("menu.replace"),
                MenuShortcut(KeyEvent.VK_R), // Cmd+R
            )
            replaceItem.addActionListener { onReplace() }
            editMenu.add(replaceItem)

            editMenu.addSeparator()

            val findInFilesItem = MenuItem(
                menuLabel("menu.find.in.files"),
                MenuShortcut(KeyEvent.VK_F, true), // Shift+Cmd+F
            )
            findInFilesItem.addActionListener { onFindInFiles() }
            editMenu.add(findInFilesItem)

            val replaceInFilesItem = MenuItem(
                menuLabel("menu.replace.in.files"),
                MenuShortcut(KeyEvent.VK_R, true), // Shift+Cmd+R
            )
            replaceInFilesItem.addActionListener { onReplaceInFiles() }
            editMenu.add(replaceInFilesItem)

            editMenu.addSeparator()

            val goToFileItem = MenuItem(
                menuLabel("menu.go.to.file"),
                MenuShortcut(KeyEvent.VK_O), // Cmd+O
            )
            goToFileItem.addActionListener { onGoToFile() }
            editMenu.add(goToFileItem)

            val goToDefinitionItem = MenuItem(
                menuLabel("menu.go.to.definition"),
                MenuShortcut(KeyEvent.VK_B), // Cmd+B
            )
            goToDefinitionItem.addActionListener { onGoToDefinition() }
            editMenu.add(goToDefinitionItem)

            // AWT menu shortcuts always include Cmd, so Option+F7 is handled by the editor alone.
            val findUsagesItem = MenuItem(menuLabel("menu.find.usages"))
            findUsagesItem.addActionListener { onFindUsages() }
            editMenu.add(findUsagesItem)

            // These all act on the text editor, so they are disabled while it isn't showing.
            editorFindMenuItems = listOf(findItem, replaceItem, goToDefinitionItem, findUsagesItem)
            updateEditorFindMenuItems(isEditorFindEnabled)
        }

        return editMenu.takeIf { it.itemCount > 0 }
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
        onToggleSidebar: () -> Unit,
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
        onNavigateToChat: (() -> Unit)?,
        onNavigateToAgents: (() -> Unit)?,
        mode: AppMode,
        onFind: () -> Unit,
        onReplace: () -> Unit,
        onFindInFiles: () -> Unit,
        onReplaceInFiles: () -> Unit,
        onGoToFile: () -> Unit,
        onGoToDefinition: () -> Unit,
        onFindUsages: () -> Unit,
    ) {
        if (window is Frame) {
            val menuBar = MenuBar()

            val fileMenu = Menu(menuLabel("menu.file"))

            val newChatItem = MenuItem(
                menuLabel(mode.newConversationMenuKey),
                MenuShortcut(KeyEvent.VK_N),
            )
            newChatItem.addActionListener {
                onNewChat()
            }
            fileMenu.add(newChatItem)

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

            buildEditMenu(
                mode,
                onFind,
                onReplace,
                onFindInFiles,
                onReplaceInFiles,
                onGoToFile,
                onGoToDefinition,
                onFindUsages,
            )?.let(menuBar::add)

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

            // Discover — standalone menu item
            val discoverItemGo = MenuItem(
                menuLabel("menu.view.discover"),
                MenuShortcut(KeyEvent.VK_D),
            )
            discoverItemGo.addActionListener { onNavigateToDiscover() }
            viewMenu.add(discoverItemGo)

            if (FeatureFlags.plansEnabled && onTogglePlans != null) {
                val plansToggleItem = MenuItem("")
                val updatePlansMenuItemFunc: (Boolean) -> Unit = { visible ->
                    plansToggleItem.label = (if (visible) "✓ " else "  ") +
                        menuLabel("menu.view.plans")
                }
                updatePlansMenuItem = updatePlansMenuItemFunc
                updatePlansMenuItemFunc(isPlansVisible)
                plansToggleItem.addActionListener { onTogglePlans?.invoke() }
                viewMenu.add(plansToggleItem)
            }

            if (FeatureFlags.agentsEnabled && onToggleSkills != null) {
                val skillsToggleItem = MenuItem("")
                val updateSkillsMenuItemFunc: (Boolean) -> Unit = { visible ->
                    skillsToggleItem.label = (if (visible) "✓ " else "  ") +
                        menuLabel("menu.view.agents.sidebar")
                }
                updateSkillsMenuItem = updateSkillsMenuItemFunc
                updateSkillsMenuItemFunc(isSkillsVisible)
                skillsToggleItem.addActionListener { onToggleSkills?.invoke() }
                viewMenu.add(skillsToggleItem)
            }

            if (FeatureFlags.projectsEnabled && onToggleProjects != null) {
                val projectsToggleItem = MenuItem("")
                val updateProjectsMenuItemFunc: (Boolean) -> Unit = { visible ->
                    projectsToggleItem.label = (if (visible) "✓ " else "  ") +
                        menuLabel("menu.view.projects")
                }
                updateProjectsMenuItem = updateProjectsMenuItemFunc
                updateProjectsMenuItemFunc(isProjectsVisible)
                projectsToggleItem.addActionListener { onToggleProjects?.invoke() }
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
                runCatching {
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
                runCatching {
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
                runCatching {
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
                runCatching {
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
            if (devConfig.enabled && devConfig.active) {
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
        }
    }
}
