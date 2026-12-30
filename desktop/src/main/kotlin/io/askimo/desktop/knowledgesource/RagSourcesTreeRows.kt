/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.knowledgesource

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.onClick
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.snapshots.SnapshotStateSet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.ui.common.components.indexedIcon
import io.askimo.ui.common.components.notIndexedIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.io.File

private val rowShape = RoundedCornerShape(4.dp)

/** Start padding that indents a row by one 16 dp step per tree level, plus [extra]. */
private fun indentation(level: Int, extra: Int = 0) = (level * 16 + extra).dp

@Composable
private fun treeRowBackground(isSelected: Boolean, isInChatSelection: Boolean = false): Color = treeRowElevation(isSelected, isInChatSelection)
    ?.let { AppColors.surfaceColor(it) }
    ?: Color.Transparent

/**
 * A single flat search result row — shows filename bold + full path dimmed below.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun searchResultItem(
    path: String,
    query: String,
    indexedPaths: Set<String>,
    isSelected: Boolean,
    isInChatSelection: Boolean,
    onSelect: (TreeNode) -> Unit,
    onAddToSelection: () -> Unit,
    onRemoveFromSelection: () -> Unit,
    onAddToChat: ((List<String>) -> Unit)?,
) {
    val file = File(path)
    val isFile = file.isFile
    val node = searchResultNode(path, isFile)

    themedTooltip(text = path) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(treeRowBackground(isSelected, isInChatSelection), rowShape)
                .onClick(
                    matcher = PointerMatcher.mouse(PointerButton.Primary),
                    onClick = { onSelect(node) },
                    onDoubleClick = { openInFileBrowser(path) },
                )
                .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro)
                .pointerHoverIcon(PointerIcon.Hand),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (isFile) Icons.AutoMirrored.Filled.InsertDriveFile else Icons.Default.Folder,
                contentDescription = null,
                tint = AppColors.secondaryIconColor(),
                modifier = Modifier.size(16.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                highlightedFileName(fileName = file.name, query = query)
                Text(
                    text = file.parent ?: path,
                    style = AppTextStyles.hint,
                    color = AppColors.secondaryIconColor(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            indexStatusBadge(isIndexed = isPathIndexed(path, indexedPaths))
            if (onAddToChat != null && isFile) {
                chatSelectionToggle(isInChatSelection, onAdd = onAddToSelection, onRemove = onRemoveFromSelection)
            }
        }
    }
}

/** The file name with the first match of [query] emphasized; shown as plain text when nothing matches. */
@Composable
private fun highlightedFileName(fileName: String, query: String) {
    val match = matchRange(fileName, query)
    if (match == null) {
        Text(text = fileName, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val emphasis = SpanStyle(background = AppColors.surfaceColor(AppColors.Elevation.RECESSED), fontWeight = FontWeight.SemiBold)
    BasicText(
        text = buildAnnotatedString {
            append(fileName.substring(0, match.first))
            withStyle(emphasis) { append(fileName.substring(match)) }
            append(fileName.substring(match.last + 1))
        },
        style = AppTextStyles.caption.copy(color = MaterialTheme.colorScheme.onSurface),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Whether the file is part of the retrieval index; the state is told apart by shape and color, and by a tooltip. */
@Composable
private fun indexStatusBadge(isIndexed: Boolean) {
    themedTooltip(text = stringResource(if (isIndexed) "rag.tree.status.indexed" else "rag.tree.status.not_indexed")) {
        if (isIndexed) {
            indexedIcon(size = 14.dp)
        } else {
            notIndexedIcon(size = 14.dp)
        }
    }
}

/** The "+" / check button that puts a file in or takes it out of the chat selection. */
@Composable
private fun chatSelectionToggle(isInChatSelection: Boolean, onAdd: () -> Unit, onRemove: () -> Unit) {
    val iconModifier = Modifier.size(16.dp)
    if (isInChatSelection) {
        IconButton(onClick = onRemove, modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(imageVector = Icons.Default.CheckCircle, contentDescription = stringResource("rag.tree.chat.deselect"), tint = MaterialTheme.colorScheme.secondary, modifier = iconModifier)
        }
    } else {
        IconButton(onClick = onAdd, modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(imageVector = Icons.Default.AddCircleOutline, contentDescription = stringResource("rag.tree.chat.select"), tint = AppColors.secondaryIconColor(), modifier = iconModifier)
        }
    }
}

/** A context menu entry: runs [action], then calls [onDone] so the menu closes. */
@Composable
private fun contextMenuItem(labelKey: String, icon: ImageVector, onDone: () -> Unit, action: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(labelKey)) },
        onClick = {
            action()
            onDone()
        },
        leadingIcon = { Icon(icon, contentDescription = null) },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun folderNodeItem(
    node: FolderTreeNode,
    level: Int,
    indexedPaths: Set<String>,
    selectedNode: TreeNode?,
    onNodeSelected: (TreeNode) -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    chatSelection: SnapshotStateSet<String>,
    onAddToChat: ((List<String>) -> Unit)?,
    expandedPaths: SnapshotStateMap<String, Boolean>,
    onWatchToggle: ((LocalFoldersKnowledgeSourceConfig, Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val isExpanded = expandedPaths[node.path] == true
    val children = remember(node.path, isExpanded) {
        if (isExpanded) loadFolderChildren(node.path) else emptyList()
    }

    Column(modifier = modifier) {
        folderRow(
            node = node,
            level = level,
            isExpanded = isExpanded,
            isSelected = selectedNode == node,
            onToggle = {
                expandedPaths[node.path] = !isExpanded
                onNodeSelected(node)
            },
            onRemove = onRemove,
            onWatchToggle = onWatchToggle,
        )
        if (isExpanded && children.isNotEmpty()) {
            Column {
                children.forEach { child ->
                    treeNodeItem(node = child, level = level + 1, indexedPaths = indexedPaths, selectedNode = selectedNode, onNodeSelected = onNodeSelected, onRemove = onRemove, chatSelection = chatSelection, onAddToChat = onAddToChat, expandedPaths = expandedPaths, onWatchToggle = null)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun folderRow(
    node: FolderTreeNode,
    level: Int,
    isExpanded: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    onWatchToggle: ((LocalFoldersKnowledgeSourceConfig, Boolean) -> Unit)?,
) {
    var isContextMenuVisible by remember { mutableStateOf(false) }

    themedTooltip(text = node.fullPath) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(treeRowBackground(isSelected), rowShape)
                    .onClick(matcher = PointerMatcher.mouse(PointerButton.Primary), onClick = onToggle)
                    .onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary), onClick = { isContextMenuVisible = true })
                    .padding(start = indentation(level), top = Spacing.extraSmall, bottom = Spacing.extraSmall, end = Spacing.extraSmall)
                    .pointerHoverIcon(PointerIcon.Hand),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(if (isExpanded) "rag.tree.collapse" else "rag.tree.expand"),
                    tint = AppColors.secondaryIconColor(),
                    modifier = Modifier.size(16.dp),
                )
                Icon(
                    imageVector = if (isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                    contentDescription = null,
                    tint = AppColors.secondaryIconColor(),
                    modifier = Modifier.size(18.dp),
                )
                Text(text = node.displayName, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (level == 0 && onWatchToggle != null) {
                    watchCheckbox(node.source, onWatchToggle)
                }
            }
            folderContextMenu(node = node, expanded = isContextMenuVisible, onDismiss = { isContextMenuVisible = false }, onRemove = onRemove)
        }
    }
}

/** The "watch for changes" checkbox of a top level folder. */
@Composable
private fun watchCheckbox(source: LocalFoldersKnowledgeSourceConfig, onWatchToggle: (LocalFoldersKnowledgeSourceConfig, Boolean) -> Unit) {
    themedTooltip(text = stringResource("projects.sources.watch.tooltip")) {
        Checkbox(
            checked = source.shouldWatchForChanges,
            onCheckedChange = { checked -> onWatchToggle(source, checked) },
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        )
    }
}

@Composable
private fun folderContextMenu(node: FolderTreeNode, expanded: Boolean, onDismiss: () -> Unit, onRemove: (KnowledgeSourceConfig) -> Unit) {
    AppComponents.dropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        contextMenuItem("rag.tree.folder.open", Icons.Default.FolderOpen, onDismiss) { openInFileBrowser(node.path) }
        contextMenuItem("rag.tree.folder.copy.path", Icons.Default.ContentCopy, onDismiss) { copyToClipboard(node.path) }
        contextMenuItem("rag.tree.remove", Icons.Default.Remove, onDismiss) { onRemove(node.source) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun fileNodeItem(
    node: FileTreeNode,
    level: Int,
    indexedPaths: Set<String>,
    selectedNode: TreeNode?,
    onNodeSelected: (TreeNode) -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    chatSelection: SnapshotStateSet<String>,
    onAddToChat: ((List<String>) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var isContextMenuVisible by remember { mutableStateOf(false) }
    val isInChatSelection = node.path in chatSelection

    themedTooltip(text = node.fullPath) {
        Box {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(treeRowBackground(isSelected = selectedNode == node, isInChatSelection = isInChatSelection), rowShape)
                    .onClick(matcher = PointerMatcher.mouse(PointerButton.Primary), onClick = { onNodeSelected(node) }, onDoubleClick = { openInFileBrowser(node.path) })
                    .onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary), onClick = { isContextMenuVisible = true })
                    .padding(start = indentation(level, extra = 16), top = Spacing.extraSmall, bottom = Spacing.extraSmall, end = Spacing.extraSmall)
                    .pointerHoverIcon(PointerIcon.Hand),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(imageVector = Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, tint = AppColors.secondaryIconColor(), modifier = Modifier.size(18.dp))
                Text(text = node.displayName, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                indexStatusBadge(isIndexed = isPathIndexed(node.path, indexedPaths))
                if (onAddToChat != null) {
                    chatSelectionToggle(isInChatSelection, onAdd = { chatSelection.add(node.path) }, onRemove = { chatSelection.remove(node.path) })
                }
            }
            fileContextMenu(
                node = node,
                expanded = isContextMenuVisible,
                onDismiss = { isContextMenuVisible = false },
                chatSelection = chatSelection.takeIf { onAddToChat != null },
                onNodeSelected = onNodeSelected,
                onRemove = onRemove,
            )
        }
    }
}

/** The file context menu; the chat entry is only offered when a [chatSelection] is given. */
@Composable
private fun fileContextMenu(
    node: FileTreeNode,
    expanded: Boolean,
    onDismiss: () -> Unit,
    chatSelection: SnapshotStateSet<String>?,
    onNodeSelected: (TreeNode) -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
) {
    AppComponents.dropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (chatSelection != null) {
            chatSelectionMenuItem(path = node.path, chatSelection = chatSelection, onDone = onDismiss)
            HorizontalDivider()
        }
        contextMenuItem("rag.tree.file.preview", Icons.AutoMirrored.Filled.InsertDriveFile, onDismiss) { onNodeSelected(node) }
        contextMenuItem("rag.tree.file.open", Icons.AutoMirrored.Filled.InsertDriveFile, onDismiss) { openInFileBrowser(node.path) }
        contextMenuItem("rag.tree.file.open.folder", Icons.Default.Folder, onDismiss) { openContainingFolder(node.path) }
        contextMenuItem("rag.tree.file.copy.path", Icons.Default.ContentCopy, onDismiss) { copyToClipboard(node.path) }
        contextMenuItem("rag.tree.remove", Icons.Default.Remove, onDismiss) { onRemove(node.source) }
    }
}

@Composable
private fun chatSelectionMenuItem(path: String, chatSelection: SnapshotStateSet<String>, onDone: () -> Unit) {
    if (path in chatSelection) {
        contextMenuItem("rag.tree.chat.deselect", Icons.Default.CheckCircle, onDone) { chatSelection.remove(path) }
    } else {
        contextMenuItem("rag.tree.chat.select", Icons.Default.AddCircleOutline, onDone) { chatSelection.add(path) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun urlNodeItem(
    node: UrlTreeNode,
    level: Int,
    selectedNode: TreeNode?,
    onNodeSelected: (TreeNode) -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isContextMenuVisible by remember { mutableStateOf(false) }

    themedTooltip(text = node.fullPath) {
        Box {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(treeRowBackground(selectedNode == node), rowShape)
                    .onClick(matcher = PointerMatcher.mouse(PointerButton.Primary), onClick = { onNodeSelected(node) }, onDoubleClick = { openInBrowser(node.url) })
                    .onClick(matcher = PointerMatcher.mouse(PointerButton.Secondary), onClick = { isContextMenuVisible = true })
                    .padding(start = indentation(level), top = Spacing.extraSmall, bottom = Spacing.extraSmall, end = Spacing.extraSmall)
                    .pointerHoverIcon(PointerIcon.Hand),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(imageVector = Icons.Default.Language, contentDescription = null, tint = AppColors.secondaryIconColor(), modifier = Modifier.size(18.dp))
                Text(text = node.displayName, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            urlContextMenu(node = node, expanded = isContextMenuVisible, onDismiss = { isContextMenuVisible = false }, onRemove = onRemove)
        }
    }
}

@Composable
private fun urlContextMenu(node: UrlTreeNode, expanded: Boolean, onDismiss: () -> Unit, onRemove: (KnowledgeSourceConfig) -> Unit) {
    AppComponents.dropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        contextMenuItem("rag.tree.url.open", Icons.Default.Language, onDismiss) { openInBrowser(node.url) }
        contextMenuItem("rag.tree.url.copy", Icons.Default.ContentCopy, onDismiss) { copyToClipboard(node.url) }
        contextMenuItem("rag.tree.remove", Icons.Default.Remove, onDismiss) { onRemove(node.source) }
    }
}
