/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import java.io.File

internal data class AgentWorkspaceTabs(
    val paths: List<String> = emptyList(),
    val activePath: String? = null,
) {
    fun open(file: File): AgentWorkspaceTabs {
        val path = file.normalizedPath()
        return copy(
            paths = if (path in paths) paths else paths + path,
            activePath = path,
        )
    }

    fun select(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        return if (normalized in paths) copy(activePath = normalized) else this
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
        return copy(paths = remaining, activePath = nextActive)
    }

    fun closeOthers(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        return if (normalized in paths) copy(paths = listOf(normalized), activePath = normalized) else this
    }

    fun closeToRight(path: String): AgentWorkspaceTabs {
        val normalized = File(path).normalizedPath()
        val index = paths.indexOf(normalized)
        return if (index >= 0) {
            copy(paths = paths.take(index + 1), activePath = normalized)
        } else {
            this
        }
    }

    fun closeAll(): AgentWorkspaceTabs = AgentWorkspaceTabs()

    fun rename(oldPath: String, newFile: File): AgentWorkspaceTabs {
        val oldNormalized = File(oldPath).normalizedPath()
        val newNormalized = newFile.normalizedPath()
        if (oldNormalized !in paths) return this

        val renamedPaths = paths.map { if (it == oldNormalized) newNormalized else it }.distinct()
        val renamedActivePath = if (activePath == oldNormalized) newNormalized else activePath
        return copy(paths = renamedPaths, activePath = renamedActivePath)
    }

    fun closeAtOrBelow(path: String): AgentWorkspaceTabs {
        val root = File(path).toPath().toAbsolutePath().normalize()
        val remaining = paths.filterNot { File(it).toPath().toAbsolutePath().normalize().startsWith(root) }
        val nextActive = activePath?.takeIf { it in remaining } ?: remaining.lastOrNull()
        return copy(paths = remaining, activePath = nextActive)
    }

    private fun File.normalizedPath(): String = absoluteFile.normalize().path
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
