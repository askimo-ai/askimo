/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.window

import androidx.compose.runtime.staticCompositionLocalOf
import io.askimo.core.agent.domain.Workspace

/** Opens Agent windows. Features use it through [LocalAgentWindowLauncher] without depending on the app shell. */
fun interface AgentWindowLauncher {
    /** Opens a new Agent window showing [workspace], or the empty state when it is null. */
    fun openInNewWindow(workspace: Workspace?)
}

/** The app's Agent window launcher; null in apps without Agent windows, which hides every "New Agent Window" entry. */
val LocalAgentWindowLauncher = staticCompositionLocalOf<AgentWindowLauncher?> { null }
