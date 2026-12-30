/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.snapshots.SnapshotStateSet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Tree view of RAG knowledge sources — expandable/collapsible files and folders. In search
 * mode, a pre-built flat index is filtered (debounced 300 ms, capped at 200 results).
 *
 * When [onAddToChat] is set, each row gets a "+" quick-add button, a context-menu "Add to
 * chat" option, and a sticky bottom bar for multi-file selection.
 *
 * Shared between the Project side panel and Resource Collection detail view — neither
 * package depends on the other, both depend only on this component.
 *
 * @param sources        Knowledge source configs to display.
 * @param indexedPaths   Normalized path keys of indexed files, used for the per-file indexed status icons.
 * @param modifier       Modifier applied to the tree.
 * @param selectedNode   Currently selected node (hoisted for viewer integration).
 * @param onNodeSelected Called on selection; `null` to deselect.
 * @param onRemove       Called when the user removes a knowledge source.
 * @param onAddToChat    Called with file paths to attach to chat; `null` to disable.
 * @param onWatchToggle  Called when toggling "watch for changes" on a top-level folder
 *                       (level 0 only); `null` to disable the toggle UI.
 * @param indexBuilder   Builds the search index on [Dispatchers.IO] when the sources change.
 */
@Composable
fun ragSourcesTree(
    sources: List<KnowledgeSourceConfig>,
    indexedPaths: Set<String> = emptySet(),
    modifier: Modifier = Modifier,
    selectedNode: TreeNode? = null,
    onNodeSelected: (TreeNode?) -> Unit = {},
    onRemove: (KnowledgeSourceConfig) -> Unit = {},
    onAddToChat: ((List<String>) -> Unit)? = null,
    onWatchToggle: ((LocalFoldersKnowledgeSourceConfig, Boolean) -> Unit)? = null,
    indexBuilder: suspend (List<KnowledgeSourceConfig>) -> List<String> = { buildFlatIndex(it) },
) {
    val chatSelection = remember { mutableStateSetOf<String>() }

    // Folder expanded state — survives search mode switches
    val expandedFolders = remember { mutableStateMapOf<String, Boolean>() }

    val flatIndex = rememberFlatIndex(sources, indexBuilder)
    var searchQuery by remember { mutableStateOf("") }
    val searchResults = rememberSearchResults(searchQuery, flatIndex)

    val treeNodes = remember(sources) { sources.map(::treeNodeFor) }
    val listState = rememberLazyListState()
    val searchListState = rememberLazyListState()

    Column(modifier = modifier) {
        treeSearchField(query = searchQuery, onQueryChange = { searchQuery = it })

        Box(modifier = Modifier.weight(1f)) {
            if (searchQuery.isNotEmpty()) {
                searchResultsView(
                    isIndexBuilding = flatIndex == null,
                    results = searchResults,
                    query = searchQuery.trim(),
                    listState = searchListState,
                    indexedPaths = indexedPaths,
                    selectedPath = selectedNode?.fullPath,
                    chatSelection = chatSelection,
                    onNodeSelected = onNodeSelected,
                    onAddToChat = onAddToChat,
                )
            } else {
                treeNodeList(
                    nodes = treeNodes,
                    listState = listState,
                    indexedPaths = indexedPaths,
                    selectedNode = selectedNode,
                    onNodeSelected = onNodeSelected,
                    onRemove = onRemove,
                    chatSelection = chatSelection,
                    onAddToChat = onAddToChat,
                    expandedFolders = expandedFolders,
                    onWatchToggle = onWatchToggle,
                )
            }
        }

        // Sticky bottom action bar — only shown when files are selected for chat
        if (onAddToChat != null && chatSelection.isNotEmpty()) {
            chatSelectionBar(
                selectedCount = chatSelection.size,
                onClear = { chatSelection.clear() },
                onAdd = {
                    onAddToChat(chatSelection.toList())
                    chatSelection.clear()
                },
            )
        }
    }
}

/**
 * The flat file index for search, built once per [sources] change on [Dispatchers.IO] so the UI
 * thread never blocks. `null` while it is being built.
 */
@Composable
private fun rememberFlatIndex(
    sources: List<KnowledgeSourceConfig>,
    indexBuilder: suspend (List<KnowledgeSourceConfig>) -> List<String>,
): List<String>? {
    var flatIndex by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(sources) {
        flatIndex = null // reset to show loading if needed
        flatIndex = withContext(Dispatchers.IO) {
            indexBuilder(sources)
        }
    }
    return flatIndex
}

/**
 * The paths of [flatIndex] that match [searchQuery], recomputed [SEARCH_DEBOUNCE] after the last
 * change. The previous results stay until then.
 */
@Composable
private fun rememberSearchResults(searchQuery: String, flatIndex: List<String>?): List<String> {
    var searchResults by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(searchQuery, flatIndex) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            searchResults = emptyList()
        } else {
            delay(SEARCH_DEBOUNCE)
            val index = flatIndex
            if (index != null) {
                searchResults = withContext(Dispatchers.Default) { searchPaths(index, query) }
            }
        }
    }
    return searchResults
}

@Composable
private fun treeSearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        placeholder = {
            Text(
                text = stringResource("rag.tree.search.placeholder"),
                style = AppTextStyles.caption,
                color = AppColors.secondaryIconColor(),
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) clearSearchButton(onClick = { onQueryChange("") })
        },
        singleLine = true,
        textStyle = AppTextStyles.caption,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            unfocusedBorderColor = AppColors.codeBlockBorderColor(),
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
        ),
    )
}

@Composable
private fun clearSearchButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand)) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = stringResource("rag.tree.search.clear"),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
    }
}

/** Search mode: a spinner while the index builds, a hint without matches, otherwise the result list. */
@Composable
private fun BoxScope.searchResultsView(
    isIndexBuilding: Boolean,
    results: List<String>,
    query: String,
    listState: LazyListState,
    indexedPaths: Set<String>,
    selectedPath: String?,
    chatSelection: SnapshotStateSet<String>,
    onNodeSelected: (TreeNode?) -> Unit,
    onAddToChat: ((List<String>) -> Unit)?,
) {
    when {
        isIndexBuilding -> searchStatusMessage { searchIndexingMessage() }

        results.isEmpty() -> searchStatusMessage {
            Text(
                text = stringResource("rag.tree.search.no.results"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        else -> {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().padding(start = Spacing.large, end = Spacing.extraLarge),
                verticalArrangement = Arrangement.spacedBy(Spacing.micro),
            ) {
                item { searchResultsHeader(results.size) }
                items(results, key = { it }) { path ->
                    searchResultItem(
                        path = path,
                        query = query,
                        indexedPaths = indexedPaths,
                        isSelected = selectedPath == path,
                        isInChatSelection = path in chatSelection,
                        onSelect = onNodeSelected,
                        onAddToSelection = { chatSelection.add(path) },
                        onRemoveFromSelection = { chatSelection.remove(path) },
                        onAddToChat = onAddToChat,
                    )
                }
            }
            VerticalScrollbar(
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                adapter = rememberScrollbarAdapter(listState),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
private fun searchStatusMessage(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().padding(Spacing.large), contentAlignment = Alignment.Center) {
        content()
    }
}

@Composable
private fun searchIndexingMessage() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppComponents.loadingSpinner(size = 14.dp)
        Text(
            text = stringResource("rag.tree.search.indexing"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Result count header — says "capped" when more files may match than are listed. */
@Composable
private fun searchResultsHeader(resultCount: Int) {
    Text(
        text = if (isSearchCapped(resultCount)) {
            stringResource("rag.tree.search.results.capped", SEARCH_RESULTS_CAP)
        } else {
            stringResource("rag.tree.search.results.count", resultCount)
        },
        style = AppTextStyles.hint,
        color = AppColors.secondaryIconColor(),
        modifier = Modifier.padding(vertical = Spacing.extraSmall),
    )
}

/** Normal mode: the sources as an expandable tree. */
@Composable
private fun BoxScope.treeNodeList(
    nodes: List<TreeNode>,
    listState: LazyListState,
    indexedPaths: Set<String>,
    selectedNode: TreeNode?,
    onNodeSelected: (TreeNode?) -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    chatSelection: SnapshotStateSet<String>,
    onAddToChat: ((List<String>) -> Unit)?,
    expandedFolders: SnapshotStateMap<String, Boolean>,
    onWatchToggle: ((LocalFoldersKnowledgeSourceConfig, Boolean) -> Unit)?,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.large, end = Spacing.extraLarge),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        items(nodes) { node ->
            treeNodeItem(
                node = node,
                level = 0,
                indexedPaths = indexedPaths,
                selectedNode = selectedNode,
                onNodeSelected = onNodeSelected,
                onRemove = onRemove,
                chatSelection = chatSelection,
                onAddToChat = onAddToChat,
                expandedPaths = expandedFolders,
                onWatchToggle = onWatchToggle,
            )
        }
    }
    VerticalScrollbar(
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        adapter = rememberScrollbarAdapter(listState),
        style = AppComponents.scrollbarStyle(),
    )
}

/** The bar under the tree that counts the files picked for chat and offers to attach or clear them. */
@Composable
private fun chatSelectionBar(selectedCount: Int, onClear: () -> Unit, onAdd: () -> Unit) {
    HorizontalDivider()
    val barContentColor = AppColors.contentColorFor(AppColors.Elevation.RAISED)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surfaceColor(AppColors.Elevation.RAISED))
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            Icon(imageVector = Icons.Default.AttachFile, contentDescription = null, tint = barContentColor, modifier = Modifier.size(16.dp))
            Text(text = stringResource("rag.tree.chat.selected", selectedCount), style = AppTextStyles.fieldLabel, color = barContentColor)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClear, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(text = stringResource("rag.tree.chat.clear"), color = barContentColor)
            }
            primaryButton(onClick = onAdd) {
                Icon(imageVector = Icons.Default.AttachFile, contentDescription = null, tint = LocalContentColor.current, modifier = Modifier.size(14.dp))
                Text(
                    text = stringResource("rag.tree.chat.add"),
                    modifier = Modifier.padding(start = Spacing.extraSmall),
                )
            }
        }
    }
}

// ── Tree node classes ──────────────────────────────────────────────────────

sealed interface TreeNode {
    val displayName: String
    val fullPath: String
}

data class FolderTreeNode(
    val path: String,
    val source: LocalFoldersKnowledgeSourceConfig,
    val children: List<TreeNode> = emptyList(),
) : TreeNode {
    override val displayName: String = File(path).name.ifEmpty { path }
    override val fullPath: String = path
}

data class FileTreeNode(
    val path: String,
    val source: LocalFilesKnowledgeSourceConfig,
) : TreeNode {
    override val displayName: String = File(path).name.ifEmpty { path }
    override val fullPath: String = path
}

data class UrlTreeNode(
    val url: String,
    val source: UrlKnowledgeSourceConfig,
) : TreeNode {
    override val displayName: String = url
    override val fullPath: String = url
}

@Composable
internal fun treeNodeItem(
    node: TreeNode,
    level: Int,
    indexedPaths: Set<String>,
    selectedNode: TreeNode?,
    onNodeSelected: (TreeNode) -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    chatSelection: SnapshotStateSet<String> = remember { mutableStateSetOf() },
    onAddToChat: ((List<String>) -> Unit)? = null,
    expandedPaths: SnapshotStateMap<String, Boolean> = remember { mutableStateMapOf() },
    onWatchToggle: ((LocalFoldersKnowledgeSourceConfig, Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    when (node) {
        is FolderTreeNode -> folderNodeItem(node, level, indexedPaths, selectedNode, onNodeSelected, onRemove, chatSelection, onAddToChat, expandedPaths, onWatchToggle, modifier)
        is FileTreeNode -> fileNodeItem(node, level, indexedPaths, selectedNode, onNodeSelected, onRemove, chatSelection, onAddToChat, modifier)
        is UrlTreeNode -> urlNodeItem(node, level, selectedNode, onNodeSelected, onRemove, modifier)
    }
}
