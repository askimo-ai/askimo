/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import java.io.File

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

    private fun rememberClosed(newlyClosed: List<String>): List<String> = (newlyClosed + closedPaths.filterNot { it in newlyClosed }).take(MAX_CLOSED_PATHS)

    private fun File.normalizedPath(): String = absoluteFile.normalize().path

    private companion object {
        const val MAX_CLOSED_PATHS = 20
    }
}

internal object AgentWorkspaceTabSessions {
    private var workspacePath: String? = null
    private var tabs = AgentWorkspaceTabs()

    @Synchronized
    fun get(workspacePath: String): AgentWorkspaceTabs {
        if (this.workspacePath != workspacePath) {
            this.workspacePath = workspacePath
            tabs = AgentWorkspaceTabs()
        }
        return tabs
    }

    @Synchronized
    fun set(workspacePath: String, tabs: AgentWorkspaceTabs) {
        if (this.workspacePath != workspacePath) {
            this.workspacePath = workspacePath
        }
        this.tabs = tabs
    }
}
