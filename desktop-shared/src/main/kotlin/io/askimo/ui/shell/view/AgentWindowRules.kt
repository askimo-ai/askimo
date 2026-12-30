/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.WindowPlacement
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.theme.applyAccentToColorScheme
import io.askimo.ui.common.theme.generateAppColorScheme
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.shell.ThemeState
import io.askimo.ui.shell.clampWindowGeometryToScreen
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.MainWindowCommand
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

internal const val CASCADE_OFFSET = 32

/**
 * Width, height, x and y (in that order) of a new Agent window: the main window's size, shifted down and
 * right by [CASCADE_OFFSET] for each Agent window already open ([index] counts from 0), and kept on screen.
 * Null when there is no main window to cascade off.
 */
internal fun cascadedAgentWindowBounds(main: Rectangle?, index: Int): IntArray? = main?.let { mainBounds ->
    val offset = CASCADE_OFFSET * (index + 1)
    clampWindowGeometryToScreen(
        width = mainBounds.width,
        height = mainBounds.height,
        x = mainBounds.x + offset,
        y = mainBounds.y + offset,
    )
}

internal fun toggledFullScreen(placement: WindowPlacement): WindowPlacement = if (placement == WindowPlacement.Fullscreen) {
    WindowPlacement.Floating
} else {
    WindowPlacement.Fullscreen
}

/** The window's colors: built from the user's [accent] when there is one, the app's own palette otherwise. */
internal fun agentWindowColorScheme(theme: ThemeState, accent: Color?): ColorScheme = if (accent != null) {
    applyAccentToColorScheme(accent = accent, isDark = theme.useDarkMode, paletteStyle = theme.themePaletteStyle)
} else {
    generateAppColorScheme(isDark = theme.useDarkMode, paletteStyle = theme.themePaletteStyle)
}

/**
 * What an Agent window's menus and keyboard shortcuts can do. The window's own actions are given as
 * lambdas; everything that lives only in the main window goes through [runInMain].
 */
internal class AgentWindowCommands(
    val newConversation: () -> Unit,
    val shellCommand: (AgentShellCommand) -> Unit,
    val newAgentWindow: () -> Unit,
    val toggleFullScreen: () -> Unit,
    val toggleTerminal: () -> Unit,
    val quit: () -> Unit,
    private val runInMain: (MainWindowCommand) -> Unit,
) {
    /** An action that asks the main window to run [command]. */
    fun inMain(command: MainWindowCommand): () -> Unit = { runInMain(command) }

    private val shortcuts: Map<AppShortcut, () -> Unit> = mapOf(
        AppShortcut.NEW_CHAT to newConversation,
        AppShortcut.FIND_IN_FILES to { shellCommand(AgentShellCommand.FIND_IN_FILES) },
        AppShortcut.REPLACE_IN_FILES to { shellCommand(AgentShellCommand.REPLACE_IN_FILES) },
        AppShortcut.OPEN_SETTINGS to inMain(MainWindowCommand.SHOW_SETTINGS),
        AppShortcut.SHOW_KEYBOARD_SHORTCUTS to inMain(MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS),
        AppShortcut.ENTER_FULLSCREEN to toggleFullScreen,
        AppShortcut.QUIT_APPLICATION to quit,
    )

    /** Runs the action bound to [shortcut]; false, so the key event is left alone, when it has none. */
    fun handleShortcut(shortcut: AppShortcut?): Boolean {
        val action = shortcuts[shortcut]
        action?.invoke()
        return action != null
    }
}

/**
 * Keeps [controller] informed of [window]: registers it under [id] and reports each gain of focus, and
 * tells [onFocusChange] whether the window is focused. [attach] and [detach] bracket the window's life.
 */
internal class AgentWindowFocusTracker(
    private val id: AskimoWindowId,
    private val controller: AgentWindowController,
    private val window: Window,
    private val onFocusChange: (Boolean) -> Unit,
) : WindowAdapter() {
    override fun windowGainedFocus(e: WindowEvent) = gainFocus()

    override fun windowLostFocus(e: WindowEvent) = onFocusChange(false)

    fun attach() {
        controller.registerWindow(id, window)
        window.addWindowFocusListener(this)
        if (window.isFocused) gainFocus()
    }

    fun detach() {
        window.removeWindowFocusListener(this)
        controller.unregisterWindow(id, window)
    }

    private fun gainFocus() {
        onFocusChange(true)
        controller.onWindowFocused(id)
    }
}
