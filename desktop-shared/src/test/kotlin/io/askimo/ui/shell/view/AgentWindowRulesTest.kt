/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.WindowPlacement
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.LayoutDensity
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePaletteStyle
import io.askimo.ui.common.theme.applyAccentToColorScheme
import io.askimo.ui.common.theme.generateAppColorScheme
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.shell.ThemeState
import io.askimo.ui.shell.clampWindowGeometryToScreen
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.MainWindowCommand
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.WindowEvent
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentWindowCascadeTest {
    @Test
    fun `without a main window there is nothing to cascade off`() {
        assertNull(cascadedAgentWindowBounds(null, 0))
    }

    @Test
    fun `each open Agent window pushes the next one a step further down and right`() {
        val main = Rectangle(10, 20, 800, 600)

        assertContentEquals(intArrayOf(800, 600, 42, 52), cascadedAgentWindowBounds(main, 0))
        assertContentEquals(intArrayOf(800, 600, 74, 84), cascadedAgentWindowBounds(main, 1))
        assertContentEquals(intArrayOf(800, 600, 106, 116), cascadedAgentWindowBounds(main, 2))
    }

    @Test
    fun `the cascaded window is kept on screen the way every saved window geometry is`() {
        val main = Rectangle(100_000, 100_000, 100_000, 100_000)

        assertContentEquals(
            clampWindowGeometryToScreen(width = 100_000, height = 100_000, x = 100_032, y = 100_032),
            cascadedAgentWindowBounds(main, 0),
        )
    }
}

class AgentWindowFullScreenTest {
    @Test
    fun `full screen toggles between full screen and a floating window`() {
        assertEquals(WindowPlacement.Fullscreen, toggledFullScreen(WindowPlacement.Floating))
        assertEquals(WindowPlacement.Floating, toggledFullScreen(WindowPlacement.Fullscreen))
        assertEquals(WindowPlacement.Fullscreen, toggledFullScreen(WindowPlacement.Maximized))
    }
}

class AgentWindowColorSchemeTest {
    private fun theme(isDark: Boolean, style: ThemePaletteStyle = ThemePaletteStyle.LITERAL) = ThemeState(
        themeMode = if (isDark) ThemeMode.DARK else ThemeMode.LIGHT,
        useDarkMode = isDark,
        fontSettings = FontSettings(),
        layoutDensity = LayoutDensity.COMFORTABLE,
        locale = Locale.ENGLISH,
        backgroundImage = BackgroundImage.None,
        accentColorHex = null,
        themePaletteStyle = style,
    )

    private val accent = Color(0xFFD32F2F)

    @Test
    fun `an accent colors the window from the accent`() {
        val scheme = agentWindowColorScheme(theme(isDark = false), accent)
        val expected = applyAccentToColorScheme(accent, isDark = false, paletteStyle = ThemePaletteStyle.LITERAL)

        assertEquals(expected.primary, scheme.primary)
        assertEquals(expected.background, scheme.background)
        assertNotEquals(generateAppColorScheme(isDark = false).primary, scheme.primary)
    }

    @Test
    fun `without an accent the window uses the app palette`() {
        val scheme = agentWindowColorScheme(theme(isDark = false), null)
        val expected = generateAppColorScheme(isDark = false, paletteStyle = ThemePaletteStyle.LITERAL)

        assertEquals(expected.primary, scheme.primary)
        assertEquals(expected.background, scheme.background)
    }

    @Test
    fun `dark mode and the palette style are both followed`() {
        assertNotEquals(
            agentWindowColorScheme(theme(isDark = false), null).background,
            agentWindowColorScheme(theme(isDark = true), null).background,
        )
        assertEquals(
            applyAccentToColorScheme(accent, isDark = true, paletteStyle = ThemePaletteStyle.VIBRANT).primary,
            agentWindowColorScheme(theme(isDark = true, style = ThemePaletteStyle.VIBRANT), accent).primary,
        )
        assertNotEquals(
            agentWindowColorScheme(theme(isDark = false, style = ThemePaletteStyle.VIBRANT), accent).primary,
            agentWindowColorScheme(theme(isDark = false, style = ThemePaletteStyle.SOFT), accent).primary,
        )
    }
}

class AgentWindowCommandsTest {
    private val calls = mutableListOf<String>()

    private val commands = AgentWindowCommands(
        newConversation = { calls += "newConversation" },
        shellCommand = { calls += "shell:$it" },
        newAgentWindow = { calls += "newAgentWindow" },
        toggleFullScreen = { calls += "toggleFullScreen" },
        toggleTerminal = { calls += "toggleTerminal" },
        quit = { calls += "quit" },
        runInMain = { calls += "main:$it" },
    )

    @Test
    fun `every window shortcut runs its own action and consumes the key`() {
        val expected = mapOf(
            AppShortcut.NEW_CHAT to "newConversation",
            AppShortcut.FIND_IN_FILES to "shell:${AgentShellCommand.FIND_IN_FILES}",
            AppShortcut.REPLACE_IN_FILES to "shell:${AgentShellCommand.REPLACE_IN_FILES}",
            AppShortcut.OPEN_SETTINGS to "main:${MainWindowCommand.SHOW_SETTINGS}",
            AppShortcut.SHOW_KEYBOARD_SHORTCUTS to "main:${MainWindowCommand.SHOW_KEYBOARD_SHORTCUTS}",
            AppShortcut.ENTER_FULLSCREEN to "toggleFullScreen",
            AppShortcut.QUIT_APPLICATION to "quit",
        )

        expected.forEach { (shortcut, call) ->
            calls.clear()
            assertTrue(commands.handleShortcut(shortcut), "$shortcut should be consumed")
            assertEquals(listOf(call), calls, "$shortcut should run only $call")
        }
    }

    @Test
    fun `a key that is not a window shortcut is left alone`() {
        assertFalse(commands.handleShortcut(AppShortcut.GLOBAL_SEARCH))
        assertFalse(commands.handleShortcut(null))
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `main window actions run only when invoked and carry their own command`() {
        val about = commands.inMain(MainWindowCommand.SHOW_ABOUT)
        val bookmarks = commands.inMain(MainWindowCommand.NAVIGATE_TO_BOOKMARKS)
        assertEquals(emptyList(), calls)

        bookmarks()
        about()
        about()

        assertEquals(
            listOf(
                "main:${MainWindowCommand.NAVIGATE_TO_BOOKMARKS}",
                "main:${MainWindowCommand.SHOW_ABOUT}",
                "main:${MainWindowCommand.SHOW_ABOUT}",
            ),
            calls,
        )
    }

    @Test
    fun `the menus get the window's own actions as they were given`() {
        commands.newConversation()
        commands.shellCommand(AgentShellCommand.FIND)
        commands.newAgentWindow()
        commands.toggleTerminal()

        assertEquals(listOf("newConversation", "shell:${AgentShellCommand.FIND}", "newAgentWindow", "toggleTerminal"), calls)
    }
}

class AgentWindowFocusTrackerTest {
    private val controller = AgentWindowController()
    private val id: AskimoWindowId.Agent = run {
        controller.openInNewWindow(null)
        controller.windows.single().id
    }
    private val window = mock<Window>()
    private val focusChanges = mutableListOf<Boolean>()
    private val tracker = AgentWindowFocusTracker(id, controller, window) { focusChanges += it }

    private fun event(type: Int) = WindowEvent(window, type)

    @Test
    fun `attaching registers the window and listens for focus`() {
        val bounds = Rectangle(1, 2, 3, 4)
        whenever(window.bounds).thenReturn(bounds)

        tracker.attach()

        verify(window).addWindowFocusListener(tracker)
        assertEquals(bounds, controller.boundsOf(id))
        assertEquals(emptyList(), focusChanges)
        assertEquals(AskimoWindowId.Main, controller.activeWindowId)
    }

    @Test
    fun `a window that already has focus when attached reports it at once`() {
        whenever(window.isFocused).thenReturn(true)

        tracker.attach()

        assertEquals(listOf(true), focusChanges)
        assertEquals(id, controller.activeWindowId)
    }

    @Test
    fun `gaining and losing focus is reported, and only gaining makes it the active window`() {
        tracker.windowGainedFocus(event(WindowEvent.WINDOW_GAINED_FOCUS))
        assertEquals(listOf(true), focusChanges)
        assertEquals(id, controller.activeWindowId)

        controller.onWindowFocused(AskimoWindowId.Main)
        tracker.windowLostFocus(event(WindowEvent.WINDOW_LOST_FOCUS))

        assertEquals(listOf(true, false), focusChanges)
        assertEquals(AskimoWindowId.Main, controller.activeWindowId)
    }

    @Test
    fun `detaching stops listening and unregisters the window`() {
        whenever(window.bounds).thenReturn(Rectangle(1, 2, 3, 4))
        tracker.attach()

        tracker.detach()

        verify(window).removeWindowFocusListener(tracker)
        assertNull(controller.boundsOf(id))
    }

    @Test
    fun `detaching leaves a window registered by someone else alone`() {
        val other = mock<Window>()
        whenever(other.bounds).thenReturn(Rectangle(9, 9, 9, 9))
        tracker.attach()
        controller.registerWindow(id, other)

        tracker.detach()

        assertEquals(Rectangle(9, 9, 9, 9), controller.boundsOf(id))
    }
}
