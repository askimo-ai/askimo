/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private const val CTRL_C_GRACE_SECONDS = 3L
private const val TERMINATE_GRACE_SECONDS = 2L
private const val FORCE_KILL_WAIT_SECONDS = 1L
private const val PROCESS_POLL_INTERVAL_MILLIS = 25L

/** The descendants of [process], or none when the platform can't list them. */
fun processDescendants(process: Process): List<ProcessHandle> = try {
    ProcessHandle.of(process.pid()).orElse(null)?.descendants()?.use { it.toList() }.orEmpty()
} catch (_: UnsupportedOperationException) {
    emptyList()
}

/**
 * Stops [root] and its [descendants]: [interrupt] (Ctrl+C), then terminate, then force-kill,
 * stopping as soon as the process tree has exited. Returns false when part of it still runs.
 */
suspend fun stopProcessTree(
    root: Process,
    descendants: List<ProcessHandle>,
    interrupt: () -> Unit,
): Boolean = withContext(Dispatchers.IO) { escalateProcessTreeStop(root, descendants, interrupt) }

private suspend fun escalateProcessTreeStop(
    root: Process,
    descendants: List<ProcessHandle>,
    interrupt: () -> Unit,
): Boolean {
    interrupt()
    if (waitForProcessTreeExit(root, descendants, CTRL_C_GRACE_SECONDS)) return true

    descendants.filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroy)
    if (root.isAlive) root.destroy()
    if (waitForProcessTreeExit(root, descendants, TERMINATE_GRACE_SECONDS)) return true

    descendants.filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly)
    if (root.isAlive) root.destroyForcibly()
    return waitForProcessTreeExit(root, descendants, FORCE_KILL_WAIT_SECONDS)
}

private suspend fun waitForProcessTreeExit(
    root: Process,
    descendants: List<ProcessHandle>,
    timeoutSeconds: Long,
): Boolean {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
    while (root.isAlive || descendants.any(ProcessHandle::isAlive)) {
        if (System.nanoTime() >= deadline) return false
        delay(PROCESS_POLL_INTERVAL_MILLIS)
    }
    return true
}
