/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.keymap

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import io.askimo.core.i18n.LocalizationManager
import io.askimo.ui.common.AppMode

/**
 * Centralized keyboard shortcut manager for the Askimo Desktop application.
 * Handles all keyboard shortcuts and provides platform-specific key mappings.
 */
object KeyMapManager {
    // Per-platform modifier-key differences (see KeyModifierScheme.kt). Internal and mutable
    // so tests can pin a specific scheme instead of depending on the host OS.
    internal var modifierScheme: KeyModifierScheme = KeyModifierScheme.forCurrentPlatform()

    /**
     * Defines all application shortcuts. [standardKey], when set, replaces [key] on Windows/Linux, for shortcuts whose
     * macOS key is taken there.
     */
    enum class AppShortcut(
        val descriptionKey: String,
        val key: Key,
        val modes: Set<AppMode> = AppMode.entries.toSet(),
        val isPrimaryModifierRequired: Boolean = false,
        val isShiftRequired: Boolean = false,
        val isAltRequired: Boolean = false,
        val isCtrlRequired: Boolean = false,
        val standardKey: Key? = null,
    ) {
        // Global shortcuts
        NEW_CHAT("shortcut.new.chat", Key.N, isPrimaryModifierRequired = true),
        SEARCH_IN_CHAT("shortcut.search.in.chat", Key.F, isPrimaryModifierRequired = true),
        GLOBAL_SEARCH(
            "shortcut.global.search",
            Key.F,
            modes = setOf(AppMode.CHAT),
            isPrimaryModifierRequired = true,
            isShiftRequired = true,
        ),
        FIND_IN_FILES(
            "shortcut.find.in.files",
            Key.F,
            modes = setOf(AppMode.AGENT),
            isPrimaryModifierRequired = true,
            isShiftRequired = true,
        ),
        REPLACE_IN_FILES(
            "shortcut.replace.in.files",
            Key.R,
            modes = setOf(AppMode.AGENT),
            isPrimaryModifierRequired = true,
            isShiftRequired = true,
        ),

        // Handled only by the focused Agent editor, so Ctrl+R still reaches the terminal's reverse search.
        REPLACE_IN_EDITOR(
            "shortcut.replace.in.editor",
            Key.R,
            modes = setOf(AppMode.AGENT),
            isPrimaryModifierRequired = true,
        ),

        // Handled by the focused Agent editor, which knows the caret; the window handlers skip them.
        GO_TO_DEFINITION(
            "shortcut.go.to.definition",
            Key.B,
            modes = setOf(AppMode.AGENT),
            isPrimaryModifierRequired = true,
        ),
        FIND_USAGES(
            "shortcut.find.usages",
            Key.F7,
            modes = setOf(AppMode.AGENT),
            isAltRequired = true,
        ),
        FORMAT_DOCUMENT(
            "shortcut.format.document",
            Key.F,
            modes = setOf(AppMode.AGENT),
            isShiftRequired = true,
            isAltRequired = true,
        ),

        // ⌃⇧R on macOS and Ctrl+Shift+F10 elsewhere, as in IntelliJ: Ctrl+Shift+R is Replace in Files there.
        RUN_AT_CARET(
            "shortcut.run.at.caret",
            Key.R,
            modes = setOf(AppMode.AGENT),
            isShiftRequired = true,
            isCtrlRequired = true,
            standardKey = Key.F10,
        ),
        QUICK_OPEN_SESSION("shortcut.quick.open.session", Key.K, isPrimaryModifierRequired = true),
        TOGGLE_CHAT_HISTORY("shortcut.toggle.chat.history", Key.H, isPrimaryModifierRequired = true),
        OPEN_SETTINGS("shortcut.open.settings", Key.Comma, isPrimaryModifierRequired = true),
        STOP_AI_RESPONSE("shortcut.stop.ai.response", Key.S, isPrimaryModifierRequired = true),
        QUIT_APPLICATION("shortcut.quit.application", Key.Q, isPrimaryModifierRequired = true),
        SHOW_KEYBOARD_SHORTCUTS("shortcut.show.keyboard.shortcuts", Key.Slash, isPrimaryModifierRequired = true),

        // View shortcuts
        // Uses Alt (not Ctrl) as the extra modifier: on non-mac platforms the "primary
        // modifier" collapses onto Ctrl, so pairing it with an explicit requiresCtrl here
        // would be indistinguishable from SEARCH_IN_CHAT's plain Ctrl+F. Alt stays a
        // distinct physical key on every platform, keeping this shortcut unambiguous.
        ENTER_FULLSCREEN("shortcut.enter.fullscreen", Key.F, isPrimaryModifierRequired = true, isAltRequired = true),
        NAVIGATE_TO_CHAT("shortcut.navigate.to.chat", Key.One, isPrimaryModifierRequired = true),
        NAVIGATE_TO_AGENTS("shortcut.navigate.to.agents", Key.Two, isPrimaryModifierRequired = true),
        NAVIGATE_TO_SESSIONS("shortcut.navigate.to.sessions", Key.E, isPrimaryModifierRequired = true),
        NAVIGATE_TO_PROJECTS("shortcut.navigate.to.projects", Key.P, isPrimaryModifierRequired = true),
        NAVIGATE_TO_BOOKMARKS("shortcut.navigate.to.bookmarks", Key.B, isPrimaryModifierRequired = true, isShiftRequired = true),

        // Project shortcuts
        CREATE_PROJECT(
            "shortcut.create.project",
            Key.N,
            modes = setOf(AppMode.CHAT),
            isPrimaryModifierRequired = true,
            isShiftRequired = true,
        ),

        // Terminal shortcuts
        NEW_TERMINAL("shortcut.new.terminal", Key.T, isPrimaryModifierRequired = true, isShiftRequired = true),

        // Backup shortcuts
        EXPORT_BACKUP("shortcut.export.backup", Key.E, isPrimaryModifierRequired = true, isShiftRequired = true),
        IMPORT_BACKUP("shortcut.import.backup", Key.I, isPrimaryModifierRequired = true, isShiftRequired = true),

        // Search shortcuts (platform-specific)
        CLOSE_SEARCH("shortcut.close.search", Key.Escape),
        NEXT_SEARCH_RESULT("shortcut.next.search.result", Key.G, isPrimaryModifierRequired = true),
        PREVIOUS_SEARCH_RESULT("shortcut.previous.search.result", Key.G, isPrimaryModifierRequired = true, isShiftRequired = true),

        // Input shortcuts
        ATTACH_FILE("shortcut.attach.file", Key.A, isPrimaryModifierRequired = true, isShiftRequired = true),
        TOGGLE_VOICE_RECORDING("shortcut.toggle.voice.recording", Key.M, isPrimaryModifierRequired = true, isShiftRequired = true),
        SEND_MESSAGE("shortcut.send.message", Key.Enter),
        NEW_LINE("shortcut.new.line", Key.Enter, isShiftRequired = true),

        // Voice playback / accessibility shortcuts
        TOGGLE_LAST_RESPONSE_PLAYBACK(
            "shortcut.toggle.last.response.playback",
            Key.L,
            isPrimaryModifierRequired = true,
            isShiftRequired = true,
        ),
        FOCUS_MESSAGE_LIST("shortcut.focus.message.list", Key.J, isPrimaryModifierRequired = true, isShiftRequired = true),

        // Agent workspace tabs
        NEXT_AGENT_TAB("shortcut.next.agent.tab", Key.Tab, isCtrlRequired = true),
        PREVIOUS_AGENT_TAB("shortcut.previous.agent.tab", Key.Tab, isCtrlRequired = true, isShiftRequired = true),
        CLOSE_AGENT_TAB("shortcut.close.agent.tab", Key.W, isPrimaryModifierRequired = true),
        REOPEN_CLOSED_AGENT_TAB("shortcut.reopen.closed.agent.tab", Key.W, isPrimaryModifierRequired = true, isShiftRequired = true),
        TOGGLE_MARKDOWN_PREVIEW("shortcut.toggle.markdown.preview", Key.V, isPrimaryModifierRequired = true, isShiftRequired = true),
        SELECT_AGENT_TAB_1("shortcut.select.agent.tab", Key.One, isAltRequired = true),
        SELECT_AGENT_TAB_2("shortcut.select.agent.tab", Key.Two, isAltRequired = true),
        SELECT_AGENT_TAB_3("shortcut.select.agent.tab", Key.Three, isAltRequired = true),
        SELECT_AGENT_TAB_4("shortcut.select.agent.tab", Key.Four, isAltRequired = true),
        SELECT_AGENT_TAB_5("shortcut.select.agent.tab", Key.Five, isAltRequired = true),
        SELECT_AGENT_TAB_6("shortcut.select.agent.tab", Key.Six, isAltRequired = true),
        SELECT_AGENT_TAB_7("shortcut.select.agent.tab", Key.Seven, isAltRequired = true),
        SELECT_AGENT_TAB_8("shortcut.select.agent.tab", Key.Eight, isAltRequired = true),
        SELECT_AGENT_TAB_9("shortcut.select.agent.tab", Key.Nine, isAltRequired = true),
        OPEN_AGENT_FILE("shortcut.quick.open.agent.file", Key.O, isPrimaryModifierRequired = true),
        REVEAL_OPEN_AGENT_FILE("shortcut.reveal.open.agent.file", Key.F1, isAltRequired = true),
        ADD_SELECTION_TO_AGENT("shortcut.add.selection.to.agent", Key.L, isPrimaryModifierRequired = true),
        ;

        /**
         * Gets the localized description for this shortcut
         */
        fun getDescription(): String = LocalizationManager.getString(descriptionKey)

        private val modifiers: ShortcutModifiers
            get() = ShortcutModifiers(isPrimaryModifierRequired, isCtrlRequired, isShiftRequired, isAltRequired)

        /** The key pressed with the modifiers on this OS. */
        val platformKey: Key
            get() = modifierScheme.platformKey(key, standardKey)

        /**
         * Checks if this shortcut matches the given key event. Modifier matching is fully
         * delegated to [KeyModifierScheme] — see that file for why macOS vs. Windows/Linux
         * differences live there instead of as inline branches here.
         */
        fun matches(keyEvent: KeyEvent): Boolean = keyEvent.key == platformKey && modifierScheme.matches(modifiers, keyEvent)

        /**
         * Returns a human-readable string for this shortcut
         */
        fun getDisplayString(): String {
            val parts = modifierScheme.modifierLabels(modifiers).toMutableList()
            parts.add(modifierScheme.keyLabel(platformKey))
            return parts.joinToString(modifierScheme.displaySeparator)
        }
    }

    /**
     * Handles a key event and returns the matching shortcut, if any
     */
    fun handleKeyEvent(keyEvent: KeyEvent, mode: AppMode? = null): AppShortcut? {
        if (keyEvent.type != KeyEventType.KeyDown) return null
        val activeMode = mode ?: AppMode.CHAT
        return AppShortcut.entries.firstOrNull {
            activeMode in it.modes && it.matches(keyEvent)
        }
    }

    /**
     * Gets all shortcuts grouped by category
     * Useful for displaying shortcuts in settings or help screens
     */
    fun getAllShortcuts(): Map<String, List<AppShortcut>> = mapOf(
        LocalizationManager.getString("shortcut.category.global") to listOf(
            AppShortcut.NEW_CHAT,
            AppShortcut.SEARCH_IN_CHAT,
            AppShortcut.GLOBAL_SEARCH,
            AppShortcut.QUICK_OPEN_SESSION,
            AppShortcut.TOGGLE_CHAT_HISTORY,
            AppShortcut.OPEN_SETTINGS,
            AppShortcut.STOP_AI_RESPONSE,
            AppShortcut.QUIT_APPLICATION,
            AppShortcut.SHOW_KEYBOARD_SHORTCUTS,
        ),
        LocalizationManager.getString("shortcut.category.file") to listOf(
            AppShortcut.EXPORT_BACKUP,
            AppShortcut.IMPORT_BACKUP,
        ),
        LocalizationManager.getString("shortcut.category.view") to listOf(
            AppShortcut.NAVIGATE_TO_CHAT,
            AppShortcut.NAVIGATE_TO_AGENTS,
            AppShortcut.NAVIGATE_TO_SESSIONS,
            AppShortcut.NAVIGATE_TO_PROJECTS,
            AppShortcut.NAVIGATE_TO_BOOKMARKS,
            AppShortcut.ENTER_FULLSCREEN,
        ),
        LocalizationManager.getString("shortcut.category.project") to listOf(
            AppShortcut.CREATE_PROJECT,
        ),
        LocalizationManager.getString("shortcut.category.terminal") to listOf(
            AppShortcut.NEW_TERMINAL,
        ),
        LocalizationManager.getString("shortcut.category.search") to listOf(
            AppShortcut.CLOSE_SEARCH,
            AppShortcut.NEXT_SEARCH_RESULT,
            AppShortcut.PREVIOUS_SEARCH_RESULT,
        ),
        LocalizationManager.getString("shortcut.category.input") to listOf(
            AppShortcut.ATTACH_FILE,
            AppShortcut.TOGGLE_VOICE_RECORDING,
            AppShortcut.SEND_MESSAGE,
            AppShortcut.NEW_LINE,
            AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK,
            AppShortcut.FOCUS_MESSAGE_LIST,
        ),
        LocalizationManager.getString("shortcut.category.agent") to listOf(
            AppShortcut.FIND_IN_FILES,
            AppShortcut.REPLACE_IN_FILES,
            AppShortcut.REPLACE_IN_EDITOR,
            AppShortcut.GO_TO_DEFINITION,
            AppShortcut.FIND_USAGES,
            AppShortcut.FORMAT_DOCUMENT,
            AppShortcut.RUN_AT_CARET,
            AppShortcut.NEXT_AGENT_TAB,
            AppShortcut.PREVIOUS_AGENT_TAB,
            AppShortcut.CLOSE_AGENT_TAB,
            AppShortcut.REOPEN_CLOSED_AGENT_TAB,
            AppShortcut.TOGGLE_MARKDOWN_PREVIEW,
            AppShortcut.OPEN_AGENT_FILE,
            AppShortcut.REVEAL_OPEN_AGENT_FILE,
            AppShortcut.ADD_SELECTION_TO_AGENT,
            AppShortcut.SELECT_AGENT_TAB_1,
            AppShortcut.SELECT_AGENT_TAB_2,
            AppShortcut.SELECT_AGENT_TAB_3,
            AppShortcut.SELECT_AGENT_TAB_4,
            AppShortcut.SELECT_AGENT_TAB_5,
            AppShortcut.SELECT_AGENT_TAB_6,
            AppShortcut.SELECT_AGENT_TAB_7,
            AppShortcut.SELECT_AGENT_TAB_8,
            AppShortcut.SELECT_AGENT_TAB_9,
        ),
    )
}
