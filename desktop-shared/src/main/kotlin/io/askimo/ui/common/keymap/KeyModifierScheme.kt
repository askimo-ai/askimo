/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.keymap

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import io.askimo.ui.util.Platform
import androidx.compose.ui.input.pointer.isCtrlPressed as isPointerCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed as isPointerMetaPressed

/**
 * The modifier-key requirements declared by an [KeyMapManager.AppShortcut], expressed in
 * platform-agnostic terms. A [KeyModifierScheme] translates these onto a specific OS's
 * physical modifier keys.
 */
data class ShortcutModifiers(
    val isPrimaryModifierRequired: Boolean,
    val isCtrlRequired: Boolean,
    val isShiftRequired: Boolean,
    val isAltRequired: Boolean,
)

/**
 * Maps a shortcut's platform-agnostic [ShortcutModifiers] onto a specific OS's physical
 * modifier keys — both for matching incoming [KeyEvent]s and for rendering a human-readable
 * label.
 */
sealed interface KeyModifierScheme {
    /** Separator used when joining display parts, e.g. "" for mac glyphs, "+" elsewhere. */
    val displaySeparator: String

    /**
     * Whether [keyEvent]'s modifier keys satisfy [modifiers]. The key code itself (e.g. `N`)
     * is checked separately by the caller.
     */
    fun matches(modifiers: ShortcutModifiers, keyEvent: KeyEvent): Boolean

    /** Ordered, human-readable modifier labels to show before the key name (e.g. `["⌘", "⇧"]`). */
    fun modifierLabels(modifiers: ShortcutModifiers): List<String>

    /** Human-readable label for the shortcut's non-modifier key (Enter, Escape, N, ...). */
    fun keyLabel(key: Key): String

    /** The key a shortcut uses on this OS: [standardKey], where set, replaces [key] on Windows/Linux. */
    fun platformKey(key: Key, standardKey: Key?): Key

    /** The primary modifier on its own, as in "⌘-click" or "Ctrl-click". */
    val primaryModifierLabel: String

    /** The physical keys of the primary modifier, for tracking it while no other key is pressed. */
    val primaryModifierKeys: Set<Key>

    /** Whether the primary modifier is held during a pointer event, as for ⌘-click / Ctrl-click. */
    fun isPrimaryPressed(modifiers: PointerKeyboardModifiers): Boolean

    companion object {
        /** The scheme matching the OS this JVM is currently running on. */
        fun forCurrentPlatform(): KeyModifierScheme = if (Platform.isMac) MacKeyModifierScheme else StandardKeyModifierScheme
    }
}

/**
 * macOS modifier model: Cmd (the "primary modifier") and Ctrl are distinct physical keys that
 * can be chorded together, so they're matched/displayed fully independently.
 */
internal object MacKeyModifierScheme : KeyModifierScheme {
    override val displaySeparator = ""

    override fun matches(modifiers: ShortcutModifiers, keyEvent: KeyEvent): Boolean {
        if (keyEvent.isMetaPressed != modifiers.isPrimaryModifierRequired) return false
        if (keyEvent.isCtrlPressed != modifiers.isCtrlRequired) return false
        if (keyEvent.isShiftPressed != modifiers.isShiftRequired) return false
        if (keyEvent.isAltPressed != modifiers.isAltRequired) return false
        return true
    }

    override fun modifierLabels(modifiers: ShortcutModifiers): List<String> = buildList {
        if (modifiers.isPrimaryModifierRequired) add(Platform.modifierKey) // "⌘"
        if (modifiers.isCtrlRequired) add("⌃")
        if (modifiers.isShiftRequired) add("⇧")
        if (modifiers.isAltRequired) add("⌥")
    }

    override fun keyLabel(key: Key): String = when (key) {
        Key.Enter -> "↵"
        Key.Escape -> "⎋"
        Key.Comma -> ","
        Key.Slash -> "/"
        else -> functionKeyLabel(key) ?: key.keyCode.toInt().toChar().uppercaseChar().toString()
    }

    override fun platformKey(key: Key, standardKey: Key?): Key = key

    override val primaryModifierLabel: String get() = Platform.modifierKey

    override val primaryModifierKeys = setOf(Key.MetaLeft, Key.MetaRight)

    override fun isPrimaryPressed(modifiers: PointerKeyboardModifiers): Boolean = modifiers.isPointerMetaPressed
}

/**
 * Windows/Linux modifier model: there is no separate OS-reserved key that can act as a
 * "primary modifier" distinct from Ctrl — Ctrl *is* the primary modifier. A shortcut's
 * [ShortcutModifiers.isCtrlRequired] therefore collapses onto the same physical key as
 * [ShortcutModifiers.isPrimaryModifierRequired] instead of stacking on top of it, and Meta
 * (the Windows/Super key) never participates in any shortcut on these platforms.
 */
internal object StandardKeyModifierScheme : KeyModifierScheme {
    override val displaySeparator = "+"

    override fun matches(modifiers: ShortcutModifiers, keyEvent: KeyEvent): Boolean {
        val isCtrlNeeded = modifiers.isPrimaryModifierRequired || modifiers.isCtrlRequired
        if (keyEvent.isCtrlPressed != isCtrlNeeded) return false
        if (keyEvent.isMetaPressed) return false
        if (keyEvent.isShiftPressed != modifiers.isShiftRequired) return false
        if (keyEvent.isAltPressed != modifiers.isAltRequired) return false
        return true
    }

    override fun modifierLabels(modifiers: ShortcutModifiers): List<String> = buildList {
        if (modifiers.isPrimaryModifierRequired || modifiers.isCtrlRequired) add("Ctrl")
        if (modifiers.isShiftRequired) add("Shift")
        if (modifiers.isAltRequired) add("Alt")
    }

    override fun keyLabel(key: Key): String = when (key) {
        Key.Enter -> "Enter"
        Key.Escape -> "Esc"
        Key.Comma -> ","
        Key.Slash -> "/"
        else -> functionKeyLabel(key) ?: key.keyCode.toInt().toChar().uppercaseChar().toString()
    }

    override fun platformKey(key: Key, standardKey: Key?): Key = standardKey ?: key

    override val primaryModifierLabel = "Ctrl"

    override val primaryModifierKeys = setOf(Key.CtrlLeft, Key.CtrlRight)

    override fun isPrimaryPressed(modifiers: PointerKeyboardModifiers): Boolean = modifiers.isPointerCtrlPressed
}

private val functionKeys = listOf(
    Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6,
    Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12,
)

/** "F1"…"F12"; their key codes aren't characters, so they can't use the generic label. */
private fun functionKeyLabel(key: Key): String? = functionKeys.indexOf(key).takeIf { it >= 0 }?.let { "F${it + 1}" }
