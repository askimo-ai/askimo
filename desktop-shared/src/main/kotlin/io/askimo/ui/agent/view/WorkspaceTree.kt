/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.ui.agent.git.model.WorkspaceGitDecoration
import java.io.File
import java.nio.file.Path

// ── Domain model ──────────────────────────────────────────────────────────────

internal sealed interface WorkspaceNode {
    val file: File
    val displayName: String
}

internal data class WorkspaceFolderNode(override val file: File) : WorkspaceNode {
    override val displayName: String = file.name.ifEmpty { file.path }
}

internal data class WorkspaceFileNode(override val file: File) : WorkspaceNode {
    override val displayName: String = file.name
}

internal data class WorkspaceRenderItem(
    val node: WorkspaceNode,
    val depth: Int,
    val isInsideHiddenFolder: Boolean = false,
)

// ── Multi-selection helpers ───────────────────────────────────────────────────

/** Describes how a click on a workspace row should affect the selection. */
internal enum class WorkspaceClickKind { SINGLE, TOGGLE, RANGE }

/**
 * Applies the effect of a click on [node] to the selection state.
 *
 * - [WorkspaceClickKind.SINGLE]: clears the multi-selection; opens the file preview if [node]
 *   is a file (folders only toggle expansion, handled by the caller).
 * - [WorkspaceClickKind.TOGGLE] (Cmd/Ctrl+Click): adds/removes [node] from the multi-selection.
 * - [WorkspaceClickKind.RANGE] (Shift+Click): selects every visible row between the last
 *   selected/toggled row and [node].
 */
internal fun handleWorkspaceClick(
    node: WorkspaceNode,
    kind: WorkspaceClickKind,
    renderItems: List<WorkspaceRenderItem>,
    selectedPaths: MutableMap<String, Boolean>,
    lastSelectedPath: String?,
    onLastSelectedPathChange: (String) -> Unit,
    onSelectSingleFile: (File?) -> Unit,
) {
    val path = node.file.absolutePath
    when (kind) {
        WorkspaceClickKind.SINGLE -> {
            selectedPaths.clear()
            onLastSelectedPathChange(path)
            if (node is WorkspaceFileNode) onSelectSingleFile(node.file)
        }

        WorkspaceClickKind.TOGGLE -> {
            if (selectedPaths[path] == true) {
                selectedPaths.remove(path)
            } else {
                selectedPaths[path] = true
            }
            onLastSelectedPathChange(path)
        }

        WorkspaceClickKind.RANGE -> {
            val anchorIndex = lastSelectedPath?.let { anchor -> renderItems.indexOfFirst { it.node.file.absolutePath == anchor } } ?: -1
            val targetIndex = renderItems.indexOfFirst { it.node.file.absolutePath == path }
            if (anchorIndex < 0 || targetIndex < 0) {
                selectedPaths[path] = true
            } else {
                val range = if (anchorIndex <= targetIndex) anchorIndex..targetIndex else targetIndex..anchorIndex
                range.forEach { i -> selectedPaths[renderItems[i].node.file.absolutePath] = true }
            }
            onLastSelectedPathChange(path)
        }
    }
}

/** Whether this path is [ancestorPath] itself or lies inside it. A null path is neither. */
internal fun String?.isSameOrInside(ancestorPath: String): Boolean = this != null && (this == ancestorPath || startsWith(ancestorPath + File.separator))

// ── Render list builder ───────────────────────────────────────────────────────

private fun buildWorkspaceRenderList(
    nodes: List<WorkspaceNode>,
    depth: Int,
    expandedPaths: Map<String, Boolean>,
    isInsideHiddenFolder: Boolean,
): List<WorkspaceRenderItem> {
    val result = mutableListOf<WorkspaceRenderItem>()
    for (node in nodes) {
        val isInsideHiddenFolderForNode = isInsideHiddenFolder ||
            (node is WorkspaceFolderNode && node.file.name.startsWith('.'))
        result += WorkspaceRenderItem(node, depth, isInsideHiddenFolderForNode)
        if (node is WorkspaceFolderNode && expandedPaths[node.file.absolutePath] == true) {
            result += buildWorkspaceRenderList(
                loadWorkspaceChildren(node.file),
                depth + 1,
                expandedPaths,
                isInsideHiddenFolderForNode,
            )
        }
    }
    return result
}

/** Adds the workspace folder itself as the top row, with its contents nested underneath. */
internal fun buildWorkspaceTree(
    root: WorkspaceFolderNode,
    rootChildren: List<WorkspaceNode>,
    expandedPaths: Map<String, Boolean>,
): List<WorkspaceRenderItem> = buildList {
    add(WorkspaceRenderItem(root, depth = 0, isInsideHiddenFolder = root.file.name.startsWith('.')))
    if (expandedPaths[root.file.absolutePath] == true) {
        addAll(
            buildWorkspaceRenderList(
                rootChildren,
                depth = 1,
                expandedPaths = expandedPaths,
                isInsideHiddenFolder = root.file.name.startsWith('.'),
            ),
        )
    }
}

// ── File system helpers ───────────────────────────────────────────────────────

internal fun loadWorkspaceChildren(dir: File): List<WorkspaceNode> {
    if (!dir.exists() || !dir.isDirectory) return emptyList()
    val files = dir.listFiles() ?: return emptyList()
    return files
        .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        .map { if (it.isDirectory) WorkspaceFolderNode(it) else WorkspaceFileNode(it) }
}

// ── Reveal helpers ────────────────────────────────────────────────────────────

internal fun normalizedWorkspacePath(path: String): Path = File(path).toPath().toAbsolutePath().normalize()

/** Whether [filePath] is an existing file strictly inside the workspace at [workDirPath], so the tree can reveal it. */
internal fun canRevealWorkspaceFile(workDirPath: Path, filePath: Path?): Boolean = filePath != null &&
    filePath != workDirPath &&
    filePath.startsWith(workDirPath) &&
    filePath.toFile().isFile

/** The folders to expand to show [target], outermost first, or null when [target] is not under [workDirPath]. */
internal fun workspaceRevealFolders(workDirPath: Path, target: Path): List<File>? {
    val folders = mutableListOf<File>()
    var parent = target.parent?.toFile()
    while (parent != null && normalizedWorkspacePath(parent.path) != workDirPath) {
        folders += parent
        parent = parent.parentFile
    }
    return if (parent != null) folders.asReversed() else null
}

// ── Git decoration ────────────────────────────────────────────────────────────

/** The workspace root row also gets the branch chip of a repository that contains the workspace. */
internal fun VcsStatusSnapshot.decorationFor(node: WorkspaceNode, isWorkspaceRoot: Boolean): WorkspaceGitDecoration {
    if (this === VcsStatusSnapshot.EMPTY) return WorkspaceGitDecoration.NONE
    val path = node.file.toPath().toAbsolutePath().normalize()
    return when (node) {
        is WorkspaceFileNode -> statusOf(path)?.let { WorkspaceGitDecoration(status = it) } ?: WorkspaceGitDecoration.NONE

        is WorkspaceFolderNode -> WorkspaceGitDecoration(
            status = statusOf(path)?.takeIf { it == VcsFileStatus.UNTRACKED },
            hasFolderChanges = isDirtyFolder(path),
            repo = repos[path] ?: if (isWorkspaceRoot) repoContaining(path) else null,
        )
    }
}
