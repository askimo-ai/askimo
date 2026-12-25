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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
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
import io.askimo.core.util.AskimoHome
import io.askimo.ui.common.AppMode
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.clickableCard
import io.askimo.ui.terminal.freezeTerminalWhileShown
import java.awt.Desktop
import java.net.URI

private enum class TopMenu {
    FILE,
    EDIT,
    VIEW,
    TERMINAL,
    HELP,
}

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
    onToggleSidebar: () -> Unit,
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
    onNavigateToChat: (() -> Unit)? = null,
    onNavigateToAgents: (() -> Unit)? = null,
    mode: AppMode = AppMode.CHAT,
    onFind: () -> Unit = {},
    onReplace: () -> Unit = {},
    isFindEnabled: Boolean = false,
    onFindInFiles: () -> Unit = {},
    onReplaceInFiles: () -> Unit = {},
    onGoToFile: () -> Unit = {},
    onGoToDefinition: () -> Unit = {},
    onFindUsages: () -> Unit = {},
) {
    var expandedMenu by remember { mutableStateOf<TopMenu?>(null) }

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
                onExpandToggle = { expandedMenu = if (expandedMenu == TopMenu.FILE) null else TopMenu.FILE },
                onDismiss = { expandedMenu = null },
            ) {
                menuAction(mode.newConversationMenuKey, shortcut = "Ctrl+N") {
                    expandedMenu = null
                    onNewChat()
                }
                if (mode == AppMode.CHAT) {
                    menuAction("menu.new.project", shortcut = "Ctrl+Shift+N") {
                        expandedMenu = null
                        onNewProject()
                    }
                }
                menuDivider()
                if (mode == AppMode.CHAT) {
                    menuAction("menu.search.sessions", shortcut = "Ctrl+Shift+F") {
                        expandedMenu = null
                        onSearchInSessions()
                    }
                    menuDivider()
                }
                menuAction("menu.export.backup", shortcut = "Ctrl+Shift+E") {
                    expandedMenu = null
                    onExportBackup()
                }
                menuAction("menu.import.backup", shortcut = "Ctrl+Shift+I") {
                    expandedMenu = null
                    onImportBackup()
                }
                menuDivider()
                menuAction("menu.invalidate.caches") {
                    expandedMenu = null
                    onInvalidateCaches()
                }
                menuAction("menu.clear.preferences") {
                    expandedMenu = null
                    onClearPreferences()
                }
                menuDivider()
                menuAction("settings.title", shortcut = "Ctrl+,") {
                    expandedMenu = null
                    onShowSettings()
                }
                menuDivider()
                menuAction("shortcut.quit.application", shortcut = "Ctrl+Q") {
                    expandedMenu = null
                    onExit()
                }
            }

            // Edit only holds Agent items until Cut/Copy/Paste are added for both modes.
            if (mode == AppMode.AGENT) {
                menuAnchor(
                    label = stringResource("menu.edit"),
                    expanded = expandedMenu == TopMenu.EDIT,
                    onExpandToggle = { expandedMenu = if (expandedMenu == TopMenu.EDIT) null else TopMenu.EDIT },
                    onDismiss = { expandedMenu = null },
                ) {
                    menuAction("menu.find", shortcut = "Ctrl+F", enabled = isFindEnabled) {
                        expandedMenu = null
                        onFind()
                    }
                    menuAction("menu.replace", shortcut = "Ctrl+R", enabled = isFindEnabled) {
                        expandedMenu = null
                        onReplace()
                    }
                    menuDivider()
                    menuAction("menu.find.in.files", shortcut = "Ctrl+Shift+F") {
                        expandedMenu = null
                        onFindInFiles()
                    }
                    menuAction("menu.replace.in.files", shortcut = "Ctrl+Shift+R") {
                        expandedMenu = null
                        onReplaceInFiles()
                    }
                    menuDivider()
                    menuAction("menu.go.to.file", shortcut = "Ctrl+O") {
                        expandedMenu = null
                        onGoToFile()
                    }
                    menuAction("menu.go.to.definition", shortcut = "Ctrl+B", enabled = isFindEnabled) {
                        expandedMenu = null
                        onGoToDefinition()
                    }
                    menuAction("menu.find.usages", shortcut = "Alt+F7", enabled = isFindEnabled) {
                        expandedMenu = null
                        onFindUsages()
                    }
                }
            }

            menuAnchor(
                label = stringResource("menu.view"),
                expanded = expandedMenu == TopMenu.VIEW,
                onExpandToggle = { expandedMenu = if (expandedMenu == TopMenu.VIEW) null else TopMenu.VIEW },
                onDismiss = { expandedMenu = null },
            ) {
                val currentTheme = ThemePreferences.themeMode.value
                menuToggleAction("menu.view.appearance.system", currentTheme == ThemeMode.SYSTEM) {
                    expandedMenu = null
                    ThemePreferences.setThemeMode(ThemeMode.SYSTEM)
                }
                menuToggleAction("menu.view.appearance.light", currentTheme == ThemeMode.LIGHT) {
                    expandedMenu = null
                    ThemePreferences.setThemeMode(ThemeMode.LIGHT)
                }
                menuToggleAction("menu.view.appearance.dark", currentTheme == ThemeMode.DARK) {
                    expandedMenu = null
                    ThemePreferences.setThemeMode(ThemeMode.DARK)
                }
                menuDivider()

                menuAction("menu.view.discover", shortcut = "Ctrl+D") {
                    expandedMenu = null
                    onNavigateToDiscover()
                }
                if (FeatureFlags.plansEnabled && onTogglePlans != null) {
                    menuToggleAction("menu.view.plans", isPlansVisible) {
                        expandedMenu = null
                        onTogglePlans?.invoke()
                    }
                }
                if (FeatureFlags.agentsEnabled && onToggleAgents != null) {
                    menuToggleAction("menu.view.agents.sidebar", isAgentsVisible) {
                        expandedMenu = null
                        onToggleAgents?.invoke()
                    }
                }
                if (FeatureFlags.projectsEnabled && onToggleProjects != null) {
                    menuToggleAction("menu.view.projects", isProjectsVisible) {
                        expandedMenu = null
                        onToggleProjects?.invoke()
                    }
                }
                if (onToggleResourceCollections != null) {
                    menuToggleAction("resourcecollections.title", isResourceCollectionsVisible) {
                        expandedMenu = null
                        onToggleResourceCollections.invoke()
                    }
                }
                menuDivider()
                menuAction(if (isSidebarExpanded) "menu.view.hide.sidebar" else "menu.view.show.sidebar") {
                    expandedMenu = null
                    onToggleSidebar()
                }
                menuAction(if (isFullScreen) "menu.view.exit.fullscreen" else "menu.view.fullscreen", shortcut = "Ctrl+Alt+F") {
                    expandedMenu = null
                    onToggleFullScreen()
                }
                menuDivider()
                menuAction("menu.view.bookmarks", shortcut = "Ctrl+Shift+B") {
                    expandedMenu = null
                    onNavigateToBookmarks()
                }
            }

            menuAnchor(
                label = stringResource("menu.terminal"),
                expanded = expandedMenu == TopMenu.TERMINAL,
                onExpandToggle = { expandedMenu = if (expandedMenu == TopMenu.TERMINAL) null else TopMenu.TERMINAL },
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
                onExpandToggle = { expandedMenu = if (expandedMenu == TopMenu.HELP) null else TopMenu.HELP },
                onDismiss = { expandedMenu = null },
            ) {
                menuAction("menu.documentation") {
                    expandedMenu = null
                    runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/")) }
                }
                menuAction("menu.help.gettingstarted") {
                    expandedMenu = null
                    onShowGettingStarted()
                }
                menuAction("system.share.feedback") {
                    expandedMenu = null
                    onShareFeedback()
                }
                menuDivider()
                menuAction("menu.help.release.notes") {
                    expandedMenu = null
                    runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/changelogs/")) }
                }
                menuAction("menu.help.forum") {
                    expandedMenu = null
                    runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://$DOMAIN/forum/section/?s=help")) }
                }
                menuAction("menu.help.support.askimo") {
                    expandedMenu = null
                    onSupportAskimo()
                }
                menuDivider()
                menuAction("menu.help.check.updates") {
                    expandedMenu = null
                    onCheckForUpdates()
                }
                menuAction("menu.help.model.capabilities") {
                    expandedMenu = null
                    runCatching {
                        val file = AskimoHome.base().resolve("model-capabilities-cache.json").toFile()
                        if (file.exists() && Desktop.isDesktopSupported()) Desktop.getDesktop().open(file)
                    }
                }
                menuAction("menu.help.diagnostics") {
                    expandedMenu = null
                    onShowSystemDiagnostics()
                }
                val devConfig = AppConfig.developer
                if (devConfig.enabled && devConfig.active && onClearAccountPreferences != null) {
                    menuAction("menu.dev.clear.account.preferences") {
                        expandedMenu = null
                        onClearAccountPreferences()
                    }
                }
                menuDivider()
                menuAction("menu.help.shortcuts", shortcut = "Ctrl+/") {
                    expandedMenu = null
                    onShowKeyboardShortcuts()
                }
                menuDivider()
                menuAction("menu.about") {
                    expandedMenu = null
                    onShowAbout()
                }
            }
        }
        HorizontalDivider()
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
                val borderColor = AppColors.codeBlockBorderColor()
                Surface(
                    shape = RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp, topStart = 0.dp, topEnd = 4.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    modifier = Modifier
                        .shadow(8.dp, RoundedCornerShape(4.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(4.dp)),
                ) {
                    Column(modifier = Modifier.width(IntrinsicSize.Max)) { content() }
                }
            }
        }
    }
}

@Composable
private fun menuAction(key: String, shortcut: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(key)) },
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
