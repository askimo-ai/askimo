/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.watching

import io.askimo.core.logging.logger
import io.askimo.core.rag.filter.BinaryFileFilter
import io.askimo.core.rag.filter.CustomPatternFilter
import io.askimo.core.rag.filter.FileSizeFilter
import io.askimo.core.rag.filter.FilterChain
import io.askimo.core.rag.filter.GitignoreFilter
import io.askimo.core.rag.filter.IndexingFilter
import io.askimo.core.rag.filter.ProjectTypeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.WatchService
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries

/**
 * Watches file system for changes
 */
class FileWatcher(
    private val containerId: String,
    private val onFileChange: suspend (Path, WatchEvent.Kind<*>) -> Unit,
    private val onWatchError: (Path, Exception) -> Unit = { _, _ -> },
) {
    private val log = logger<FileWatcher>()
    private var watchService: WatchService? = null
    private val watchKeys = mutableMapOf<WatchKey, Path>()

    @Volatile
    private var isShuttingDown = false

    // Registering directories can fail dozens/hundreds of times in a row once a resource
    // limit (e.g. Linux inotify) is hit — report it to the caller once, not once per directory.
    @Volatile
    private var hasReportedWatchError = false

    private fun reportWatchError(path: Path, e: Exception) {
        if (hasReportedWatchError) return
        hasReportedWatchError = true
        onWatchError(path, e)
    }

    // Build filter chain once - works for all paths
    private val filterChain: FilterChain by lazy {
        buildFilterChain()
    }

    /**
     * Build a filter chain with all necessary filters.
     * No project root needed - filters detect their context per-path.
     */
    private fun buildFilterChain(): FilterChain {
        val filters = mutableListOf<IndexingFilter>()

        // Add gitignore filter (detects Git repos automatically)
        filters.add(GitignoreFilter())

        // Add project type filter
        filters.add(ProjectTypeFilter())

        // Add binary file filter
        filters.add(BinaryFileFilter())

        // Add file size filter
        filters.add(FileSizeFilter())

        // Add custom pattern filter
        filters.add(CustomPatternFilter(emptyList()))

        return FilterChain(filters)
    }

    /**
     * Check if a directory should be excluded from watching
     */
    private fun shouldExcludeDirectory(dir: Path): Boolean = filterChain.shouldExcludePath(dir)

    /**
     * Start watching for file changes
     */
    fun startWatching(path: Path, scope: CoroutineScope) {
        try {
            watchService = FileSystems.getDefault().newWatchService()

            if (path.isDirectory()) {
                registerDirectoryTree(path)
            }

            log.info("Started watching path ${path.fileName} directories for project $containerId")

            // Launch watch loop in coroutine
            scope.launch(Dispatchers.IO) {
                watchForChanges()
            }
        } catch (e: Exception) {
            log.error("Failed to start file watching for project $containerId", e)
            reportWatchError(path, e)
        }
    }

    /**
     * Register a directory and its subdirectories
     */
    private fun registerDirectoryTree(dir: Path) {
        if (shouldExcludeDirectory(dir)) {
            return
        }

        try {
            val watchService = watchService ?: return
            val key = dir.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_DELETE,
            )
            watchKeys[key] = dir

            // Register subdirectories
            try {
                dir.listDirectoryEntries().forEach { entry ->
                    if (entry.isDirectory()) {
                        registerDirectoryTree(entry)
                    }
                }
            } catch (e: Exception) {
                log.warn("Failed to list directory ${dir.fileName}: ${e.message ?: e.javaClass.simpleName}")
                reportWatchError(dir, e)
            }
        } catch (e: Exception) {
            log.warn("Failed to register directory ${dir.fileName}: ${e.message ?: e.javaClass.simpleName}")
            reportWatchError(dir, e)
        }
    }

    /**
     * Watch for file system changes
     */
    private suspend fun watchForChanges() {
        val watchService = watchService ?: return

        log.debug("File watcher active for project $containerId")

        try {
            var hasDirectoriesToWatch = true
            while (hasDirectoriesToWatch && !isShuttingDown) {
                val key = takeKey(watchService) ?: break
                val dir = watchKeys[key]
                if (dir != null) {
                    dispatchEvents(key, dir)
                    hasDirectoriesToWatch = resetKey(key)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: ClosedWatchServiceException) {
            log.debug("File watcher closed for project $containerId")
        } catch (e: Exception) {
            log.error("File watcher error for project $containerId", e)
        }
    }

    /**
     * Blocks until the next watch key is signalled; returns null once the watcher is interrupted or closed.
     */
    private fun takeKey(watchService: WatchService): WatchKey? = try {
        watchService.take()
    } catch (e: InterruptedException) {
        log.debug("File watcher interrupted for project $containerId")
        null
    } catch (_: ClosedWatchServiceException) {
        // WatchService was closed (project deleted or stopped watching)
        log.debug("File watcher closed for project $containerId")
        null
    }

    private suspend fun dispatchEvents(key: WatchKey, dir: Path) {
        for (event in key.pollEvents()) {
            @Suppress("UNCHECKED_CAST")
            val ev = event as WatchEvent<Path>
            val kind = ev.kind()

            if (kind == StandardWatchEventKinds.OVERFLOW) {
                log.warn("Watch event overflow for project $containerId")
                continue
            }

            val filename = ev.context()
            val filePath = dir.resolve(filename)

            // Handle new directories
            if (kind == StandardWatchEventKinds.ENTRY_CREATE && filePath.isDirectory()) {
                registerDirectoryTree(filePath)
            }

            // Notify change handler
            try {
                onFileChange(filePath, kind)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Error handling file change for ${filePath.fileName}", e)
            }
        }
    }

    /**
     * Re-arms [key] for further events; returns false once no watched directories remain.
     */
    private fun resetKey(key: WatchKey): Boolean {
        if (!key.reset()) {
            watchKeys.remove(key)
            if (watchKeys.isEmpty()) {
                log.info("No more directories to watch for project $containerId")
                return false
            }
        }
        return true
    }

    /**
     * Stop watching
     */
    fun stopWatching() {
        try {
            isShuttingDown = true

            watchService?.close()
            watchKeys.clear()

            log.info("Stopped file watching for project $containerId")
        } catch (e: Exception) {
            log.error("Failed to stop file watching for project $containerId", e)
        }
    }
}
