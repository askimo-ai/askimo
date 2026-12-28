/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.window

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.UUID

/** Identifies one app window, so window-targeted events reach only the window they came from. */
@Immutable
sealed interface AskimoWindowId {
    val value: String

    data object Main : AskimoWindowId {
        override val value: String = "main"
    }

    data class Agent(override val value: String = "agent-${UUID.randomUUID()}") : AskimoWindowId

    /** True when an event tagged with [windowId] belongs to this window; untagged events belong to [Main]. */
    fun owns(windowId: String?): Boolean = if (windowId == null) this == Main else windowId == value
}

/** The window the current composition is drawn in. */
val LocalAskimoWindowId = staticCompositionLocalOf<AskimoWindowId> { AskimoWindowId.Main }
