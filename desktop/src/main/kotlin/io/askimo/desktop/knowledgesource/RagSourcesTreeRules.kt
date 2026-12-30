/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.rag.state.IndexStateManager
import io.askimo.ui.common.theme.AppColors
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/** Max results shown in search mode to keep rendering fast. */
internal const val SEARCH_RESULTS_CAP = 200

/** Pause after the last keystroke before the flat index is filtered. */
internal val SEARCH_DEBOUNCE = 300.milliseconds

/** File and folder names of [index] that contain [query], ignoring case, up to [SEARCH_RESULTS_CAP]. */
internal fun searchPaths(index: List<String>, query: String): List<String> = index
    .filter { path -> File(path).name.contains(query, ignoreCase = true) }
    .take(SEARCH_RESULTS_CAP)

/** Whether the search stopped at [SEARCH_RESULTS_CAP], so more files may match than are listed. */
internal fun isSearchCapped(resultCount: Int): Boolean = resultCount >= SEARCH_RESULTS_CAP

/** Where the first match of [query] sits in [fileName], ignoring case, or null when it does not appear. */
internal fun matchRange(fileName: String, query: String): IntRange? {
    val start = fileName.indexOf(query, ignoreCase = true)
    return if (start >= 0) start until start + query.length else null
}

/** The row background: a chat selection wins over the viewer selection, and a plain row has none. */
internal fun treeRowElevation(isSelected: Boolean, isInChatSelection: Boolean): AppColors.Elevation? = when {
    isInChatSelection -> AppColors.Elevation.RAISED
    isSelected -> AppColors.Elevation.SELECTED
    else -> null
}

internal fun isPathIndexed(path: String, indexedPaths: Set<String>): Boolean = IndexStateManager.normalizePathKey(path) in indexedPaths

internal fun treeNodeFor(source: KnowledgeSourceConfig): TreeNode = when (source) {
    is LocalFoldersKnowledgeSourceConfig -> FolderTreeNode(path = source.resourceIdentifier, source = source)
    is LocalFilesKnowledgeSourceConfig -> FileTreeNode(path = source.resourceIdentifier, source = source)
    is UrlKnowledgeSourceConfig -> UrlTreeNode(url = source.resourceIdentifier, source = source)
}

/** The node a search result stands for: a file when it is one on disk, otherwise a folder. */
internal fun searchResultNode(path: String, isFile: Boolean): TreeNode = if (isFile) {
    FileTreeNode(path = path, source = LocalFilesKnowledgeSourceConfig(resourceIdentifier = path))
} else {
    FolderTreeNode(path = path, source = LocalFoldersKnowledgeSourceConfig(resourceIdentifier = path))
}

/**
 * Builds a flat list of all file (and folder) paths from the given knowledge sources.
 * Folders are walked recursively. Must be called on a background thread.
 */
internal fun buildFlatIndex(sources: List<KnowledgeSourceConfig>): List<String> {
    val result = mutableListOf<String>()
    for (source in sources) {
        when (source) {
            is LocalFoldersKnowledgeSourceConfig -> walkDirectory(File(source.resourceIdentifier), result)
            is LocalFilesKnowledgeSourceConfig -> result.add(source.resourceIdentifier)
            is UrlKnowledgeSourceConfig -> result.add(source.resourceIdentifier)
        }
    }
    return result
}

/** Recursive walk — adds files and sub-folders to [out]. */
private fun walkDirectory(dir: File, out: MutableList<String>) {
    if (!dir.exists() || !dir.isDirectory) return
    val entries = dir.listFiles() ?: return
    for (entry in entries) {
        out.add(entry.absolutePath)
        if (entry.isDirectory) walkDirectory(entry, out)
    }
}

/** The direct children of a folder: sub-folders first, then files, each group by lower-cased name. */
internal fun loadFolderChildren(folderPath: String): List<TreeNode> {
    val folder = File(folderPath)
    if (!folder.exists() || !folder.isDirectory) return emptyList()
    val files = folder.listFiles() ?: return emptyList()
    val sorted = files.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
    return sorted.map { file ->
        if (file.isDirectory) {
            FolderTreeNode(path = file.absolutePath, source = LocalFoldersKnowledgeSourceConfig(resourceIdentifier = file.absolutePath))
        } else {
            FileTreeNode(path = file.absolutePath, source = LocalFilesKnowledgeSourceConfig(resourceIdentifier = file.absolutePath))
        }
    }
}
