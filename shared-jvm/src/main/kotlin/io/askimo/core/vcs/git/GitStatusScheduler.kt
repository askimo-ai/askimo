/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import java.nio.file.Path

/**
 * Decides which paths to check next. Pure bookkeeping with no threads or I/O of its own, so it
 * is confined to the provider's single worker coroutine and unit-tested directly.
 *
 * Priority, highest first:
 * - **P0** open editor tabs (active tab first)
 * - **P1** visible files never checked before
 * - **P2** visible files that are out of date
 * - **P3** visible folders (a folder query covers its whole subtree, for the "changed inside" dot)
 *
 * Each call to [nextBatches] returns at most one batch per repository and skips repositories
 * that already have a query in flight. That gives "one running, one pending" coalescing: a
 * burst of file events while git runs collapses into a single follow-up query.
 */
internal class GitStatusScheduler(
    private val repoOf: (Path) -> Path?,
    private val maxPathsPerBatch: Int = DEFAULT_MAX_PATHS_PER_BATCH,
    private val maxFailures: Int = DEFAULT_MAX_FAILURES,
) {
    data class Batch(val repoRoot: Path, val paths: List<Path>)

    private val log = logger<GitStatusScheduler>()

    private var activeFile: Path? = null
    private var openFiles: List<Path> = emptyList()
    private var visibleFiles: List<Path> = emptyList()
    private var visibleFolders: List<Path> = emptyList()
    private var tracked: Set<Path> = emptySet()

    /** Paths whose status is current, mapped to their repository (null when outside any repository). */
    private val fresh = HashMap<Path, Path?>()
    private val everQueried = HashSet<Path>()
    private val inFlight = HashSet<Path>()
    private val failures = HashMap<Path, Int>()
    private val paused = HashSet<Path>()

    fun setOpenFiles(paths: Collection<Path>, active: Path?) {
        openFiles = paths.toList()
        activeFile = active
        updateTracked()
    }

    fun setVisible(files: Collection<Path>, folders: Collection<Path>) {
        visibleFiles = files.toList()
        visibleFolders = folders.toList()
        updateTracked()
    }

    /**
     * A watched path changed. If it is on screen or open, re-check it; otherwise re-check the
     * nearest visible folder above it, so that folder's "changed inside" dot stays correct.
     */
    fun markStale(path: Path) {
        if (path in tracked) {
            fresh.remove(path)
            return
        }
        var current = path.parent
        while (current != null) {
            if (current in tracked) {
                fresh.remove(current)
                return
            }
            current = current.parent
        }
    }

    fun markRepoStale(repoRoot: Path) {
        fresh.values.removeIf { it == repoRoot }
        paused.remove(repoRoot)
        failures.remove(repoRoot)
    }

    fun invalidateAll() {
        fresh.clear()
        paused.clear()
        failures.clear()
    }

    /** Up to [slots] batches, highest priority first. Marks their paths fresh and their repos in flight. */
    fun nextBatches(slots: Int): List<Batch> {
        if (slots <= 0) return emptyList()
        val pending = LinkedHashMap<Path, MutableList<Path>>()
        val outsideRepos = mutableListOf<Path>()
        for (path in candidates()) {
            if (path in fresh) continue
            val repo = repoOf(path)
            if (repo == null) {
                fresh[path] = null
                everQueried.add(path)
                outsideRepos.add(path)
            } else if (repo !in inFlight && repo !in paused) {
                val batch = pending[repo]
                    ?: if (pending.size < slots) mutableListOf<Path>().also { pending[repo] = it } else null
                if (batch != null && batch.size < maxPathsPerBatch) batch.add(path)
            }
        }
        if (outsideRepos.isNotEmpty()) {
            log.debug(
                "[git-status] {} path(s) are not inside any git repository and get no status, e.g. {}",
                outsideRepos.size,
                outsideRepos.take(LOG_SAMPLE_SIZE),
            )
        }
        return pending.map { (repo, paths) ->
            paths.forEach { path ->
                fresh[path] = repo
                everQueried.add(path)
            }
            inFlight.add(repo)
            Batch(repo, withoutCoveredPaths(paths))
        }
    }

    /** Returns true only for the failure that first pauses this repository. */
    fun complete(batch: Batch, success: Boolean, failure: GitFailure? = null): Boolean {
        inFlight.remove(batch.repoRoot)
        if (success) {
            failures.remove(batch.repoRoot)
            return false
        }
        fresh.values.removeIf { it == batch.repoRoot }
        val count = (failures[batch.repoRoot] ?: 0) + 1
        failures[batch.repoRoot] = count
        if (count < maxFailures || !paused.add(batch.repoRoot)) return false
        log.warn(
            "[git-status] {} paused after {} failed git status run(s); last error [{}]: {}. {} It resumes on window focus or refresh.",
            batch.repoRoot,
            count,
            failure?.run { kind.id } ?: "unknown",
            failure?.detail ?: "no details",
            failure?.run { kind.hint }.orEmpty(),
        )
        return true
    }

    /** One-line summary of the bookkeeping state, for debug logs. */
    fun describe(): String = "open=${openFiles.size}, active=${activeFile ?: "none"}, visibleFiles=${visibleFiles.size}, " +
        "visibleFolders=${visibleFolders.size}, fresh=${fresh.size}, inFlight=$inFlight, paused=$paused, failures=$failures"

    private fun candidates(): LinkedHashSet<Path> = LinkedHashSet<Path>().apply {
        activeFile?.let { add(it) }
        addAll(openFiles)
        visibleFiles.filterTo(this) { it !in everQueried }
        addAll(visibleFiles)
        visibleFolders.filterTo(this) { it !in everQueried }
        addAll(visibleFolders)
    }

    private fun updateTracked() {
        tracked = HashSet<Path>().apply {
            activeFile?.let { add(it) }
            addAll(openFiles)
            addAll(visibleFiles)
            addAll(visibleFolders)
        }
    }

    /** Drops paths already covered by a folder in the same batch (a folder pathspec includes its subtree). */
    private fun withoutCoveredPaths(paths: List<Path>): List<Path> {
        val kept = mutableListOf<Path>()
        for (path in paths.sortedBy { it.nameCount }) {
            if (kept.none { path != it && path.startsWith(it) }) kept.add(path)
        }
        return kept
    }

    companion object {
        const val DEFAULT_MAX_PATHS_PER_BATCH = 64
        const val DEFAULT_MAX_FAILURES = 3
        private const val LOG_SAMPLE_SIZE = 5
    }
}
