/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.FilePreviewRequestEvent
import io.askimo.desktop.knowledgesource.FileTreeNode
import io.askimo.desktop.knowledgesource.TreeNode
import io.askimo.desktop.knowledgesource.ragSourcesTree
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.filePreviewPane
import kotlinx.coroutines.flow.filterIsInstance
import java.awt.Cursor

private val VIEWER_HANDLE_HEIGHT = 6.dp

/** The reference material tab: the source tree on top, the viewer of the selected file below, and a handle that resizes them. */
@Composable
internal fun ragSourcesTabContent(
    project: Project?,
    indexedPaths: Set<String>,
    onAddMaterial: () -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    onAddToChat: (List<String>) -> Unit,
) {
    var selectedNode by remember { mutableStateOf<TreeNode?>(null) }
    var viewerHeightRatio by remember { mutableStateOf(ApplicationPreferences.getFileViewerHeightRatio()) }

    filePreviewRequests { selectedNode = it }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val totalHeightPx = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        val heights = paneHeights(totalHeightPx, with(density) { VIEWER_HANDLE_HEIGHT.toPx() }, viewerHeightRatio)

        Column(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.height(with(density) { heights.treePx.toDp() }).fillMaxWidth()) {
                knowledgeSourcesArea(
                    project = project,
                    indexedPaths = indexedPaths,
                    selectedNode = selectedNode,
                    onNodeSelected = { node -> selectedNode = selectionAfterPick(selectedNode, node) },
                    onAddMaterial = onAddMaterial,
                    onRemove = { source ->
                        selectedNode = selectionAfterRemoval(selectedNode, source)
                        onRemove(source)
                    },
                    onAddToChat = onAddToChat,
                )
            }
            viewerResizeHandle(
                onDragBy = { dragY -> viewerHeightRatio = viewerRatioAfterDrag(viewerHeightRatio, dragY, totalHeightPx) },
                onDragEnd = { ApplicationPreferences.setFileViewerHeightRatio(viewerHeightRatio) },
            )
            fileViewer(selectedNode = selectedNode, height = with(density) { heights.viewerPx.toDp() }, onClose = { selectedNode = null })
        }
    }
}

/**
 * Opens a file in the viewer when a `file://` link in a chat message is clicked while a project is
 * open, instead of handing it to the OS file browser.
 */
@Composable
private fun filePreviewRequests(onPreview: (FileTreeNode) -> Unit) {
    val currentOnPreview by rememberUpdatedState(onPreview)
    LaunchedEffect(Unit) {
        EventBus.internalEvents
            .filterIsInstance<FilePreviewRequestEvent>()
            .collect { event -> previewNodeFor(event.filePath)?.let(currentOnPreview) }
    }
}

/** The source tree, or the invitation to add material while the project has none. */
@Composable
private fun ColumnScope.knowledgeSourcesArea(
    project: Project?,
    indexedPaths: Set<String>,
    selectedNode: TreeNode?,
    onNodeSelected: (TreeNode?) -> Unit,
    onAddMaterial: () -> Unit,
    onRemove: (KnowledgeSourceConfig) -> Unit,
    onAddToChat: (List<String>) -> Unit,
) {
    if (project == null || project.knowledgeSources.isEmpty()) {
        ragSourcesEmptyState(project = project, onAddMaterial = onAddMaterial)
    } else {
        ragSourcesTree(
            sources = project.knowledgeSources,
            indexedPaths = indexedPaths,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            selectedNode = selectedNode,
            onNodeSelected = onNodeSelected,
            onRemove = onRemove,
            onAddToChat = onAddToChat,
        )
    }
}

/** The bar between tree and viewer; dragging it reports the vertical movement in pixels through [onDragBy]. */
@Composable
private fun viewerResizeHandle(onDragBy: (Float) -> Unit, onDragEnd: () -> Unit) {
    val currentOnDragBy by rememberUpdatedState(onDragBy)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)

    Box(
        modifier = Modifier
            .fillMaxWidth().height(VIEWER_HANDLE_HEIGHT)
            .background(MaterialTheme.colorScheme.outlineVariant)
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDragBy(dragAmount.y)
                    },
                    onDragEnd = { currentOnDragEnd() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.micro)) {
            repeat(3) {
                Box(modifier = Modifier.size(3.dp).background(AppColors.tertiaryIconColor(), CircleShape))
            }
        }
    }
}

/** The selected file's preview, or a prompt to select one. */
@Composable
private fun fileViewer(selectedNode: TreeNode?, height: Dp, onClose: () -> Unit) {
    val viewedFile = selectedNode as? FileTreeNode
    if (viewedFile != null) {
        filePreviewPane(
            path = viewedFile.path,
            displayName = viewedFile.displayName,
            onClose = onClose,
            modifier = Modifier.height(height).fillMaxWidth(),
        )
    } else {
        Box(
            modifier = Modifier
                .height(height)
                .fillMaxWidth()
                .background(AppColors.surfaceColor(AppColors.Elevation.RECESSED)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(28.dp), tint = AppColors.tertiaryIconColor())
                Text(text = stringResource("file.viewer.select.prompt"), style = AppTextStyles.caption, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = Spacing.large))
            }
        }
    }
}

@Composable
private fun ragSourcesEmptyState(project: Project?, onAddMaterial: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.large)) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(64.dp), tint = AppColors.tertiaryIconColor())
            Text(text = stringResource("rag.empty.title"), style = AppTextStyles.sectionTitle)
            Text(text = stringResource("rag.empty.description"), style = AppTextStyles.caption, textAlign = TextAlign.Center)
            Button(
                onClick = { if (project != null) onAddMaterial() },
                enabled = project != null,
                colors = ButtonDefaults.buttonColors(disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(Spacing.small))
                Text(stringResource("rag.empty.button.add"))
            }
        }
    }
}
