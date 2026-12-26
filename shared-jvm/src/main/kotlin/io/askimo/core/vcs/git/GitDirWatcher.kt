/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Watches the `.git` directory and reference directories of each repository that has been shown
 * in the tree. It reports index/HEAD/packed-refs changes and loose-ref changes (e.g. branch
 * commits), which can change status without touching work files.
 *
 * Starts its daemon thread only when the first repository is registered.
 */
internal class GitDirWatcher(private val onRepoChanged: (Path) -> Unit) : AutoCloseable {
    private val log = logger<GitDirWatcher>()
    private val registered = ConcurrentHashMap.newKeySet<Path>()
    private val repoByKey = ConcurrentHashMap<WatchKey, Path>()
    private val directoryByKey = ConcurrentHashMap<WatchKey, Path>()
    private val refDirectoryKeys = ConcurrentHashMap.newKeySet<WatchKey>()
    private val registeredDirectories = ConcurrentHashMap.newKeySet<Path>()

    @Volatile
    private var service: WatchService? = null

    @Volatile
    private var isClosed = false

    fun register(repoRoot: Path) {
        if (isClosed || !registered.add(repoRoot)) return
        val gitDir = GitRepoLocator.gitDirOf(repoRoot)
        if (gitDir == null) {
            log.debug("[git-status] no .git directory to watch for {}", repoRoot)
            return
        }
        val watchService = ensureStarted() ?: return
        registerDirectory(gitDir, repoRoot, watchService, isRefDirectory = false)
        val refsDir = gitDir.resolve("refs")
        if (Files.isDirectory(refsDir)) registerRefTree(refsDir, repoRoot, watchService)
    }

    @Synchronized
    private fun ensureStarted(): WatchService? {
        if (isClosed) return null
        service?.let { return it }
        val created = runCatching { FileSystems.getDefault().newWatchService() }.getOrNull() ?: return null
        service = created
        thread(isDaemon = true, name = "git-dir-watcher", priority = Thread.MIN_PRIORITY) { loop(created) }
        return created
    }

    private fun loop(watchService: WatchService) {
        try {
            while (true) {
                val key = watchService.take()
                val repo = repoByKey[key]
                val directory = directoryByKey[key]
                val isRefDirectory = key in refDirectoryKeys
                val events = key.pollEvents()
                val relevant = if (isRefDirectory) {
                    events
                } else {
                    events.filter { event ->
                        event.kind() == StandardWatchEventKinds.OVERFLOW || event.context()?.toString() in WATCHED_FILES
                    }
                }
                if (isRefDirectory && directory != null && repo != null) {
                    relevant.filter { it.kind() == StandardWatchEventKinds.ENTRY_CREATE }
                        .mapNotNull { event -> event.context()?.let { directory.resolve(it.toString()) } }
                        .filter(Files::isDirectory)
                        .forEach { registerRefTree(it, repo, watchService) }
                }
                if (repo != null && relevant.isNotEmpty()) {
                    log.debug(
                        "[git-status] .git change in {}: {}",
                        repo,
                        relevant.map { "${it.kind().name()} ${it.context()}" },
                    )
                    onRepoChanged(repo)
                }
                if (!key.reset()) {
                    repoByKey.remove(key)
                    directoryByKey.remove(key)?.let(registeredDirectories::remove)
                    refDirectoryKeys.remove(key)
                }
            }
        } catch (_: InterruptedException) {
            // Closed.
        } catch (_: ClosedWatchServiceException) {
            // Closed.
        } catch (e: Exception) {
            log.debug("[git-status] .git watcher stopped: {}", e.message)
        }
    }

    @Synchronized
    override fun close() {
        isClosed = true
        service?.let { runCatching { it.close() } }
        service = null
        repoByKey.clear()
        directoryByKey.clear()
        refDirectoryKeys.clear()
        registeredDirectories.clear()
    }

    private fun registerRefTree(refsDir: Path, repoRoot: Path, watchService: WatchService) {
        runCatching {
            Files.walk(refsDir).use { paths ->
                paths.filter(Files::isDirectory).forEach { directory ->
                    registerDirectory(directory, repoRoot, watchService, isRefDirectory = true)
                }
            }
        }.onFailure { log.debug("[git-status] cannot watch refs under {}: {}", refsDir, it.message) }
    }

    private fun registerDirectory(
        directory: Path,
        repoRoot: Path,
        watchService: WatchService,
        isRefDirectory: Boolean,
    ) {
        val normalized = directory.toAbsolutePath().normalize()
        if (!registeredDirectories.add(normalized)) return
        runCatching {
            val key = normalized.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_DELETE,
            )
            repoByKey[key] = repoRoot
            directoryByKey[key] = normalized
            if (isRefDirectory) refDirectoryKeys += key
            log.debug(
                "[git-status] watching {} for {} changes",
                normalized,
                if (isRefDirectory) "ref" else "index/HEAD/packed-refs",
            )
        }.onFailure { error ->
            registeredDirectories.remove(normalized)
            log.debug("[git-status] cannot watch {}: {}", normalized, error.message)
        }
    }

    private companion object {
        val WATCHED_FILES = setOf("index", "HEAD", "packed-refs")
    }
}
