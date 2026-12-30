/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

/**
 * Run view models by workspace ID, bounded to [maxSize]. Hosts (the inline view, Agent windows) report the
 * workspaces they show with [markOpen]/[markClosed]; at capacity [evictOneIfFull] drops the oldest entry that
 * no host shows and that is not running. Open or running entries are never evicted, so the cache may exceed
 * [maxSize] while many workspaces are in use.
 */
internal class AgentRunCache<T>(
    private val maxSize: Int,
    private val isRunning: (T) -> Boolean,
    private val cancelRun: (T) -> Unit,
    private val close: (T) -> Unit,
) {
    private val entries = linkedMapOf<String, T>()
    private val openCounts = mutableMapOf<String, Int>()

    val size: Int get() = entries.size

    operator fun get(workspaceId: String): T? = entries[workspaceId]

    operator fun set(workspaceId: String, value: T) {
        entries[workspaceId] = value
    }

    fun remove(workspaceId: String): T? = entries.remove(workspaceId)

    /** Records that one more host shows [workspaceId]; pair every call with [markClosed]. */
    fun markOpen(workspaceId: String) {
        openCounts[workspaceId] = (openCounts[workspaceId] ?: 0) + 1
    }

    /** Records that a host stopped showing [workspaceId]. Its entry stays cached until evicted. */
    fun markClosed(workspaceId: String) {
        val count = openCounts[workspaceId] ?: return
        if (count <= 1) openCounts.remove(workspaceId) else openCounts[workspaceId] = count - 1
    }

    fun isOpen(workspaceId: String): Boolean = (openCounts[workspaceId] ?: 0) > 0

    fun isWorkspaceRunning(workspaceId: String): Boolean = entries[workspaceId]?.let(isRunning) == true

    fun runningCount(): Int = entries.values.count(isRunning)

    fun cancelRuns(workspaceId: String) {
        entries[workspaceId]?.let(cancelRun)
    }

    fun cancelAllRuns() {
        entries.values.filter(isRunning).forEach(cancelRun)
    }

    /** At capacity, closes and removes the oldest entry that no host shows and that is not running; returns its ID. */
    fun evictOneIfFull(): String? {
        if (entries.size < maxSize) return null
        val (workspaceId, value) = entries.entries
            .firstOrNull { (workspaceId, value) -> !isOpen(workspaceId) && !isRunning(value) }
            ?: return null
        close(value)
        entries.remove(workspaceId)
        return workspaceId
    }

    fun clear() {
        entries.values.forEach(close)
        entries.clear()
        openCounts.clear()
    }
}
