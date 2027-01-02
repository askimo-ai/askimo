/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.config.AppConfig
import io.askimo.core.config.FeatureFlags
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.util.AskimoHome
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.i18n.defaultLocale
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.terminal.freezeTerminalWhileShown
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.clickableCard
import io.askimo.ui.shell.menu.AgentMenuActions
import io.askimo.ui.shell.menu.MenuEntry
import io.askimo.ui.shell.menu.agentEditMenuEntries
import io.askimo.ui.shell.menu.agentFileMenuEntries
import io.askimo.ui.shell.menu.agentGitMenuEntries
import io.askimo.ui.shell.menu.agentRunMenuEntries
import io.askimo.ui.shell.menu.agentViewMenuEntries
import java.awt.Desktop
import java.net.URI

private enum class TopMenu {
    FILE,
    EDIT,
    VIEW,
    GIT,
    RUN,
    TERMINAL,
    HELP,
}

private fun nextTopMenu(current: TopMenu?, selected: TopMenu): TopMenu? = if (current == selected) null else selected

@Composable
fun composeTopMenuBar(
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
    onClearAccountPreferences: (() -> Unit)? = null,
    onTogglePlans: (() -> Unit)?,
    onToggleAgents: (() -> Unit)?,
    onToggleProjects: (() -> Unit)?,
    onToggleResourceCollections: (() -> Unit)?,
    isPlansVisible: Boolean,
    isAgentsVisible: Boolean,
    isProjectsVisible: Boolean,
    isResourceCollectionsVisible: Boolean,
    isFullScreen: Boolean,
    onShowSystemDiagnostics: () -> Unit,
    onNavigateToBookmarks: () -> Unit,
    onSupportAskimo: () -> Unit,
    onShareFeedback: () -> Unit,
    onShowKeyboardShortcuts: () -> Unit,
    isSidebarExpanded: Boolean,
    onExit: () -> Unit,
    mode: AppMode = AppMode.CHAT,
    agent: AgentMenuActions? = null,
    agentMenuState: AgentMenuState = AgentMenuState(),
    onNewAgentWindow: (() -> Unit)? = null,
) {
    var expandedMenu by remember { mutableStateOf<TopMenu?>(null) }
    val closeMenu = { expandedMenu = null }
    val locale = defaultLocale.current
    val agentLabel: (String) -> String = { key -> LocalizationManager.getString(key) }
    val agentFileEntries = remember(agent, agentMenuState, locale) {
        agent?.let { agentFileMenuEntries(agentMenuState, it, agentLabel) }
    }
    val agentEditEntries = remember(agent, agentMenuState, locale) {
        agent?.let { agentEditMenuEntries(agentMenuState, it, agentLabel) }
    }
    val agentViewEntries = remember(agent, agentMenuState, locale) {
        agent?.let { agentViewMenuEntries(agentMenuState, it, agentLabel) }
    }
    val agentGitEntries = remember(agent, agentMenuState, locale) {
        agent?.let { agentGitMenuEntries(agentMenuState, it, agentLabel) }
    }
    val agentRunEntries = remember(agent, agentMenuState, locale) {
        agent?.quickRuns?.let { quickRuns -> agentRunMenuEntries(agentMenuState, agent, quickRuns, agentLabel) }
    }

    Column(modifier = Modifier.fillMaxWidth().background(AppColors.sidebarSurfaceColor())) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.small),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            menuAnchor(
                label = stringResource("menu.file"),
                expanded = expandedMenu == TopMenu.FILE,
                onExpandToggle = { expandedMenu = nextTopMenu(expandedMenu, TopMenu.FILE) },
                onDismiss = { expandedMenu = null },
            ) {
                fileMenuContent(
                    mode = mode,
                    onNewAgentWindow = onNewAgentWindow,
                    agentFileEntries = agentFileEntries,
                    onNewChat = onNewChat,
                    onNewProject = onNewProject,
                    onSearchInSessions = onSearchInSessions,
                    onExportBackup = onExportBackup,
                    onImportBackup = onImportBackup,
                    onInvalidateCaches = onInvalidateCaches,
                    onClearPreferences = onClearPreferences,
                    onShowSettings = onShowSettings,
                    onExit = onExit,
                    closeMenu = closeMenu,
                )
            }

            // Edit only holds Agent items until Cut/Copy/Paste are added for both modes.
            if (agentEditEntries != null) {
                menuAnchor(
                    label = stringResource("menu.edit"),
                    expanded = expandedMenu == TopMenu.EDIT,
                    onExpandToggle = { expandedMenu = nextTopMenu(expandedMenu, TopMenu.EDIT) },
                    onDismiss = { expandedMenu = null },
                ) {
                    menuEntries(agentEditEntries, closeMenu)
                }
            }

            menuAnchor(
                label = stringResource("menu.view"),
                expanded = expandedMenu == TopMenu.VIEW,
                onExpandToggle = { expandedMenu = nextTopMenu(expandedMenu, TopMenu.VIEW) },
                onDismiss = { expandedMenu = null },
            ) {
                viewMenuContent(
                    agentViewEntries = agentViewEntries,
                    onNavigateToDiscover = onNavigateToDiscover,
                    onTogglePlans = onTogglePlans,
                    onToggleAgents = onToggleAgents,
                    onToggleProjects = onToggleProjects,
                    onToggleResourceCollections = onToggleResourceCollections,
                    isPlansVisible = isPlansVisible,
                    isAgentsVisible = isAgentsVisible,
                    isProjectsVisible = isProjectsVisible,
                    isResourceCollectionsVisible = isResourceCollectionsVisible,
                    onToggleSidebar = onToggleSidebar,
                    isSidebarExpanded = isSidebarExpanded,
                    isFullScreen = isFullScreen,
                    onToggleFullScreen = onToggleFullScreen,
                    onNavigateToBookmarks = onNavigateToBookmarks,
                    closeMenu = closeMenu,
                )
            }

            if (agentGitEntries != null) {
                menuAnchor(
                    label = stringResource("menu.git"),
                    expanded = expandedMenu == TopMenu.GIT,
                    onExpandToggle = { expandedMenu = nextTopMenu(expandedMenu, TopMenu.GIT) },
                    onDismiss = { expandedMenu = null },
                ) {
                    menuEntries(agentGitEntries, closeMenu)
                }
            }

            if (agentRunEntries != null) {
                menuAnchor(
                    label = stringResource("menu.run"),
                    expanded = expandedMenu == TopMenu.RUN,
                    onExpandToggle = { expandedMenu = nextTopMenu(expandedMenu, TopMenu.RUN) },
                    onDismiss = { expandedMenu = null },
                ) {
                    menuEntries(agentRunEntries, closeMenu)
                }
            }

            menuAnchor(
                label = stringResource("menu.terminal"),
                expanded = expandedMenu == TopMenu.TERMINAL,
                onExpandToggle = { expandedMenu = nextTopMenu(expandedMenu, TopMenu.TERMINAL) },
                onDismiss = { expandedMenu = null },
            ) {
                menuAction("menu.terminal.new", shortcut = "Ctrl+Shift+T") {
                    expandedMenu = null
                    onOpenTerminal()
                }
            }

            menuAnchor(
                label = stringResource("menu.help"),
                expanded = expandedMenu == TopMenu.HELP,
                onExpandToggle = { expandedMenu = nextTopMenu(expandedMenu, TopMenu.HELP) },
                onDismiss = { expandedMenu = null },
            ) {
                helpMenuContent(
                    onShowGettingStarted = onShowGettingStarted,
                    onShareFeedback = onShareFeedback,
                    onSupportAskimo = onSupportAskimo,
                    onCheckForUpdates = onCheckForUpdates,
                    onShowSystemDiagnostics = onShowSystemDiagnostics,
                    onClearAccountPreferences = onClearAccountPreferences,
                    onShowKeyboardShortcuts = onShowKeyboardShortcuts,
                    onShowAbout = onShowAbout,
                    closeMenu = closeMenu,
                )
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun fileMenuContent(
    mode: AppMode,
    onNewAgentWindow: (() -> Unit)?,
    agentFileEntries: List<MenuEntry>?,
    onNewChat: () -> Unit,
    onNewProject: () -> Unit,
    onSearchInSessions: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onInvalidateCaches: () -> Unit,
    onClearPreferences: () -> Unit,
    onShowSettings: () -> Unit,
    onExit: () -> Unit,
    closeMenu: () -> Unit,
) {
    menuAction(mode.newConversationMenuKey, shortcut = "Ctrl+N") {
        closeMenu()
        onNewChat()
    }
    if (onNewAgentWindow != null) {
        menuAction("menu.new.agent.window") {
            closeMenu()
            onNewAgentWindow()
        }
    }
    if (mode == AppMode.CHAT) {
        menuAction("menu.new.project", shortcut = "Ctrl+Shift+N") {
            closeMenu()
            onNewProject()
        }
    }
    menuDivider()
    if (agentFileEntries != null) {
        menuEntries(agentFileEntries, closeMenu)
        menuDivider()
    }
    if (mode == AppMode.CHAT) {
        menuAction("menu.search.sessions", shortcut = "Ctrl+Shift+F") {
            closeMenu()
            onSearchInSessions()
        }
        menuDivider()
    }
    menuAction("menu.export.backup", shortcut = "Ctrl+Shift+E") {
        closeMenu()
        onExportBackup()
    }
    menuAction("menu.import.backup", shortcut = "Ctrl+Shift+I") {
        closeMenu()
        onImportBackup()
    }
    menuDivider()
    menuAction("menu.invalidate.caches") {
        closeMenu()
        onInvalidateCaches()
    }
    menuAction("menu.clear.preferences") {
        closeMenu()
        onClearPreferences()
    }
    menuDivider()
    menuAction("settings.title", shortcut = "Ctrl+,") {
        closeMenu()
        onShowSettings()
    }
    menuDivider()
    menuAction("shortcut.quit.application", shortcut = "Ctrl+Q") {
        closeMenu()
        onExit()
    }
}

@Composable
private fun viewMenuContent(
    agentViewEntries: List<MenuEntry>?,
    onNavigateToDiscover: () -> Unit,
    onTogglePlans: (() -> Unit)?,
    onToggleAgents: (() -> Unit)?,
    onToggleProjects: (() -> Unit)?,
    onToggleResourceCollections: (() -> Unit)?,
    isPlansVisible: Boolean,
    isAgentsVisible: Boolean,
    isProjectsVisible: Boolean,
    isResourceCollectionsVisible: Boolean,
    onToggleSidebar: (() -> Unit)?,
    isSidebarExpanded: Boolean,
    isFullScreen: Boolean,
    onToggleFullScreen: () -> Unit,
    onNavigateToBookmarks: () -> Unit,
    closeMenu: () -> Unit,
) {
    val currentTheme = ThemePreferences.themeMode.value
    menuToggleAction("menu.view.appearance.system", currentTheme == ThemeMode.SYSTEM) {
        closeMenu()
        ThemePreferences.setThemeMode(ThemeMode.SYSTEM)
    }
    menuToggleAction("menu.view.appearance.light", currentTheme == ThemeMode.LIGHT) {
        closeMenu()
        ThemePreferences.setThemeMode(ThemeMode.LIGHT)
    }
    menuToggleAction("menu.view.appearance.dark", currentTheme == ThemeMode.DARK) {
        closeMenu()
        ThemePreferences.setThemeMode(ThemeMode.DARK)
    }
    menuDivider()
    if (agentViewEntries != null) {
        menuEntries(agentViewEntries, closeMenu)
        menuDivider()
    }
    menuAction("menu.view.discover", shortcut = "Ctrl+D") {
        closeMenu()
        onNavigateToDiscover()
    }
    if (FeatureFlags.arePlansEnabled && onTogglePlans != null) {
        menuToggleAction("menu.view.plans", isPlansVisible) {
            closeMenu()
            onTogglePlans()
        }
    }
    if (FeatureFlags.areAgentsEnabled && onToggleAgents != null) {
        menuToggleAction("menu.view.agents.sidebar", isAgentsVisible) {
            closeMenu()
            onToggleAgents()
        }
    }
    if (FeatureFlags.areProjectsEnabled && onToggleProjects != null) {
        menuToggleAction("menu.view.projects", isProjectsVisible) {
            closeMenu()
            onToggleProjects()
        }
    }
    if (onToggleResourceCollections != null) {
        menuToggleAction("resourcecollections.title", isResourceCollectionsVisible) {
            closeMenu()
            onToggleResourceCollections.invoke()
        }
    }
    menuDivider()
    // Agent windows have no sidebar.
    if (onToggleSidebar != null) {
        menuAction(if (isSidebarExpanded) "menu.view.hide.sidebar" else "menu.view.show.sidebar") {
            closeMenu()
            onToggleSidebar()
        }
    }
    menuAction(if (isFullScreen) "menu.view.exit.fullscreen" else "menu.view.fullscreen", shortcut = "Ctrl+Alt+F") {
        closeMenu()
        onToggleFullScreen()
    }
    menuDivider()
    menuAction("menu.view.bookmarks", shortcut = "Ctrl+Shift+B") {
        closeMenu()
        onNavigateToBookmarks()
    }
}

@Composable
private fun helpMenuContent(
    onShowGettingStarted: () -> Unit,
    onShareFeedback: () -> Unit,
    onSupportAskimo: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onShowSystemDiagnostics: () -> Unit,
    onClearAccountPreferences: (() -> Unit)?,
    onShowKeyboardShortcuts: () -> Unit,
    onShowAbout: () -> Unit,
    closeMenu: () -> Unit,
) {
    menuAction("menu.documentation") {
        closeMenu()
        val _ = runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/")) }
    }
    menuAction("menu.help.gettingstarted") {
        closeMenu()
        onShowGettingStarted()
    }
    menuAction("system.share.feedback") {
        closeMenu()
        onShareFeedback()
    }
    menuDivider()
    menuAction("menu.help.release.notes") {
        closeMenu()
        val _ = runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/changelogs/")) }
    }
    menuAction("menu.help.forum") {
        closeMenu()
        val _ = runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/forum/section/?s=help")) }
    }
    menuAction("menu.help.support.askimo") {
        closeMenu()
        onSupportAskimo()
    }
    menuDivider()
    menuAction("menu.help.check.updates") {
        closeMenu()
        onCheckForUpdates()
    }
    menuAction("menu.help.model.capabilities") {
        closeMenu()
        val _ = runCatching {
            val file = AskimoHome.base().resolve("model-capabilities-cache.json").toFile()
            if (file.exists() && Desktop.isDesktopSupported()) Desktop.getDesktop().open(file)
        }
    }
    menuAction("menu.help.diagnostics") {
        closeMenu()
        onShowSystemDiagnostics()
    }
    val devConfig = AppConfig.developer
    if (devConfig.isEnabled && devConfig.isActive && onClearAccountPreferences != null) {
        menuAction("menu.dev.clear.account.preferences") {
            closeMenu()
            onClearAccountPreferences()
        }
    }
    menuDivider()
    menuAction("menu.help.shortcuts", shortcut = "Ctrl+/") {
        closeMenu()
        onShowKeyboardShortcuts()
    }
    menuDivider()
    menuAction("menu.about") {
        closeMenu()
        onShowAbout()
    }
}

/**
 * A top-menu anchor label that opens a [Popup] positioned pixel-exactly at the bottom
 * of the label. Using [Popup] (not [DropdownMenu]) gives us full control over placement
 * and avoids the gap that Material3's internal 8 dp top padding introduces.
 */
@Composable
private fun menuAnchor(
    label: String,
    expanded: Boolean,
    onExpandToggle: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    var anchorHeightPx by remember { mutableStateOf(0) }

    Box {
        Text(
            text = label,
            style = AppTextStyles.body,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .pointerHoverIcon(PointerIcon.Hand)
                .clickableCard { onExpandToggle() }
                // Measure height so the popup can be offset to exactly the bottom edge.
                .onSizeChanged { anchorHeightPx = it.height }
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        )

        if (expanded) {
            freezeTerminalWhileShown()
            // Popup escapes the parent's clipping bounds and renders as a real overlay.
            // alignment = TopStart + offset(0, anchorHeight) puts the top-left corner of
            // the popup panel flush against the bottom edge of the anchor label.
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(x = 0, y = anchorHeightPx),
                onDismissRequest = onDismiss,
                properties = PopupProperties(focusable = true),
            ) {
                menuPanel(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp, topStart = 0.dp, topEnd = 4.dp), content)
            }
        }
    }
}

@Composable
private fun menuPanel(shape: Shape, content: @Composable () -> Unit) {
    val borderColor = AppColors.codeBlockBorderColor()
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        modifier = Modifier
            .shadow(8.dp, RoundedCornerShape(4.dp))
            .border(1.dp, borderColor, RoundedCornerShape(4.dp)),
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Max)) { content() }
    }
}

/** Renders model-built [entries]; [onClose] closes the whole menu before an action runs. */
@Composable
private fun menuEntries(entries: List<MenuEntry>, onClose: () -> Unit) {
    entries.forEach { entry ->
        when (entry) {
            is MenuEntry.Action -> menuEntryAction(entry, onClose)
            is MenuEntry.Submenu -> menuSubmenu(entry, onClose)
            MenuEntry.Separator -> menuDivider()
        }
    }
}

@Composable
private fun menuEntryAction(entry: MenuEntry.Action, onClose: () -> Unit) {
    val onClick = {
        onClose()
        entry.onClick()
    }
    val shortcut = entry.shortcut?.getDisplayString()
    val isChecked = entry.isChecked
    if (isChecked == null) {
        menuLabelAction(entry.label, shortcut, entry.isEnabled, onClick)
    } else {
        AppComponents.themedDropdownMenuItem(
            text = { Text(entry.label) },
            trailingIcon = shortcut?.let { { shortcutLabel(it, entry.isEnabled) } },
            onClick = onClick,
            isSelected = isChecked,
            enabled = entry.isEnabled,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

/** An item that opens its entries in a panel to its right. */
@Composable
private fun menuSubmenu(entry: MenuEntry.Submenu, onClose: () -> Unit) {
    var isExpanded by remember { mutableStateOf(false) }
    var itemWidthPx by remember { mutableIntStateOf(0) }
    Box(modifier = Modifier.onSizeChanged { itemWidthPx = it.width }) {
        DropdownMenuItem(
            text = { Text(entry.label) },
            trailingIcon = {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = if (entry.isEnabled) AppColors.secondaryIconColor() else AppColors.disabledContentColor(),
                    modifier = Modifier.size(16.dp),
                )
            },
            onClick = { isExpanded = !isExpanded },
            enabled = entry.isEnabled,
            modifier = if (entry.isEnabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            colors = AppColors.menuItemColors(),
        )
        if (isExpanded) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(x = itemWidthPx, y = 0),
                onDismissRequest = { isExpanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                menuPanel(RoundedCornerShape(4.dp)) { menuEntries(entry.entries, onClose) }
            }
        }
    }
}

@Composable
private fun menuAction(key: String, shortcut: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    menuLabelAction(stringResource(key), shortcut, enabled, onClick)
}

@Composable
private fun menuLabelAction(label: String, shortcut: String?, enabled: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = shortcut?.let { { shortcutLabel(it, enabled) } },
        onClick = onClick,
        enabled = enabled,
        modifier = if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        colors = AppColors.menuItemColors(),
    )
}

@Composable
private fun menuToggleAction(key: String, isSelected: Boolean, shortcut: String? = null, onClick: () -> Unit) {
    AppComponents.themedDropdownMenuItem(
        text = { Text(stringResource(key)) },
        trailingIcon = shortcut?.let { { shortcutLabel(it) } },
        onClick = onClick,
        isSelected = isSelected,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    )
}

/**
 * Renders a keyboard shortcut hint (e.g. "Ctrl+Shift+N") at the trailing edge of a
 * menu item, mirroring the accelerator labels shown beside items in the native
 * macOS menu bar (see [NativeMenuBar]).
 */
@Composable
private fun shortcutLabel(shortcut: String, enabled: Boolean = true) {
    Text(
        text = shortcut,
        style = AppTextStyles.body,
        color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.disabledContentColor(),
        modifier = Modifier.padding(start = Spacing.small),
    )
}

@Composable
private fun menuDivider() {
    HorizontalDivider(color = AppColors.codeBlockBorderColor())
}
