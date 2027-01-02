/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import io.askimo.core.agent.service.AgentWorkspaceFileIO
import java.io.File
import java.nio.file.Files

internal data class AgentWorkspaceTabs(
    val paths: List<String> = emptyList(),
    val activePath: String? = null,
    val recentPaths: List<String> = emptyList(),
    val closedPaths: List<String> = emptyList(),
) {
    fun open(file: File): AgentWorkspaceTabs {
        val path = file.normalizedPath()
        return copy(
            paths = if (path in paths) paths else paths + path,
            activePath = path,
            recentPaths = listOf(path) + recentPaths.filterNot { it == path },
            closedPaths = closedPaths.filterNot { it == path },
        )
    }

    fun replaceActive(file: File): AgentWorkspaceTabs {
        val path = file.normalizedPath()
        val replacedPath = activePath?.takeIf { it in paths } ?: return open(file)
        if (path in paths) return select(path)
        return copy(
            paths = paths.map { if (it == replacedPath) path else it },
            activePath = path,
            recentPaths = listOf(path) + recentPaths.filterNot { it == replacedPath || it == path },
            closedPaths = rememberClosed(listOf(replacedPath)).filterNot { it == path },
        )
    }

    fun select(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        return if (normalized in paths) {
            copy(
                activePath = normalized,
                recentPaths = listOf(normalized) + recentPaths.filterNot { it == normalized },
            )
        } else {
            this
        }
    }

    fun close(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        val index = paths.indexOf(normalized)
        if (index < 0) return this

        val remaining = paths.toMutableList().apply { removeAt(index) }
        val nextActive = when {
            activePath != normalized -> activePath
            remaining.isEmpty() -> null
            else -> remaining[index.coerceAtMost(remaining.lastIndex)]
        }
        return copy(
            paths = remaining,
            activePath = nextActive,
            recentPaths = recentPaths.filterNot { it == normalized },
            closedPaths = rememberClosed(listOf(normalized)),
        )
    }

    fun closeOthers(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        if (normalized !in paths) return this
        val closed = paths.filterNot { it == normalized }
        return copy(
            paths = listOf(normalized),
            activePath = normalized,
            recentPaths = listOf(normalized),
            closedPaths = rememberClosed(closed),
        )
    }

    fun closeToRight(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        val index = paths.indexOf(normalized)
        return if (index >= 0) {
            val closed = paths.drop(index + 1)
            copy(
                paths = paths.take(index + 1),
                activePath = normalized,
                recentPaths = listOf(normalized) + recentPaths.filter { it in paths.take(index + 1) && it != normalized },
                closedPaths = rememberClosed(closed),
            )
        } else {
            this
        }
    }

    fun closeToLeft(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        val index = paths.indexOf(normalized)
        return if (index >= 0) {
            val remaining = paths.drop(index)
            copy(
                paths = remaining,
                activePath = normalized,
                recentPaths = listOf(normalized) + recentPaths.filter { it in remaining && it != normalized },
                closedPaths = rememberClosed(paths.take(index)),
            )
        } else {
            this
        }
    }

    fun closeAll(): AgentWorkspaceTabs = copy(
        paths = emptyList(),
        activePath = null,
        recentPaths = emptyList(),
        closedPaths = rememberClosed(listOfNotNull(activePath) + paths.filterNot { it == activePath }),
    )

    fun reopenLastClosed(): AgentWorkspaceTabs {
        val path = closedPaths.firstOrNull() ?: return this
        return open(File(path))
    }

    fun recentFirstPaths(): List<String> = recentPaths.filter { it in paths } + paths.filterNot { it in recentPaths }

    fun nextRecentPath(direction: Int): String? {
        val ordered = recentFirstPaths()
        if (ordered.isEmpty()) return null
        if (ordered.size == 1) return ordered.first()
        val activeIndex = ordered.indexOf(activePath).takeIf { it >= 0 } ?: 0
        return ordered[(activeIndex + direction + ordered.size) % ordered.size]
    }

    fun rename(oldPath: String, newFile: File): AgentWorkspaceTabs {
        val oldNormalized = File(oldPath).normalizedPath()
        val newNormalized = newFile.normalizedPath()
        if (oldNormalized !in paths) return this

        val renamedPaths = paths.map { if (it == oldNormalized) newNormalized else it }.distinct()
        val renamedActivePath = if (activePath == oldNormalized) newNormalized else activePath
        return copy(
            paths = renamedPaths,
            activePath = renamedActivePath,
            recentPaths = recentPaths.map { if (it == oldNormalized) newNormalized else it }.distinct(),
            closedPaths = closedPaths.map { if (it == oldNormalized) newNormalized else it }.distinct(),
        )
    }

    fun closeAtOrBelow(path: String): AgentWorkspaceTabs {
        val root = File(path).toPath().toAbsolutePath().normalize()
        val remaining = paths.filterNot { File(it).toPath().toAbsolutePath().normalize().startsWith(root) }
        val nextActive = activePath?.takeIf { it in remaining }
            ?: recentPaths.firstOrNull { it in remaining }
            ?: remaining.lastOrNull()
        return copy(
            paths = remaining,
            activePath = nextActive,
            recentPaths = recentPaths.filter { it in remaining },
            closedPaths = closedPaths.filterNot {
                File(it).toPath().toAbsolutePath().normalize().startsWith(root)
            },
        )
    }

    /** The open tabs at or below [path] whose files are gone, such as after a branch switch. */
    fun missingAtOrBelow(path: String): List<String> {
        val root = File(path).toPath().toAbsolutePath().normalize()
        return paths.filter { tab ->
            val file = File(tab).toPath().toAbsolutePath().normalize()
            file.startsWith(root) && !Files.isRegularFile(file)
        }
    }

    fun restoredIn(workspaceRoot: File): AgentWorkspaceTabs {
        val root = workspaceRoot.toPath().toAbsolutePath().normalize()

        fun validPath(path: String): String? {
            val normalized = File(path).toPath().toAbsolutePath().normalize()
            return normalized.toString().takeIf { normalized.startsWith(root) && Files.isRegularFile(normalized) }
        }

        val restoredPaths = paths.mapNotNull(::validPath).distinct()
        val restoredPathSet = restoredPaths.toSet()
        val restoredRecentPaths = recentPaths.mapNotNull(::validPath).filter { it in restoredPathSet }.distinct()
        val restoredClosedPaths = closedPaths.mapNotNull(::validPath).distinct()
        val restoredActivePath = activePath?.let(::validPath)?.takeIf { it in restoredPathSet }

        return copy(
            paths = restoredPaths,
            activePath = restoredActivePath
                ?: restoredRecentPaths.firstOrNull()
                ?: restoredPaths.lastOrNull(),
            recentPaths = restoredRecentPaths,
            closedPaths = restoredClosedPaths,
        )
    }

    private fun rememberClosed(newlyClosed: List<String>): List<String> = (newlyClosed + closedPaths.filterNot { it in newlyClosed }).take(MAX_CLOSED_PATHS)

    private fun File.normalizedPath(): String = absoluteFile.normalize().path

    private companion object {
        const val MAX_CLOSED_PATHS = 20
    }
}

internal fun workspaceFileFor(workDir: File, path: String): File? = runCatching {
    val root = workDir.canonicalFile.toPath()
    val target = File(path).canonicalFile.toPath()
    if (target.startsWith(root) && Files.isRegularFile(target)) {
        workDir.toPath().resolve(root.relativize(target)).toFile()
    } else {
        null
    }
}.getOrNull()

/**
 * The file an editor tab for [path] shows: a workspace file with the workspace root's spelling, or any other regular
 * file as its absolute path. `null` for a folder, a missing file or an invalid path.
 */
internal fun editorFileFor(workDir: File, path: String): File? = workspaceFileFor(workDir, path)
    ?: runCatching { File(path).absoluteFile.normalize().takeIf { Files.isRegularFile(it.toPath()) } }.getOrNull()

/** Whether [file] is UTF-8 text of at most [maxBytes], so the editor can show it. */
internal fun isEditorReadable(file: File, maxBytes: Long): Boolean = runCatching {
    val path = file.toPath()
    Files.size(path) <= maxBytes && AgentWorkspaceFileIO.read(path, maxBytes) is AgentWorkspaceFileIO.Text
}.getOrDefault(false)

/**
 * [file] as the editor labels it, with `/` separators: relative to [workDir] inside the workspace, `~/…` under the
 * home folder, otherwise absolute.
 */
internal fun agentEditorDisplayPath(file: File, workDir: File, home: File = File(System.getProperty("user.home"))): String {
    val path = file.toPath().toAbsolutePath().normalize()
    val root = workDir.toPath().toAbsolutePath().normalize()
    val homePath = home.toPath().toAbsolutePath().normalize()
    return when {
        path.startsWith(root) && path != root -> root.relativize(path).joinToString("/")
        path.startsWith(homePath) && path != homePath -> "~/" + homePath.relativize(path).joinToString("/")
        else -> path.toString().replace(File.separatorChar, '/')
    }
}
