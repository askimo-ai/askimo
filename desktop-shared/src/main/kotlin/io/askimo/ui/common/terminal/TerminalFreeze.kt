/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAskimoWindowId

/**
 * The terminal is a Swing component, which always paints over Compose content, popups included.
 * While any dialog, menu or popup of a window is shown, that window's terminal panel shows a still snapshot in place of
 * the live view so the popup stays visible. The shell keeps running meanwhile.
 *
 * The shared `AppComponents` dialogs, menus and popups and the app context menu freeze it
 * themselves; a raw `Dialog` or `Popup` must call [freezeTerminalWhileShown].
 */
internal object TerminalFreeze {
    private val holders = mutableStateMapOf<AskimoWindowId, Int>()

    /** True while a dialog, menu or popup of [windowId] is shown; other windows keep their live terminal. */
    fun isActive(windowId: AskimoWindowId): Boolean = (holders[windowId] ?: 0) > 0

    fun hold(windowId: AskimoWindowId) {
        holders[windowId] = (holders[windowId] ?: 0) + 1
    }

    fun release(windowId: AskimoWindowId) {
        val count = holders[windowId] ?: return
        if (count <= 1) holders.remove(windowId) else holders[windowId] = count - 1
    }
}

/**
 * Keeps the terminal of the caller's window frozen for as long as the caller stays in the composition.
 * Call it from a raw `Dialog` or `Popup`; the shared `AppComponents` ones already do.
 */
@Composable
internal fun freezeTerminalWhileShown() {
    val windowId = LocalAskimoWindowId.current
    DisposableEffect(windowId) {
        TerminalFreeze.hold(windowId)
        onDispose { TerminalFreeze.release(windowId) }
    }
}
