/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import java.nio.file.Path

/**
 * The repository the Git menu opens, of the workspace's [roots]: the deepest one containing [activeFile], the file open
 * in the editor; else [lastOpened] while it is still listed; else the first. Null when [roots] is empty.
 */
internal fun gitMenuRepo(roots: List<Path>, activeFile: Path?, lastOpened: Path?): Path? {
    val file = activeFile?.run { toAbsolutePath().normalize() }
    return file?.let { path -> roots.filter(path::startsWith).maxByOrNull { it.nameCount } }
        ?: lastOpened?.takeIf { it in roots }
        ?: roots.firstOrNull()
}

/**
 * The repositories the Repository dialog's picker lists: the workspace's [roots], plus [current] when it is not among
 * them (such as a submodule opened from a folder's `Git ▸` menu), sorted by path.
 */
internal fun gitRepoPickerRoots(roots: List<Path>, current: Path): List<Path> = if (current in roots) roots else roots.plusElement(current).sorted()

/**
 * [repoRoot]'s path as the picker shows it under its name: relative to [workspaceRoot], or whole when it is not below
 * it. Null for a repository directly in the workspace, whose relative path is just its name.
 */
internal fun gitRepoPickerPath(repoRoot: Path, workspaceRoot: Path): String? = when {
    repoRoot == workspaceRoot || !repoRoot.startsWith(workspaceRoot) -> repoRoot.toString()
    else -> workspaceRoot.relativize(repoRoot).takeIf { it.nameCount > 1 }?.toString()
}
