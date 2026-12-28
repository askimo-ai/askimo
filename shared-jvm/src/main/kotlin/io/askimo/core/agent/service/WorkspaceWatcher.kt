/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.service

import io.askimo.core.logging.currentFileLogger
import java.io.File
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey

private val log = currentFileLogger()

/**
 * Lazily watches only the directories the user has expanded in the workspace tree (plus the
 * root), mirroring `expandedPaths` — registering a native watch on expand, cancelling it on
 * collapse. Keeps watch resources proportional to what's visible, instead of the whole tree
 * (which for real projects can mean tens of thousands of dirs under `node_modules`, `.git`, etc.).
 *
 * [register]/[unregister] run on the UI thread while [run] drives the blocking event loop on
 * an IO thread, so both maps are [java.util.concurrent.ConcurrentHashMap] — they're genuinely
 * mutated from both.
 */
class WorkspaceWatcher(root: File) {
    private val watchService = FileSystems.getDefault().newWatchService()
    private val keysByPath = java.util.concurrent.ConcurrentHashMap<Path, WatchKey>()
    private val pathsByKey = java.util.concurrent.ConcurrentHashMap<WatchKey, Path>()

    init {
        register(root.toPath())
    }

    /** Starts watching [path] for create/delete/modify events, if not already watched. No-op if [path] no longer exists or the watch service is closed. */
    fun register(path: Path) {
        if (keysByPath.containsKey(path)) return
        runCatching {
            val key = path.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY,
            )
            keysByPath[path] = key
            pathsByKey[key] = path
        }.onFailure { e ->
            log.warn("Failed to register workspace file watch for {}: {}", path, e.message)
        }
    }

    /** Stops watching [path] (e.g. the folder was just collapsed in the UI). No-op if it wasn't registered. */
    fun unregister(path: Path) {
        keysByPath.remove(path)?.let { key ->
            key.cancel()
            pathsByKey.remove(key)
        }
    }

    /**
     * Blocks the calling thread, invoking [onChange] with the changed paths whenever events
     * arrive for any currently-registered directory (the directory itself after an overflow). Intended to be called via
     * `runInterruptible` on an IO dispatcher so cancellation interrupts the blocking
     * [java.nio.file.WatchService.take] call and stops watching cleanly.
     */
    fun run(onChange: (List<Path>) -> Unit) {
        try {
            while (true) {
                val key = watchService.take()
                val folder = pathsByKey[key]
                val events = key.pollEvents()
                if (folder != null) {
                    val changed = events.mapNotNull { event ->
                        // On overflow the individual events are lost, so report the whole folder.
                        if (event.kind() == StandardWatchEventKinds.OVERFLOW) folder else (event.context() as? Path)?.let(folder::resolve)
                    }
                    if (changed.isNotEmpty()) onChange(changed)
                }
                if (!key.reset()) {
                    pathsByKey.remove(key)?.let { keysByPath.remove(it) }
                }
            }
        } catch (_: InterruptedException) {
            // Expected when the watching coroutine is cancelled.
        } catch (_: ClosedWatchServiceException) {
            // Expected when close() runs concurrently.
        } catch (e: Exception) {
            log.warn("Workspace watcher stopped unexpectedly", e)
        }
    }

    /** Closes the underlying watch service, unblocking any in-progress [run] call. Safe to call more than once. */
    fun close() {
        val _ = runCatching { watchService.close() }
    }
}
