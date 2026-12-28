/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.dialog.errorDialog
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.appBackground
import io.askimo.ui.common.theme.applyAccentToColorScheme
import io.askimo.ui.common.theme.generateAppColorScheme
import io.askimo.ui.common.theme.parseAccentColor
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAgentWindowLauncher
import io.askimo.ui.shell.ErrorDialogState
import io.askimo.ui.shell.WindowMenuBar
import io.askimo.ui.shell.clampWindowGeometryToScreen
import io.askimo.ui.shell.composeTopMenuBar
import io.askimo.ui.shell.globalErrorHandler
import io.askimo.ui.shell.menu.AgentMenuActions
import io.askimo.ui.shell.menu.quickRunMenuActions
import io.askimo.ui.shell.rememberThemeState
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.AgentWindowEntry
import io.askimo.ui.shell.state.LocalAgentWindowController
import io.askimo.ui.shell.state.MainWindowCommand
import io.askimo.ui.shell.state.rememberAgentHostState
import io.askimo.ui.shell.toastHost
import io.askimo.ui.util.Platform
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.Taskbar
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

private const val DEFAULT_WIDTH = 1280
private const val DEFAULT_HEIGHT = 860
private const val CASCADE_OFFSET = 32

/**
 * One Agent window: an Agent view with its own terminal, Quick Runs, menus, toasts and errors, and the
 * app's [footer] in Agent mode. Everything that lives only in the main window (Settings, About, backups,
 * update details, ...) is asked of the main window through [AgentWindowController.runInMain].
 *
 * @param entry the window to show and the workspace it starts on.
 * @param controller owns every Agent window; closing, quitting and main-window requests go through it.
 * @param index position among open Agent windows, used to cascade new windows off the main window.
 * @param icon the window and taskbar icon.
 * @param footer the app's footer bar in Agent mode.
 * @param uriHandler opens links; the platform default when null.
 * @param hasQuickRuns false where Quick Runs are not offered (Team Edition).
 */
@Composable
fun agentWindow(
    entry: AgentWindowEntry,
    controller: AgentWindowController,
    index: Int,
    icon: Painter,
    footer: @Composable () -> Unit,
    uriHandler: UriHandler? = null,
    hasQuickRuns: Boolean = true,
) {
    // Cascades off the main window at its size, kept on screen; no geometry is remembered between launches.
    val bounds = remember(entry.id) {
        controller.boundsOf(AskimoWindowId.Main)?.let { main ->
            val offset = CASCADE_OFFSET * (index + 1)
            clampWindowGeometryToScreen(width = main.width, height = main.height, x = main.x + offset, y = main.y + offset)
        }
    }
    val windowState = rememberWindowState(
        placement = WindowPlacement.Floating,
        size = bounds?.let { DpSize(it[0].dp, it[1].dp) } ?: DpSize(DEFAULT_WIDTH.dp, DEFAULT_HEIGHT.dp),
        position = bounds?.let { WindowPosition(it[2].dp, it[3].dp) } ?: WindowPosition.Aligned(Alignment.Center),
    )
    val host = rememberAgentHostState(workspaceViewActive = true, start = entry.start, hasQuickRuns = hasQuickRuns)

    LaunchedEffect(host) {
        host.activeWorkspace.workspace.collect { controller.updateWorkspace(entry.id, it) }
    }

    Window(
        icon = icon,
        onCloseRequest = { controller.requestClose(entry.id) },
        title = controller.titleOf(entry.id),
        state = windowState,
    ) {
        var isWindowFocused by remember { mutableStateOf(false) }
        DisposableEffect(window) {
            val awtWindow = window
            val listener = object : WindowAdapter() {
                override fun windowGainedFocus(e: WindowEvent) {
                    isWindowFocused = true
                    controller.onWindowFocused(entry.id)
                }

                override fun windowLostFocus(e: WindowEvent) {
                    isWindowFocused = false
                }
            }
            controller.registerWindow(entry.id, awtWindow)
            awtWindow.addWindowFocusListener(listener)
            if (awtWindow.isFocused) {
                isWindowFocused = true
                controller.onWindowFocused(entry.id)
            }
            onDispose {
                awtWindow.removeWindowFocusListener(listener)
                controller.unregisterWindow(entry.id, awtWindow)
            }
        }

        LaunchedEffect(host) {
            EventBus.internalEvents
                .filterIsInstance<RunCodeEvent>()
                .filter { entry.id.owns(it.windowId) }
                .collect { host.runCode(code = it.code, canExecute = it.canExecute) }
        }

        val themeState = rememberThemeState()
        val accentColor = remember(themeState.accentColorHex) { parseAccentColor(themeState.accentColorHex) }
        val colorScheme = if (accentColor != null) {
            applyAccentToColorScheme(accent = accentColor, isDark = themeState.useDarkMode, paletteStyle = themeState.themePaletteStyle)
        } else {
            generateAppColorScheme(isDark = themeState.useDarkMode, paletteStyle = themeState.themePaletteStyle)
        }

        val onNewConversation: () -> Unit = host.shell::requestNewConversation
        val onCommand: (AgentShellCommand) -> Unit = host.shell::requestCommand
        val onNewAgentWindow: () -> Unit = { controller.openInNewWindow(null) }
        val onToggleFullScreen: () -> Unit = {
            windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                WindowPlacement.Floating
            } else {
                WindowPlacement.Fullscreen
            }
        }
        val onToggleTerminal: () -> Unit = {
            if (host.terminal.isOpen) host.closeTerminal() else host.terminal.open()
        }
        val latestOnToggleTerminal by rememberUpdatedState(onToggleTerminal)
        val isFullScreen = windowState.placement == WindowPlacement.Fullscreen
        val agentMenuActions = remember(host) {
            AgentMenuActions(
                onCommand = host.shell::requestCommand,
                onOpenWorkspace = { path -> host.shell.requestOpen(path) },
                quickRuns = host.quickRuns?.let(::quickRunMenuActions),
            )
        }
        fun inMain(command: MainWindowCommand): () -> Unit = { controller.runInMain(command) }
        val shortcutActions: Map<AppShortcut, () -> Unit> = mapOf(
            AppShortcut.NEW_CHAT to onNewConversation,
            AppShortcut.FIND_IN_FILES to { onCommand(AgentShellCommand.FIND_IN_FILES) },
            AppShortcut.REPLACE_IN_FILES to { onCommand(AgentShellCommand.REPLACE_IN_FILES) },
            AppShortcut.OPEN_SETTINGS to inMain(MainWindowCommand.SHOW_SETTINGS),
            AppShortcut.SHOW_KEYBOARD_SHORTCUTS to inMain(MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS),
            AppShortcut.ENTER_FULLSCREEN to onToggleFullScreen,
            AppShortcut.QUIT_APPLICATION to controller::requestQuit,
        )

        val menuBar = remember { WindowMenuBar() }
        LaunchedEffect(themeState.locale, isFullScreen) {
            LocalizationManager.setLocale(themeState.locale)
            menuBar.setup(
                frameWindowScope = this@Window,
                onShowAbout = inMain(MainWindowCommand.SHOW_ABOUT),
                onNewChat = onNewConversation,
                onNewProject = inMain(MainWindowCommand.NEW_PROJECT),
                onSearchInSessions = inMain(MainWindowCommand.SEARCH_IN_SESSIONS),
                onShowSettings = inMain(MainWindowCommand.SHOW_SETTINGS),
                onCheckForUpdates = inMain(MainWindowCommand.CHECK_FOR_UPDATES),
                onToggleFullScreen = onToggleFullScreen,
                onNavigateToDiscover = inMain(MainWindowCommand.NAVIGATE_TO_DISCOVER),
                onToggleSidebar = null,
                onInvalidateCaches = inMain(MainWindowCommand.INVALIDATE_CACHES),
                onExportBackup = inMain(MainWindowCommand.EXPORT_BACKUP),
                onImportBackup = inMain(MainWindowCommand.IMPORT_BACKUP),
                onShowGettingStarted = inMain(MainWindowCommand.SHOW_GETTING_STARTED),
                onOpenTerminal = { latestOnToggleTerminal() },
                onClearPreferences = inMain(MainWindowCommand.CLEAR_PREFERENCES),
                isFullScreen = isFullScreen,
                onShowSystemDiagnostics = inMain(MainWindowCommand.SHOW_SYSTEM_DIAGNOSTICS),
                onNavigateToBookmarks = inMain(MainWindowCommand.NAVIGATE_TO_BOOKMARKS),
                onSupportAskimo = inMain(MainWindowCommand.SUPPORT_ASKIMO),
                onShareFeedback = inMain(MainWindowCommand.SHARE_FEEDBACK),
                onShowKeyboardShortcuts = inMain(MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS),
                mode = AppMode.AGENT,
                agent = agentMenuActions,
                onNewAgentWindow = onNewAgentWindow,
            )
        }
        LaunchedEffect(host.shell.menuState) { menuBar.updateAgentMenu(host.shell.menuState) }

        var errorDialogState by remember { mutableStateOf(ErrorDialogState()) }
        val rootFocusRequester = remember { FocusRequester() }
        var hasFocus by remember { mutableStateOf(false) }

        CompositionLocalProvider(
            LocalAgentWindowController provides controller,
            LocalAgentWindowLauncher provides controller,
        ) {
            askimoWindowContent(
                windowId = entry.id,
                locale = themeState.locale,
                colorScheme = colorScheme,
                fontSettings = themeState.fontSettings,
                layoutDensity = themeState.layoutDensity,
                uriHandler = uriHandler,
            ) {
                globalErrorHandler { state -> errorDialogState = state }
                appBackground(
                    backgroundImage = themeState.backgroundImage,
                    useDarkMode = themeState.useDarkMode,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (themeState.backgroundImage is BackgroundImage.None) {
                                    MaterialTheme.colorScheme.background
                                } else {
                                    Color.Transparent
                                },
                            ),
                    ) {
                        if (Platform.isWindows || Platform.isLinux) {
                            composeTopMenuBar(
                                onShowAbout = inMain(MainWindowCommand.SHOW_ABOUT),
                                onNewChat = onNewConversation,
                                onNewProject = inMain(MainWindowCommand.NEW_PROJECT),
                                onSearchInSessions = inMain(MainWindowCommand.SEARCH_IN_SESSIONS),
                                onShowSettings = inMain(MainWindowCommand.SHOW_SETTINGS),
                                onCheckForUpdates = inMain(MainWindowCommand.CHECK_FOR_UPDATES),
                                onToggleFullScreen = onToggleFullScreen,
                                onNavigateToDiscover = inMain(MainWindowCommand.NAVIGATE_TO_DISCOVER),
                                onToggleSidebar = null,
                                onInvalidateCaches = inMain(MainWindowCommand.INVALIDATE_CACHES),
                                onExportBackup = inMain(MainWindowCommand.EXPORT_BACKUP),
                                onImportBackup = inMain(MainWindowCommand.IMPORT_BACKUP),
                                onShowGettingStarted = inMain(MainWindowCommand.SHOW_GETTING_STARTED),
                                onOpenTerminal = onToggleTerminal,
                                onClearPreferences = inMain(MainWindowCommand.CLEAR_PREFERENCES),
                                onTogglePlans = null,
                                onToggleAgents = null,
                                onToggleProjects = null,
                                onToggleResourceCollections = null,
                                isPlansVisible = true,
                                isAgentsVisible = true,
                                isProjectsVisible = true,
                                isResourceCollectionsVisible = true,
                                isFullScreen = isFullScreen,
                                onShowSystemDiagnostics = inMain(MainWindowCommand.SHOW_SYSTEM_DIAGNOSTICS),
                                onNavigateToBookmarks = inMain(MainWindowCommand.NAVIGATE_TO_BOOKMARKS),
                                onSupportAskimo = inMain(MainWindowCommand.SUPPORT_ASKIMO),
                                onShareFeedback = inMain(MainWindowCommand.SHARE_FEEDBACK),
                                onShowKeyboardShortcuts = inMain(MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS),
                                isSidebarExpanded = false,
                                onExit = controller::requestQuit,
                                mode = AppMode.AGENT,
                                agent = agentMenuActions,
                                agentMenuState = host.shell.menuState,
                                onNewAgentWindow = onNewAgentWindow,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .focusRequesterAutoFocus(rootFocusRequester)
                                .onFocusChanged { hasFocus = it.hasFocus }
                                .focusable()
                                .onPreviewKeyEvent { keyEvent ->
                                    val action = shortcutActions[KeyMapManager.handleKeyEvent(keyEvent, AppMode.AGENT)]
                                    action?.invoke()
                                    action != null
                                },
                        ) {
                            agentWorkspaceHost(
                                host = host,
                                footer = footer,
                                onNavigateToSkillsSettings = inMain(MainWindowCommand.SHOW_SKILLS_SETTINGS),
                            )
                        }
                    }
                    toastHost()
                }

                if (errorDialogState.isVisible) {
                    errorDialog(
                        title = errorDialogState.title,
                        message = errorDialogState.message,
                        onDismiss = { errorDialogState = ErrorDialogState() },
                        linkText = errorDialogState.linkText,
                        linkUrl = errorDialogState.linkUrl,
                        details = errorDialogState.details,
                        actionLabel = errorDialogState.actionLabel,
                        action = errorDialogState.action?.let { action ->
                            {
                                errorDialogState = ErrorDialogState()
                                action()
                            }
                        },
                    )
                }

                agentWindowDialogs(controller, entry.id)
            }
        }

        // Re-claims focus for the shortcut handler when the window comes back to front with nothing focused.
        LaunchedEffect(isWindowFocused) {
            if (isWindowFocused && !hasFocus) {
                val _ = runCatching { rootFocusRequester.requestFocus() }
            }
        }
    }
}

/** Adds "New Agent Window" to the macOS Dock menu (and other taskbars that support menus) while composed. */
@Composable
fun agentWindowDockMenu(controller: AgentWindowController) {
    val locale = rememberThemeState().locale
    DisposableEffect(locale) {
        val taskbar = runCatching { Taskbar.getTaskbar() }.getOrNull()?.takeIf { it.isSupported(Taskbar.Feature.MENU) }
        if (taskbar != null) {
            val menu = PopupMenu()
            val item = MenuItem(LocalizationManager.getString("menu.new.agent.window"))
            item.addActionListener { controller.openInNewWindow(null) }
            menu.add(item)
            val _ = runCatching { taskbar.menu = menu }
        }
        onDispose { val _ = runCatching { taskbar?.menu = null } }
    }
}
