/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

/** A Quick Run in the Run menu; [isRunning] while its process is starting or running. */
data class QuickRunMenuItem(
    val id: String,
    val name: String,
    val isRunning: Boolean,
)

/**
 * What the Run menu lists: the workspace's Quick Runs, most recently run first. Nothing can run until [isReady],
 * which needs a workspace whose Quick Runs have loaded.
 */
data class QuickRunMenuState(
    val isReady: Boolean = false,
    val items: List<QuickRunMenuItem> = emptyList(),
) {
    val hasRunning: Boolean get() = items.any { it.isRunning }
}
