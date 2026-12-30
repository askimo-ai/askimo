/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.logging.logger
import io.askimo.core.search.workspace.WorkspaceIgnoredDirectories
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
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
    private val repoRootCache = ConcurrentHashMap<Path, Boolean>()

    @Volatile
    private var isAncestorResolved = false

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

    fun isRepoRoot(dir: Path): Boolean = repoRootCache.getOrPut(dir) {
        Files.exists(dir.resolve(GIT_DIR_NAME)).also { if (it) log.debug("[git-status] found repository at {}", dir) }
    }

    /**
     * The repositories of the workspace, sorted by path. When the workspace is a repository or sits inside one, that
     * is the only entry. Otherwise the folders up to [maxDepth] levels below the workspace are searched, without
     * entering a repository (so nested ones are left out), ignored folders or symbolic links. The search stops after
     * [maxFolders] folders. `.git` entries are checked afresh, not through the lookup cache, so new repositories show.
     */
    fun repoRoots(maxDepth: Int = MAX_SCAN_DEPTH, maxFolders: Int = MAX_SCAN_FOLDERS): List<Path> {
        if (hasGitEntry(workspaceRoot)) return listOf(workspaceRoot)
        ancestorRepo()?.let { return listOf(it) }
        val found = mutableListOf<Path>()
        val pending = ArrayDeque(listOf(workspaceRoot to 0))
        var visited = 0
        while (pending.isNotEmpty()) {
            val (dir, depth) = pending.removeFirst()
            for (child in subfolders(dir)) {
                if (++visited > maxFolders) {
                    log.debug("[git-status] stopped looking for repositories in {} after {} folders", workspaceRoot, maxFolders)
                    return found.sorted()
                }
                when {
                    hasGitEntry(child) -> found.add(child)
                    depth + 1 < maxDepth -> pending.add(child to depth + 1)
                }
            }
        }
        log.debug("[git-status] found {} repository(ies) in {} after {} folders", found.size, workspaceRoot, visited)
        return found.sorted()
    }

    private fun subfolders(dir: Path): List<Path> = try {
        Files.newDirectoryStream(dir).use { entries ->
            entries.filter { entry ->
                entry.fileName.toString() !in WorkspaceIgnoredDirectories.NAMES && Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)
            }
        }
    } catch (e: IOException) {
        log.debug("[git-status] cannot list {} while looking for repositories", dir, e)
        emptyList()
    } catch (e: SecurityException) {
        log.debug("[git-status] cannot list {} while looking for repositories", dir, e)
        emptyList()
    }

    private fun hasGitEntry(dir: Path): Boolean = Files.exists(dir.resolve(GIT_DIR_NAME), LinkOption.NOFOLLOW_LINKS)

    /** Forgets cached answers, e.g. after `git init` or when the window regains focus. */
    fun invalidate() {
        log.debug("[git-status] forgetting {} cached repository lookup(s)", repoRootCache.size)
        repoRootCache.clear()
        isAncestorResolved = false
    }

    private fun ancestorRepo(): Path? {
        if (!isAncestorResolved) {
            synchronized(this) {
                if (!isAncestorResolved) {
                    val repo = toplevelOf(workspaceRoot)?.let { toTreeForm(it) }
                    ancestorRepo = repo
                    isAncestorResolved = true
                    if (repo != null) {
                        log.debug("[git-status] workspace {} is inside repository {}", workspaceRoot, repo)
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

        /** How many folder levels below the workspace [repoRoots] searches. */
        const val MAX_SCAN_DEPTH = 3

        /** How many folders [repoRoots] looks at before it stops, so a huge folder such as a home folder stays fast. */
        const val MAX_SCAN_FOLDERS = 5_000

        /** The directory holding `index` and `HEAD` for [repoRoot], following `gitdir:` files. */
        fun gitDirOf(repoRoot: Path): Path? {
            val dotGit = repoRoot.resolve(GIT_DIR_NAME)
            return when {
                dotGit.isDirectory() -> dotGit

                dotGit.isRegularFile() -> runCatching {
                    dotGit.readText().lineSequence()
                        .firstOrNull { it.startsWith("gitdir:") }
                        ?.let { line -> repoRoot.resolve(line.removePrefix("gitdir:").trim()).normalize() }
                }.getOrNull()

                else -> null
            }
        }
    }
}
