/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsStatusSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path

/**
 * Holds the last known status per repository. Each `git status` result replaces only the
 * entries under the pathspecs it was run for, so partial (visible-only) queries never wipe
 * out what is known about the rest of the repository.
 *
 * Only changed paths are stored, so memory stays proportional to the number of changes,
 * not to the size of the workspace.
 *
 * Batches of different repositories finish on different threads, so each [apply] publishes its
 * snapshot to [published] while still holding the lock. Publishing after the lock is released
 * would let an older snapshot overwrite a newer one and drop a repository from the tree.
 */
internal class GitStatusStore(
    private val workspaceRoot: Path,
    private val isRepoRoot: (Path) -> Boolean,
) {
    private val filesByRepo = HashMap<Path, MutableMap<Path, VcsFileStatus>>()
    private val untrackedFoldersByRepo = HashMap<Path, MutableSet<Path>>()
    private val repos = HashMap<Path, VcsRepoInfo>()
    private val publishedState = MutableStateFlow(VcsStatusSnapshot.EMPTY)

    /** The latest snapshot, always the one of the last [apply]. */
    val published: StateFlow<VcsStatusSnapshot> = publishedState.asStateFlow()

    @Synchronized
    fun apply(repoRoot: Path, queried: Collection<Path>, result: GitStatusParseResult): VcsStatusSnapshot {
        val files = filesByRepo.getOrPut(repoRoot) { HashMap() }
        val untrackedFolders = untrackedFoldersByRepo.getOrPut(repoRoot) { HashSet() }
        for (scope in queried) {
            files.keys.removeIf { it.startsWith(scope) }
            untrackedFolders.removeIf { it.startsWith(scope) }
        }
        for (entry in result.entries) {
            val path = repoRoot.resolve(entry.path).normalize()
            when {
                // A nested repository shows up as an untracked folder of its parent; it owns its own status.
                entry.isDirectory && isRepoRoot(path) -> Unit

                entry.isDirectory -> untrackedFolders.add(path)

                else -> files[path] = entry.status
            }
        }
        repos[repoRoot] = VcsRepoInfo(repoRoot, result.branch, result.ahead, result.behind, result.headOid)
        return snapshot().also { publishedState.value = it }
    }

    @Synchronized
    fun snapshot(): VcsStatusSnapshot {
        val files = HashMap<Path, VcsFileStatus>()
        filesByRepo.values.forEach { files.putAll(it) }
        val untracked = HashSet<Path>()
        untrackedFoldersByRepo.values.forEach { untracked.addAll(it) }
        val dirty = HashSet<Path>()

        // Bubble up to the workspace root, so changes in nested repos also mark their parent folders.
        fun markAncestors(start: Path?) {
            var current = start
            while (current != null && current.startsWith(workspaceRoot) && dirty.add(current)) {
                current = current.parent
            }
        }
        files.keys.forEach { markAncestors(it.parent) }
        untracked.forEach { markAncestors(it) }
        return VcsStatusSnapshot(files, untracked, dirty, HashMap(repos))
    }
}
