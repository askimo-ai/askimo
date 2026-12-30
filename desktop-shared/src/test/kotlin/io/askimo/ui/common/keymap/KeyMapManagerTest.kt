/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.keymap

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import io.askimo.ui.common.AppMode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(InternalComposeUiApi::class)
class KeyMapManagerTest {

    private val originalScheme = KeyMapManager.modifierScheme

    @BeforeTest
    fun pinStandardScheme() {
        KeyMapManager.modifierScheme = StandardKeyModifierScheme
    }

    @AfterTest
    fun restoreScheme() {
        KeyMapManager.modifierScheme = originalScheme
    }

    private fun keyEvent(
        key: Key,
        ctrl: Boolean = false,
        shift: Boolean = false,
        alt: Boolean = false,
        meta: Boolean = false,
    ): KeyEvent = KeyEvent(
        key = key,
        type = KeyEventType.KeyDown,
        isCtrlPressed = ctrl,
        isMetaPressed = meta,
        isAltPressed = alt,
        isShiftPressed = shift,
    )

    @Test
    fun `Ctrl+N matches NEW_CHAT`() {
        assertEquals(
            KeyMapManager.AppShortcut.NEW_CHAT,
            KeyMapManager.handleKeyEvent(keyEvent(Key.N, ctrl = true)),
        )
    }

    @Test
    fun `Ctrl+Comma matches OPEN_SETTINGS`() {
        assertEquals(
            KeyMapManager.AppShortcut.OPEN_SETTINGS,
            KeyMapManager.handleKeyEvent(keyEvent(Key.Comma, ctrl = true)),
        )
    }

    @Test
    fun `Ctrl+1 and Ctrl+2 navigate to Chat and Agents`() {
        assertEquals(
            KeyMapManager.AppShortcut.NAVIGATE_TO_CHAT,
            KeyMapManager.handleKeyEvent(keyEvent(Key.One, ctrl = true)),
        )
        assertEquals(
            KeyMapManager.AppShortcut.NAVIGATE_TO_AGENTS,
            KeyMapManager.handleKeyEvent(keyEvent(Key.Two, ctrl = true)),
        )
    }

    @Test
    fun `Ctrl+Shift+N matches CREATE_PROJECT, not NEW_CHAT`() {
        assertEquals(
            KeyMapManager.AppShortcut.CREATE_PROJECT,
            KeyMapManager.handleKeyEvent(keyEvent(Key.N, ctrl = true, shift = true)),
        )
        assertNull(KeyMapManager.handleKeyEvent(keyEvent(Key.N, ctrl = true, shift = true), AppMode.AGENT))
    }

    @Test
    fun `plain N without modifiers does not match any shortcut`() {
        assertNull(KeyMapManager.handleKeyEvent(keyEvent(Key.N)))
    }

    @Test
    fun `N with only Meta (no Ctrl) does not match on non-mac`() {
        // Guards against the Windows/Super key accidentally being treated as a modifier.
        assertNull(KeyMapManager.handleKeyEvent(keyEvent(Key.N, meta = true)))
    }

    @Test
    fun `Ctrl+Alt+F matches ENTER_FULLSCREEN, not SEARCH_IN_CHAT`() {
        assertEquals(
            KeyMapManager.AppShortcut.ENTER_FULLSCREEN,
            KeyMapManager.handleKeyEvent(keyEvent(Key.F, ctrl = true, alt = true)),
        )
    }

    @Test
    fun `plain Ctrl+F still matches SEARCH_IN_CHAT`() {
        assertEquals(
            KeyMapManager.AppShortcut.SEARCH_IN_CHAT,
            KeyMapManager.handleKeyEvent(keyEvent(Key.F, ctrl = true)),
        )
    }

    @Test
    fun `Ctrl+Shift+V matches TOGGLE_MARKDOWN_PREVIEW`() {
        assertEquals(
            KeyMapManager.AppShortcut.TOGGLE_MARKDOWN_PREVIEW,
            KeyMapManager.handleKeyEvent(keyEvent(Key.V, ctrl = true, shift = true)),
        )
    }

    @Test
    fun `Ctrl+O matches OPEN_AGENT_FILE`() {
        assertEquals(
            KeyMapManager.AppShortcut.OPEN_AGENT_FILE,
            KeyMapManager.handleKeyEvent(keyEvent(Key.O, ctrl = true)),
        )
    }

    @Test
    fun `Alt+F1 matches REVEAL_OPEN_AGENT_FILE`() {
        assertEquals(
            KeyMapManager.AppShortcut.REVEAL_OPEN_AGENT_FILE,
            KeyMapManager.handleKeyEvent(keyEvent(Key.F1, alt = true)),
        )
    }

    @Test
    fun `Ctrl+Shift+F matches GLOBAL_SEARCH without a mode and in Chat mode`() {
        assertEquals(
            KeyMapManager.AppShortcut.GLOBAL_SEARCH,
            KeyMapManager.handleKeyEvent(keyEvent(Key.F, ctrl = true, shift = true)),
        )
        assertEquals(
            KeyMapManager.AppShortcut.GLOBAL_SEARCH,
            KeyMapManager.handleKeyEvent(keyEvent(Key.F, ctrl = true, shift = true), AppMode.CHAT),
        )
    }

    @Test
    fun `Ctrl+Shift+F matches FIND_IN_FILES only in Agent mode`() {
        assertEquals(
            KeyMapManager.AppShortcut.FIND_IN_FILES,
            KeyMapManager.handleKeyEvent(keyEvent(Key.F, ctrl = true, shift = true), AppMode.AGENT),
        )
    }

    @Test
    fun `Ctrl+Shift+R matches REPLACE_IN_FILES only in Agent mode`() {
        val event = keyEvent(Key.R, ctrl = true, shift = true)
        assertEquals(KeyMapManager.AppShortcut.REPLACE_IN_FILES, KeyMapManager.handleKeyEvent(event, AppMode.AGENT))
        assertNull(KeyMapManager.handleKeyEvent(event, AppMode.CHAT))
        assertNull(KeyMapManager.handleKeyEvent(event))
    }

    @Test
    fun `Ctrl+R matches REPLACE_IN_EDITOR only in Agent mode`() {
        val event = keyEvent(Key.R, ctrl = true)
        assertEquals(KeyMapManager.AppShortcut.REPLACE_IN_EDITOR, KeyMapManager.handleKeyEvent(event, AppMode.AGENT))
        assertNull(KeyMapManager.handleKeyEvent(event, AppMode.CHAT))
        assertNull(KeyMapManager.handleKeyEvent(event))
    }

    @Test
    fun `Ctrl+B and Alt+F7 go to definition and find usages only in Agent mode`() {
        val goToDefinition = keyEvent(Key.B, ctrl = true)
        val findUsages = keyEvent(Key.F7, alt = true)
        assertEquals(KeyMapManager.AppShortcut.GO_TO_DEFINITION, KeyMapManager.handleKeyEvent(goToDefinition, AppMode.AGENT))
        assertEquals(KeyMapManager.AppShortcut.FIND_USAGES, KeyMapManager.handleKeyEvent(findUsages, AppMode.AGENT))
        assertNull(KeyMapManager.handleKeyEvent(goToDefinition, AppMode.CHAT))
        assertNull(KeyMapManager.handleKeyEvent(findUsages))
    }

    @Test
    fun `Shift+Alt+F formats only in Agent mode and leaves Ctrl+Alt+F to full screen`() {
        val event = keyEvent(Key.F, shift = true, alt = true)
        assertEquals(KeyMapManager.AppShortcut.FORMAT_DOCUMENT, KeyMapManager.handleKeyEvent(event, AppMode.AGENT))
        assertNull(KeyMapManager.handleKeyEvent(event, AppMode.CHAT))
        assertNull(KeyMapManager.handleKeyEvent(event))
        assertEquals(
            KeyMapManager.AppShortcut.ENTER_FULLSCREEN,
            KeyMapManager.handleKeyEvent(keyEvent(Key.F, ctrl = true, alt = true), AppMode.AGENT),
        )
        assertEquals("Shift+Alt+F", KeyMapManager.AppShortcut.FORMAT_DOCUMENT.getDisplayString())
    }

    @Test
    fun `Run at Caret is Ctrl+Shift+F10 on Windows and Linux and Ctrl+Shift+R on macOS, apart from Replace in Files`() {
        val standard = keyEvent(Key.F10, ctrl = true, shift = true)
        val ctrlShiftR = keyEvent(Key.R, ctrl = true, shift = true)
        assertEquals(KeyMapManager.AppShortcut.RUN_AT_CARET, KeyMapManager.handleKeyEvent(standard, AppMode.AGENT))
        assertNull(KeyMapManager.handleKeyEvent(standard, AppMode.CHAT))
        assertEquals(KeyMapManager.AppShortcut.REPLACE_IN_FILES, KeyMapManager.handleKeyEvent(ctrlShiftR, AppMode.AGENT))
        assertEquals("Ctrl+Shift+F10", KeyMapManager.AppShortcut.RUN_AT_CARET.getDisplayString())

        KeyMapManager.modifierScheme = MacKeyModifierScheme
        assertEquals(KeyMapManager.AppShortcut.RUN_AT_CARET, KeyMapManager.handleKeyEvent(ctrlShiftR, AppMode.AGENT))
        assertEquals(
            KeyMapManager.AppShortcut.REPLACE_IN_FILES,
            KeyMapManager.handleKeyEvent(keyEvent(Key.R, meta = true, shift = true), AppMode.AGENT),
        )
        assertNull(KeyMapManager.handleKeyEvent(standard, AppMode.AGENT))
        assertEquals("⌃⇧R", KeyMapManager.AppShortcut.RUN_AT_CARET.getDisplayString())
    }

    @Test
    fun `function keys are labelled by name`() {
        assertEquals("Alt+F7", KeyMapManager.AppShortcut.FIND_USAGES.getDisplayString())
        assertEquals("Alt+F1", KeyMapManager.AppShortcut.REVEAL_OPEN_AGENT_FILE.getDisplayString())
        assertEquals("F7", MacKeyModifierScheme.keyLabel(Key.F7))
    }

    @Test
    fun `getDisplayString does not duplicate the primary modifier on non-mac`() {
        // NEW_CHAT only requires the primary modifier (Ctrl on Windows/Linux) — the display
        // string must show "Ctrl+N", not something with a duplicated "Ctrl".
        val display = KeyMapManager.AppShortcut.NEW_CHAT.getDisplayString()
        assertEquals(1, display.count { it == '+' }, "expected exactly one '+' separator in '$display'")
        assertEquals("Ctrl+N", display)
    }

    // ── Component-local shortcuts (ChatInputField.kt / ChatView.kt) ──────────────────────────
    //
    // Unlike NEW_CHAT/OPEN_SETTINGS/etc. above, none of the shortcuts below are registered in
    // NativeMenuBar.kt — they have no menu or native OS accelerator on any platform, mac
    // included. They're matched purely via KeyMapManager.handleKeyEvent() from inside
    // onPreviewKeyEvent handlers scoped to the chat input field / chat view, which reliably
    // self-focus whenever rendered. So unlike the Main.kt-dispatcher shortcuts, these were
    // never affected by the "nothing has Compose focus" bug — but they were just as broken by
    // the modifier-matching bug on Windows/Linux (see KeyModifierScheme.kt), since that bug
    // affected every `requiresPrimaryModifier` shortcut uniformly, regardless of whether a menu
    // was involved at all.

    @Test
    fun `Ctrl+Shift+A matches ATTACH_FILE`() {
        assertEquals(
            KeyMapManager.AppShortcut.ATTACH_FILE,
            KeyMapManager.handleKeyEvent(keyEvent(Key.A, ctrl = true, shift = true)),
        )
    }

    @Test
    fun `Ctrl+Shift+M matches TOGGLE_VOICE_RECORDING`() {
        assertEquals(
            KeyMapManager.AppShortcut.TOGGLE_VOICE_RECORDING,
            KeyMapManager.handleKeyEvent(keyEvent(Key.M, ctrl = true, shift = true)),
        )
    }

    @Test
    fun `plain Enter matches SEND_MESSAGE, not NEW_LINE`() {
        assertEquals(
            KeyMapManager.AppShortcut.SEND_MESSAGE,
            KeyMapManager.handleKeyEvent(keyEvent(Key.Enter)),
        )
    }

    @Test
    fun `Shift+Enter matches NEW_LINE, not SEND_MESSAGE`() {
        assertEquals(
            KeyMapManager.AppShortcut.NEW_LINE,
            KeyMapManager.handleKeyEvent(keyEvent(Key.Enter, shift = true)),
        )
    }

    @Test
    fun `Ctrl+Shift+J matches FOCUS_MESSAGE_LIST`() {
        assertEquals(
            KeyMapManager.AppShortcut.FOCUS_MESSAGE_LIST,
            KeyMapManager.handleKeyEvent(keyEvent(Key.J, ctrl = true, shift = true)),
        )
    }

    @Test
    fun `Ctrl+Shift+L matches TOGGLE_LAST_RESPONSE_PLAYBACK`() {
        assertEquals(
            KeyMapManager.AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK,
            KeyMapManager.handleKeyEvent(keyEvent(Key.L, ctrl = true, shift = true)),
        )
    }

    @Test
    fun `Ctrl+Tab and Ctrl+Shift+Tab match Agent tab navigation`() {
        assertEquals(
            KeyMapManager.AppShortcut.NEXT_AGENT_TAB,
            KeyMapManager.handleKeyEvent(keyEvent(Key.Tab, ctrl = true)),
        )
        assertEquals(
            KeyMapManager.AppShortcut.PREVIOUS_AGENT_TAB,
            KeyMapManager.handleKeyEvent(keyEvent(Key.Tab, ctrl = true, shift = true)),
        )
    }

    @Test
    fun `Agent tab close and jump shortcuts match their modifiers`() {
        assertEquals(
            KeyMapManager.AppShortcut.CLOSE_AGENT_TAB,
            KeyMapManager.handleKeyEvent(keyEvent(Key.W, ctrl = true)),
        )
        assertEquals(
            KeyMapManager.AppShortcut.REOPEN_CLOSED_AGENT_TAB,
            KeyMapManager.handleKeyEvent(keyEvent(Key.W, ctrl = true, shift = true)),
        )
        assertEquals(
            KeyMapManager.AppShortcut.SELECT_AGENT_TAB_1,
            KeyMapManager.handleKeyEvent(keyEvent(Key.One, alt = true)),
        )
    }

    @Test
    fun `plain Escape matches CLOSE_SEARCH`() {
        assertEquals(
            KeyMapManager.AppShortcut.CLOSE_SEARCH,
            KeyMapManager.handleKeyEvent(keyEvent(Key.Escape)),
        )
    }

    @Test
    fun `Ctrl+G matches NEXT_SEARCH_RESULT, not PREVIOUS_SEARCH_RESULT`() {
        assertEquals(
            KeyMapManager.AppShortcut.NEXT_SEARCH_RESULT,
            KeyMapManager.handleKeyEvent(keyEvent(Key.G, ctrl = true)),
        )
    }

    @Test
    fun `Ctrl+Shift+G matches PREVIOUS_SEARCH_RESULT, not NEXT_SEARCH_RESULT`() {
        assertEquals(
            KeyMapManager.AppShortcut.PREVIOUS_SEARCH_RESULT,
            KeyMapManager.handleKeyEvent(keyEvent(Key.G, ctrl = true, shift = true)),
        )
    }
}
