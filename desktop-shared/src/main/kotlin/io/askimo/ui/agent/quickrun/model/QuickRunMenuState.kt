/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

/** Whether this host's Quick Runs are ready and any run is starting or running. */
data class QuickRunMenuState(
    val isReady: Boolean = false,
    val hasRunning: Boolean = false,
)
