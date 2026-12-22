/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.terminal.freezeTerminalWhileShown
import java.io.File
import java.nio.file.Files

private const val BREADCRUMB_ELLIPSIS = "…"
private const val ELLIPSIS_POPUP_ANCHOR = -1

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

private class AgentBreadcrumbOverflow {
    var firstVisibleIndex = 0
}

private data class AgentBreadcrumbPopup(
    val anchor: Int,
    val folder: File,
)

@Composable
internal fun agentWorkspaceBreadcrumb(
    workspaceRoot: File,
    activePath: String?,
    onOpenFile: (File) -> Unit,
    onRevealFile: () -> Unit,
) {
    if (activePath == null) return

    val segments = remember(workspaceRoot, activePath) {
        agentWorkspaceBreadcrumbSegments(workspaceRoot, activePath)
    }
    if (segments.isEmpty()) return

    val overflow = remember { AgentBreadcrumbOverflow() }
    var popup by remember(segments) { mutableStateOf<AgentBreadcrumbPopup?>(null) }
    val openFile: (File) -> Unit = { file ->
        popup = null
        onOpenFile(file)
    }

    agentBreadcrumbLayout(overflow) {
        segments.forEachIndexed { index, segment ->
            agentBreadcrumbItem(
                label = segment.name,
                showSeparator = index > 0,
                isFile = segment.isFile,
                tooltip = if (segment.isFile) activePath else "",
                icon = {
                    if (segment.isFile) {
                        fileTypeIcon(fileName = segment.name, size = 14.dp)
                    } else {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = AppColors.secondaryIconColor(),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                },
                onClick = {
                    if (segment.isFile) {
                        popup = null
                        onRevealFile()
                    } else {
                        popup = AgentBreadcrumbPopup(anchor = index, folder = segment.file)
                    }
                },
                popup = {
                    popup?.takeIf { it.anchor == index }?.let { current ->
                        agentBreadcrumbFolderPopup(
                            initialFolder = current.folder,
                            activePath = activePath,
                            onOpenFile = openFile,
                            onDismiss = { popup = null },
                        )
                    }
                },
            )
        }

        agentBreadcrumbItem(
            label = BREADCRUMB_ELLIPSIS,
            showSeparator = false,
            isFile = false,
            tooltip = "",
            icon = null,
            onClick = {
                val hiddenFolder = segments.getOrNull(overflow.firstVisibleIndex - 1)
                if (hiddenFolder != null) {
                    popup = AgentBreadcrumbPopup(anchor = ELLIPSIS_POPUP_ANCHOR, folder = hiddenFolder.file)
                }
            },
            popup = {
                popup?.takeIf { it.anchor == ELLIPSIS_POPUP_ANCHOR }?.let { current ->
                    agentBreadcrumbFolderPopup(
                        initialFolder = current.folder,
                        activePath = activePath,
                        onOpenFile = openFile,
                        onDismiss = { popup = null },
                    )
                }
            },
        )
    }
}

/**
 * Lays out the segment items followed by a trailing ellipsis item. When the segments don't fit,
 * leading segments are dropped and the ellipsis is shown in their place; the last segment is
 * always kept and truncated if it still doesn't fit.
 */
@Composable
private fun agentBreadcrumbLayout(
    overflow: AgentBreadcrumbOverflow,
    content: @Composable () -> Unit,
) {
    Layout(content = content) { measurables, constraints ->
        val segmentMeasurables = measurables.dropLast(1)
        val ellipsisMeasurable = measurables.last()
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val segmentWidths = segmentMeasurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }
        val firstVisible = agentBreadcrumbFirstVisibleIndex(
            segmentWidths = segmentWidths,
            ellipsisWidth = ellipsisMeasurable.maxIntrinsicWidth(constraints.maxHeight),
            maxWidth = maxWidth,
        )
        overflow.firstVisibleIndex = firstVisible

        val itemConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        var remaining = maxWidth
        fun constraintsForRemaining() = if (constraints.hasBoundedWidth) {
            itemConstraints.copy(maxWidth = remaining.coerceAtLeast(0))
        } else {
            itemConstraints.copy(maxWidth = Constraints.Infinity)
        }
        val placeables = buildList<Placeable> {
            if (firstVisible > 0) {
                val ellipsis = ellipsisMeasurable.measure(constraintsForRemaining())
                remaining -= ellipsis.width
                add(ellipsis)
            }
            for (index in firstVisible..segmentMeasurables.lastIndex) {
                val placeable = segmentMeasurables[index].measure(constraintsForRemaining())
                remaining -= placeable.width
                add(placeable)
            }
        }

        val width = placeables.sumOf { it.width }.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = (placeables.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var x = 0
            placeables.forEach { placeable ->
                placeable.place(x, (height - placeable.height) / 2)
                x += placeable.width
            }
        }
    }
}

@Composable
private fun agentBreadcrumbItem(
    label: String,
    showSeparator: Boolean,
    isFile: Boolean,
    tooltip: String,
    icon: (@Composable () -> Unit)?,
    onClick: () -> Unit,
    popup: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showSeparator) {
            Text(
                text = "›",
                modifier = Modifier.padding(horizontal = Spacing.extraSmall),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Box {
            themedTooltip(text = tooltip) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onClick)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = Spacing.micro),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icon?.invoke()
                    Text(
                        text = label,
                        style = AppTextStyles.caption,
                        color = if (isFile) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            popup()
        }
    }
}

private object AgentBreadcrumbPopupPositionProvider : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val above = anchorBounds.top - popupContentSize.height
        val y = if (above >= 0) above else anchorBounds.bottom
        return IntOffset(x, y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

@Composable
private fun agentBreadcrumbFolderPopup(
    initialFolder: File,
    activePath: String,
    onOpenFile: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    var folder by remember(initialFolder) { mutableStateOf(initialFolder) }
    val activeFile = remember(activePath) { File(activePath).absoluteFile.normalize().toPath() }
    // The popup opens upward from the footer, over the terminal panel.
    freezeTerminalWhileShown()

    AppComponents.anchoredPopup(
        positionProvider = AgentBreadcrumbPopupPositionProvider,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(300.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.FolderOpen,
                contentDescription = null,
                tint = AppColors.secondaryIconColor(),
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = folder.name.ifEmpty { folder.path },
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(color = AppColors.codeBlockBorderColor())

        key(folder) {
            val entries = remember { agentBreadcrumbFolderEntries(folder) }
            val activeIndex = remember(entries, activeFile) {
                entries.indexOfFirst { activeFile.startsWith(it.file.toPath()) }
            }
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (activeIndex - 3).coerceAtLeast(0))

            Box(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = Spacing.extraSmall,
                        top = Spacing.extraSmall,
                        end = 10.dp,
                        bottom = Spacing.extraSmall,
                    ),
                ) {
                    itemsIndexed(entries, key = { _, entry -> entry.file.path }) { index, entry ->
                        agentBreadcrumbEntryRow(
                            entry = entry,
                            isActive = index == activeIndex,
                            onClick = {
                                if (entry.isDirectory) folder = entry.file else onOpenFile(entry.file)
                            },
                        )
                    }
                }
                Box(modifier = Modifier.matchParentSize()) {
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
                        style = AppComponents.scrollbarStyle(),
                    )
                }
            }
        }
    }
}

@Composable
private fun agentBreadcrumbEntryRow(
    entry: AgentBreadcrumbEntry,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val contentColor = if (isActive) {
        AppColors.contentColorFor(AppColors.Elevation.SELECTED)
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(if (isActive) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (entry.isDirectory) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = AppColors.secondaryIconColor(),
                modifier = Modifier.size(16.dp),
            )
        } else {
            fileTypeIcon(fileName = entry.file.name, size = 16.dp)
        }
        Text(
            text = entry.file.name,
            modifier = Modifier.weight(1f),
            style = AppTextStyles.body,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.isDirectory) {
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = AppColors.secondaryIconColor(),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
