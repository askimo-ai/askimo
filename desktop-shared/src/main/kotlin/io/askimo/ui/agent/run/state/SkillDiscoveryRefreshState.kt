/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

/** Defers skill discovery while an agent run is active. */
internal class SkillDiscoveryRefreshState {
    @Volatile
    private var isPending = false

    val hasPending: Boolean
        get() = isPending

    @Synchronized
    fun deferIfRunning(isRunning: Boolean): Boolean {
        isPending = isRunning
        return isRunning
    }

    @Synchronized
    fun consumeIfReady(isRunning: Boolean): Boolean {
        if (isRunning || !isPending) return false
        isPending = false
        return true
    }
}
