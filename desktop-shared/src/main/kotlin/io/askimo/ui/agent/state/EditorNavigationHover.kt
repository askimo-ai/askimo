/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import io.askimo.core.navigation.CodeSymbol
import io.askimo.core.navigation.SymbolHint

/**
 * The editor's ⌘/Ctrl-hover state: while the primary modifier is held over a symbol, [hint]
 * is the symbol a ⌘/Ctrl-click would act on, so the editor can underline it and explain the
 * shortcuts. Callers report what the window's keyboard modifiers, pointer and key events mean,
 * then call [update] with a function that maps a window position to the symbol there.
 */
@Stable
internal class EditorNavigationHover {
    var hint: SymbolHint? by mutableStateOf(null)
        private set

    /** The pointer in window coordinates, or null when it is outside the text. */
    var pointerInWindow: Offset? = null
        private set

    private var isModifierDown = false
    private var isButtonDown = false

    // A click or another ⌘ shortcut (⌘C, ⌘S…) hides the hint on its symbol until the pointer
    // moves to another symbol or the modifier is released.
    private var dismissed: CodeSymbol? = null

    // Not read from pointer events: the synthetic moves Compose sends after a layout change carry
    // the modifiers of the last real mouse event, so they would hide the hint as soon as it shows.
    fun onModifiers(isPrimaryDown: Boolean) {
        setModifierDown(isPrimaryDown)
    }

    /** [positionInWindow] is null when the pointer left the text. */
    fun onPointer(positionInWindow: Offset?, isButtonPressed: Boolean) {
        pointerInWindow = positionInWindow
        if (isButtonPressed && !isButtonDown) dismissed = hint?.symbol
        isButtonDown = isButtonPressed
    }

    fun onKey(isPrimaryModifierKey: Boolean, isKeyDown: Boolean) {
        if (isPrimaryModifierKey) {
            setModifierDown(isKeyDown)
        } else if (isKeyDown && isModifierDown) {
            dismissed = hint?.symbol
        }
    }

    fun clear() {
        pointerInWindow = null
        isModifierDown = false
        isButtonDown = false
        dismissed = null
        hint = null
    }

    fun update(symbolAt: (Offset) -> SymbolHint?) {
        val pointer = pointerInWindow
        if (pointer == null || !isModifierDown) {
            dismissed = null
            hint = null
            return
        }
        if (isButtonDown) {
            hint = null
            return
        }
        val next = symbolAt(pointer)
        if (next?.symbol != dismissed) dismissed = null
        hint = next.takeIf { dismissed == null }
    }

    private fun setModifierDown(down: Boolean) {
        if (!down) dismissed = null
        isModifierDown = down
    }
}
