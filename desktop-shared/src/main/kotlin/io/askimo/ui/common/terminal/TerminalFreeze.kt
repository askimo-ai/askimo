/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * The terminal is a Swing component, which always paints over Compose content, popups included.
 * While any dialog, menu or popup is shown, the terminal panel shows a still snapshot in place of
 * the live view so the popup stays visible. The shell keeps running meanwhile.
 *
 * The shared `AppComponents` dialogs, menus and popups and the app context menu freeze it
 * themselves; a raw `Dialog` or `Popup` must call [freezeTerminalWhileShown].
 */
internal object TerminalFreeze {
    private var holders by mutableIntStateOf(0)

    val isActive: Boolean get() = holders > 0

    fun hold() {
        holders++
    }

    fun release() {
        holders--
    }
}

/**
 * Keeps the terminal frozen for as long as the caller stays in the composition. Call it from a
 * raw `Dialog` or `Popup`; the shared `AppComponents` ones already do.
 */
@Composable
internal fun freezeTerminalWhileShown() {
    DisposableEffect(Unit) {
        TerminalFreeze.hold()
        onDispose(TerminalFreeze::release)
    }
}
