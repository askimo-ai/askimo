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
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.rememberWindowState
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.dialog.errorDialog
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.appBackground
import io.askimo.ui.common.theme.parseAccentColor
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAgentWindowLauncher
import io.askimo.ui.shell.ErrorDialogState
import io.askimo.ui.shell.ThemeState
import io.askimo.ui.shell.WindowMenuBar
import io.askimo.ui.shell.composeTopMenuBar
import io.askimo.ui.shell.globalErrorHandler
import io.askimo.ui.shell.menu.AgentMenuActions
import io.askimo.ui.shell.menu.quickRunMenuActions
import io.askimo.ui.shell.notification.toastHost
import io.askimo.ui.shell.rememberThemeState
import io.askimo.ui.shell.state.AgentHostState
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.AgentWindowEntry
import io.askimo.ui.shell.state.LocalAgentWindowController
import io.askimo.ui.shell.state.MainWindowCommand
import io.askimo.ui.shell.state.rememberAgentHostState
import io.askimo.ui.util.Platform
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.Taskbar
import java.util.Locale

private const val DEFAULT_WIDTH = 1280
private const val DEFAULT_HEIGHT = 860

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
    val windowState = rememberAgentWindowState(entry.id, controller, index)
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
        agentWindowContent(entry.id, controller, host, windowState, footer, uriHandler)
    }
}

/** Cascades off the main window at its size, kept on screen; no geometry is remembered between launches. */
@Composable
private fun rememberAgentWindowState(id: AskimoWindowId, controller: AgentWindowController, index: Int): WindowState {
    val bounds = remember(id) { cascadedAgentWindowBounds(controller.boundsOf(AskimoWindowId.Main), index) }
    return rememberWindowState(
        placement = WindowPlacement.Floating,
        size = bounds?.let { DpSize(it[0].dp, it[1].dp) } ?: DpSize(DEFAULT_WIDTH.dp, DEFAULT_HEIGHT.dp),
        position = bounds?.let { WindowPosition(it[2].dp, it[3].dp) } ?: WindowPosition.Aligned(Alignment.Center),
    )
}

@Composable
private fun FrameWindowScope.agentWindowContent(
    windowId: AskimoWindowId.Agent,
    controller: AgentWindowController,
    host: AgentHostState,
    windowState: WindowState,
    footer: @Composable () -> Unit,
    uriHandler: UriHandler?,
) {
    val isWindowFocused = rememberWindowFocus(windowId, controller)
    agentRunCodeEffect(windowId, host)

    val themeState = rememberThemeState()
    val accentColor = remember(themeState.accentColorHex) { parseAccentColor(themeState.accentColorHex) }
    val colorScheme = agentWindowColorScheme(themeState, accentColor)
    val commands = remember(controller, host, windowState) { agentWindowCommands(controller, host, windowState) }
    val isFullScreen = windowState.placement == WindowPlacement.Fullscreen

    val agentMenuActions = remember(host) { agentMenuActionsOf(host) }
    agentNativeMenuBar(host, commands, themeState.locale, isFullScreen, agentMenuActions)

    var errorDialogState by remember { mutableStateOf(ErrorDialogState()) }
    val rootFocus = remember { RootFocus() }

    CompositionLocalProvider(
        LocalAgentWindowController provides controller,
        LocalAgentWindowLauncher provides controller,
    ) {
        askimoWindowContent(
            windowId = windowId,
            locale = themeState.locale,
            colorScheme = colorScheme,
            fontSettings = themeState.fontSettings,
            layoutDensity = themeState.layoutDensity,
            uriHandler = uriHandler,
        ) {
            globalErrorHandler { state -> errorDialogState = state }
            agentWindowFrame(host, commands, agentMenuActions, themeState, isFullScreen, rootFocus, footer)
            agentWindowErrorDialog(errorDialogState) { errorDialogState = ErrorDialogState() }
            agentWindowDialogs(controller, windowId)
        }
    }

    // Re-claims focus for the shortcut handler when the window comes back to front with nothing focused.
    LaunchedEffect(isWindowFocused) {
        if (isWindowFocused && !rootFocus.hasFocus) {
            val _ = runCatching { rootFocus.requester.requestFocus() }
        }
    }
}

private fun agentWindowCommands(
    controller: AgentWindowController,
    host: AgentHostState,
    windowState: WindowState,
) = AgentWindowCommands(
    newConversation = host.shell::requestNewConversation,
    shellCommand = host.shell::requestCommand,
    newAgentWindow = { controller.openInNewWindow(null) },
    toggleFullScreen = { windowState.placement = toggledFullScreen(windowState.placement) },
    toggleTerminal = { if (host.terminal.isOpen) host.closeTerminal() else host.terminal.open() },
    quit = controller::requestQuit,
    runInMain = controller::runInMain,
)

/** The focus the window's content holds: the requester that claims it and whether the content has it. */
private class RootFocus {
    val requester = FocusRequester()
    var hasFocus by mutableStateOf(false)
}

/** Whether this window is the focused one, reporting it to [controller] for as long as the window lives. */
@Composable
private fun FrameWindowScope.rememberWindowFocus(windowId: AskimoWindowId.Agent, controller: AgentWindowController): Boolean {
    var isWindowFocused by remember { mutableStateOf(false) }
    DisposableEffect(window) {
        val tracker = AgentWindowFocusTracker(windowId, controller, window) { isWindowFocused = it }
        tracker.attach()
        onDispose(tracker::detach)
    }
    return isWindowFocused
}

/** Runs the code that code-block Run buttons send to this window's terminal. */
@Composable
private fun agentRunCodeEffect(windowId: AskimoWindowId.Agent, host: AgentHostState) {
    LaunchedEffect(host) {
        EventBus.internalEvents
            .filterIsInstance<RunCodeEvent>()
            .filter { windowId.owns(it.windowId) }
            .collect { host.runCode(code = it.code, canExecute = it.canExecute, terminalTitle = it.terminalTitle) }
    }
}

/** The macOS menu bar (and the other platforms' native one) for this window's mode and language. */
@Composable
private fun FrameWindowScope.agentNativeMenuBar(
    host: AgentHostState,
    commands: AgentWindowCommands,
    locale: Locale,
    isFullScreen: Boolean,
    agentMenuActions: AgentMenuActions,
) {
    val frameWindowScope = this
    val latestToggleTerminal by rememberUpdatedState(commands.toggleTerminal)
    val menuBar = remember { WindowMenuBar() }
    LaunchedEffect(locale, isFullScreen) {
        LocalizationManager.setLocale(locale)
        menuBar.setup(
            frameWindowScope = frameWindowScope,
            onShowAbout = commands.inMain(MainWindowCommand.SHOW_ABOUT),
            onNewChat = commands.newConversation,
            onNewProject = commands.inMain(MainWindowCommand.NEW_PROJECT),
            onSearchInSessions = commands.inMain(MainWindowCommand.SEARCH_IN_SESSIONS),
            onShowSettings = commands.inMain(MainWindowCommand.SHOW_SETTINGS),
            onCheckForUpdates = commands.inMain(MainWindowCommand.CHECK_FOR_UPDATES),
            onToggleFullScreen = commands.toggleFullScreen,
            onNavigateToDiscover = commands.inMain(MainWindowCommand.NAVIGATE_TO_DISCOVER),
            onToggleSidebar = null,
            onInvalidateCaches = commands.inMain(MainWindowCommand.INVALIDATE_CACHES),
            onExportBackup = commands.inMain(MainWindowCommand.EXPORT_BACKUP),
            onImportBackup = commands.inMain(MainWindowCommand.IMPORT_BACKUP),
            onShowGettingStarted = commands.inMain(MainWindowCommand.SHOW_GETTING_STARTED),
            onOpenTerminal = { latestToggleTerminal() },
            onClearPreferences = commands.inMain(MainWindowCommand.CLEAR_PREFERENCES),
            isFullScreen = isFullScreen,
            onShowSystemDiagnostics = commands.inMain(MainWindowCommand.SHOW_SYSTEM_DIAGNOSTICS),
            onNavigateToBookmarks = commands.inMain(MainWindowCommand.NAVIGATE_TO_BOOKMARKS),
            onSupportAskimo = commands.inMain(MainWindowCommand.SUPPORT_ASKIMO),
            onShareFeedback = commands.inMain(MainWindowCommand.SHARE_FEEDBACK),
            onShowKeyboardShortcuts = commands.inMain(MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS),
            mode = AppMode.AGENT,
            agent = agentMenuActions,
            onNewAgentWindow = commands.newAgentWindow,
        )
    }
    LaunchedEffect(host.shell.menuState) { menuBar.updateAgentMenu(host.shell.menuState) }
}

private fun agentMenuActionsOf(host: AgentHostState) = AgentMenuActions(
    onCommand = host.shell::requestCommand,
    onOpenWorkspace = { path -> host.shell.requestOpen(path) },
    quickRuns = host.quickRuns?.let(::quickRunMenuActions),
)

/** The window's background, its in-window menu bar where the OS has no native one, and the Agent view. */
@Composable
private fun agentWindowFrame(
    host: AgentHostState,
    commands: AgentWindowCommands,
    agentMenuActions: AgentMenuActions,
    themeState: ThemeState,
    isFullScreen: Boolean,
    rootFocus: RootFocus,
    footer: @Composable () -> Unit,
) {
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
                agentTopMenuBar(host, commands, agentMenuActions, isFullScreen)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .focusRequesterAutoFocus(rootFocus.requester)
                    .onFocusChanged { rootFocus.hasFocus = it.hasFocus }
                    .focusable()
                    .onPreviewKeyEvent { keyEvent ->
                        commands.handleShortcut(KeyMapManager.handleKeyEvent(keyEvent, AppMode.AGENT))
                    },
            ) {
                agentWorkspaceHost(
                    host = host,
                    footer = footer,
                    onNavigateToSkillsSettings = commands.inMain(MainWindowCommand.SHOW_SKILLS_SETTINGS),
                )
            }
        }
        toastHost()
    }
}

/** The in-window menu bar, for platforms without a native one. */
@Composable
private fun agentTopMenuBar(
    host: AgentHostState,
    commands: AgentWindowCommands,
    agentMenuActions: AgentMenuActions,
    isFullScreen: Boolean,
) {
    composeTopMenuBar(
        onShowAbout = commands.inMain(MainWindowCommand.SHOW_ABOUT),
        onNewChat = commands.newConversation,
        onNewProject = commands.inMain(MainWindowCommand.NEW_PROJECT),
        onSearchInSessions = commands.inMain(MainWindowCommand.SEARCH_IN_SESSIONS),
        onShowSettings = commands.inMain(MainWindowCommand.SHOW_SETTINGS),
        onCheckForUpdates = commands.inMain(MainWindowCommand.CHECK_FOR_UPDATES),
        onToggleFullScreen = commands.toggleFullScreen,
        onNavigateToDiscover = commands.inMain(MainWindowCommand.NAVIGATE_TO_DISCOVER),
        onToggleSidebar = null,
        onInvalidateCaches = commands.inMain(MainWindowCommand.INVALIDATE_CACHES),
        onExportBackup = commands.inMain(MainWindowCommand.EXPORT_BACKUP),
        onImportBackup = commands.inMain(MainWindowCommand.IMPORT_BACKUP),
        onShowGettingStarted = commands.inMain(MainWindowCommand.SHOW_GETTING_STARTED),
        onOpenTerminal = commands.toggleTerminal,
        onClearPreferences = commands.inMain(MainWindowCommand.CLEAR_PREFERENCES),
        onTogglePlans = null,
        onToggleAgents = null,
        onToggleProjects = null,
        onToggleResourceCollections = null,
        isPlansVisible = true,
        isAgentsVisible = true,
        isProjectsVisible = true,
        isResourceCollectionsVisible = true,
        isFullScreen = isFullScreen,
        onShowSystemDiagnostics = commands.inMain(MainWindowCommand.SHOW_SYSTEM_DIAGNOSTICS),
        onNavigateToBookmarks = commands.inMain(MainWindowCommand.NAVIGATE_TO_BOOKMARKS),
        onSupportAskimo = commands.inMain(MainWindowCommand.SUPPORT_ASKIMO),
        onShareFeedback = commands.inMain(MainWindowCommand.SHARE_FEEDBACK),
        onShowKeyboardShortcuts = commands.inMain(MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS),
        isSidebarExpanded = false,
        onExit = commands.quit,
        mode = AppMode.AGENT,
        agent = agentMenuActions,
        agentMenuState = host.shell.menuState,
        onNewAgentWindow = commands.newAgentWindow,
    )
}

/** The dialog for [state] while it is visible; [onClear] resets it, and `errorDialog` runs it before the dialog's own action. */
@Composable
internal fun agentWindowErrorDialog(state: ErrorDialogState, onClear: () -> Unit) {
    if (state.isVisible) {
        errorDialog(
            title = state.title,
            message = state.message,
            onDismiss = onClear,
            linkText = state.linkText,
            linkUrl = state.linkUrl,
            details = state.details,
            actionLabel = state.actionLabel,
            action = state.action,
        )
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
