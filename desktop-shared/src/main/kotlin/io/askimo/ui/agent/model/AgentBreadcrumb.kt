/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import java.io.File
import java.nio.file.Files

internal data class AgentBreadcrumbSegment(
    val name: String,
    val file: File,
    val isFile: Boolean,
)

internal data class AgentBreadcrumbEntry(
    val file: File,
    val isDirectory: Boolean,
)

/**
 * Every level from the workspace root down to [path], or an empty list when [path] is not a
 * regular file inside [workspaceRoot]. Segment files keep the workspace root's spelling so they
 * match the paths used by the workspace tree and editor tabs.
 */
internal fun agentWorkspaceBreadcrumbSegments(
    workspaceRoot: File,
    path: String,
): List<AgentBreadcrumbSegment> {
    val rootPath = runCatching { workspaceRoot.canonicalFile.toPath() }.getOrNull() ?: return emptyList()
    val targetPath = runCatching { File(path).canonicalFile.toPath() }.getOrNull() ?: return emptyList()
    if (!Files.isDirectory(rootPath) || !Files.isRegularFile(targetPath) || !targetPath.startsWith(rootPath)) {
        return emptyList()
    }

    val root = workspaceRoot.absoluteFile.normalize()
    val parts = rootPath.relativize(targetPath).map { it.toString() }
    return buildList {
        add(AgentBreadcrumbSegment(name = root.name.ifEmpty { root.path }, file = root, isFile = false))
        var current = root
        parts.forEachIndexed { index, part ->
            current = File(current, part)
            add(AgentBreadcrumbSegment(name = part, file = current, isFile = index == parts.lastIndex))
        }
    }
}

/**
 * Index of the first segment to show when the breadcrumb must fit [maxWidth]. Leading segments
 * collapse behind an ellipsis of [ellipsisWidth]; the last segment always stays visible.
 */
internal fun agentBreadcrumbFirstVisibleIndex(
    segmentWidths: List<Int>,
    ellipsisWidth: Int,
    maxWidth: Int,
): Int {
    if (segmentWidths.isEmpty() || segmentWidths.sum() <= maxWidth) return 0

    var firstVisible = segmentWidths.lastIndex
    var remaining = maxWidth - ellipsisWidth - segmentWidths.last()
    while (firstVisible > 1 && segmentWidths[firstVisible - 1] <= remaining) {
        firstVisible--
        remaining -= segmentWidths[firstVisible]
    }
    return firstVisible
}

/** Folders first, then files, each sorted case-insensitively — the workspace tree's order. */
internal fun agentBreadcrumbFolderEntries(folder: File): List<AgentBreadcrumbEntry> = folder.listFiles()
    .orEmpty()
    .map { AgentBreadcrumbEntry(file = it, isDirectory = it.isDirectory) }
    .sortedWith(compareBy<AgentBreadcrumbEntry> { !it.isDirectory }.thenBy { it.file.name.lowercase() })
