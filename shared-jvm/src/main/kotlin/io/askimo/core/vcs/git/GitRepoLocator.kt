/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Finds the repository that owns a path, lazily. Nothing is scanned up front: each lookup
 * walks from the path towards [workspaceRoot], checking for a `.git` entry (directory, or file
 * for worktrees/submodules) and caching the answer per directory. When no repository is found
 * inside the workspace, the workspace may itself sit inside one; that is resolved once with
 * [toplevelOf] (`git rev-parse --show-toplevel`).
 *
 * Repository roots are returned in file-tree form (the same prefix as [workspaceRoot]), even
 * when git reports a symlink-resolved path, so status results line up with tree rows.
 */
internal class GitRepoLocator(
    private val workspaceRoot: Path,
    private val toplevelOf: (Path) -> Path?,
) {
    private val log = logger<GitRepoLocator>()
    private val isRepoRootCache = ConcurrentHashMap<Path, Boolean>()

    @Volatile
    private var ancestorResolved = false

    @Volatile
    private var ancestorRepo: Path? = null

    fun repoFor(path: Path): Path? {
        if (!path.startsWith(workspaceRoot) || path.any { it.toString() == GIT_DIR_NAME }) return null
        var current: Path? = path
        while (current != null && current.startsWith(workspaceRoot)) {
            if (isRepoRoot(current)) return current
            current = current.parent
        }
        return ancestorRepo()
    }

    fun isRepoRoot(dir: Path): Boolean = isRepoRootCache.getOrPut(dir) {
        Files.exists(dir.resolve(GIT_DIR_NAME)).also { if (it) log.debug("[git-status] found repository at {}", dir) }
    }

    /** Forgets cached answers, e.g. after `git init` or when the window regains focus. */
    fun invalidate() {
        log.debug("[git-status] forgetting {} cached repository lookup(s)", isRepoRootCache.size)
        isRepoRootCache.clear()
        ancestorResolved = false
    }

    private fun ancestorRepo(): Path? {
        if (!ancestorResolved) {
            synchronized(this) {
                if (!ancestorResolved) {
                    ancestorRepo = toplevelOf(workspaceRoot)?.let { toTreeForm(it) }
                    ancestorResolved = true
                    if (ancestorRepo != null) {
                        log.debug("[git-status] workspace {} is inside repository {}", workspaceRoot, ancestorRepo)
                    } else {
                        log.debug("[git-status] workspace {} is not inside a git repository; only repositories below it get status", workspaceRoot)
                    }
                }
            }
        }
        return ancestorRepo
    }

    /** Maps a real (symlink-resolved) repo root back onto the workspace's own path prefix. */
    private fun toTreeForm(realTop: Path): Path? {
        val realWorkspace = runCatching { workspaceRoot.toRealPath() }.getOrDefault(workspaceRoot)
        val top = runCatching { realTop.toRealPath() }.getOrDefault(realTop)
        if (!realWorkspace.startsWith(top)) return null
        if (realWorkspace == top) return workspaceRoot
        var result: Path? = workspaceRoot
        repeat(top.relativize(realWorkspace).nameCount) { result = result?.parent }
        return result
    }

    companion object {
        const val GIT_DIR_NAME = ".git"

        /** The directory holding `index` and `HEAD` for [repoRoot], following `gitdir:` files. */
        fun gitDirOf(repoRoot: Path): Path? {
            val dotGit = repoRoot.resolve(GIT_DIR_NAME)
            return when {
                dotGit.isDirectory() -> dotGit

                dotGit.isRegularFile() -> runCatching {
                    dotGit.readText().lineSequence()
                        .firstOrNull { it.startsWith("gitdir:") }
                        ?.removePrefix("gitdir:")
                        ?.trim()
                        ?.let { repoRoot.resolve(it).normalize() }
                }.getOrNull()

                else -> null
            }
        }
    }
}
