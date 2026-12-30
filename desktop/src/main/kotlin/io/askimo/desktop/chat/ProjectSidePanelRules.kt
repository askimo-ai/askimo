/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.chat

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.desktop.knowledgesource.FileTreeNode
import io.askimo.desktop.knowledgesource.TreeNode
import java.io.File

internal val COLLAPSED_PANEL_WIDTH = 56.dp
internal val MIN_PANEL_WIDTH = 250.dp
internal val MAX_PANEL_WIDTH = 600.dp

internal const val MIN_VIEWER_RATIO = 0.20f
internal const val MAX_VIEWER_RATIO = 0.80f

/** A pane is never squeezed below this height, even when the panel is very short. */
internal const val MIN_PANE_HEIGHT_PX = 60f

/** The indexing states that mean a run is under way, which the header shows as a spinner. */
private val ACTIVE_INDEXING_STATUSES = setOf("inprogress", "started", "queued")

/** What the status tooltip says: a message key and, for a known progress, the percentage that fills it in. */
internal data class RagStatusMessage(val key: String, val percentage: Int? = null)

internal enum class RagStatusTint { READY, FAILED, NEUTRAL }

internal fun ragStatusMessage(status: String?, percentage: Int?): RagStatusMessage = when (status) {
    "started" -> RagStatusMessage("rag.status.started")

    "inprogress" -> if (percentage != null) {
        RagStatusMessage("rag.status.inprogress", percentage)
    } else {
        RagStatusMessage("rag.status.inprogress.unknown")
    }

    "queued" -> RagStatusMessage("rag.status.queued")

    "completed" -> RagStatusMessage("rag.status.ready")

    "failed" -> RagStatusMessage("rag.status.failed")

    else -> RagStatusMessage("rag.status.not.indexed")
}

internal fun ragStatusTint(status: String?): RagStatusTint = when (status) {
    "completed" -> RagStatusTint.READY
    "failed" -> RagStatusTint.FAILED
    else -> RagStatusTint.NEUTRAL
}

internal fun isRagIndexingActive(status: String?): Boolean = status in ACTIVE_INDEXING_STATUSES

/** A re-index asks first while a run is already reading or writing the index; a queued run is not disturbed. */
internal fun shouldConfirmReIndex(status: String?): Boolean = status == "started" || status == "inprogress"

/** The panel width after the drag handle moved by [dragX]; dragging left (negative) widens the panel. */
internal fun panelWidthAfterDrag(current: Dp, dragX: Dp): Dp = (current - dragX).coerceIn(MIN_PANEL_WIDTH, MAX_PANEL_WIDTH)

/** The share of the panel height given to the file viewer after the handle moved by [dragY]; dragging up grows it. */
internal fun viewerRatioAfterDrag(ratio: Float, dragY: Float, totalHeightPx: Float): Float = (ratio - dragY / totalHeightPx).coerceIn(MIN_VIEWER_RATIO, MAX_VIEWER_RATIO)

/** How the panel height is split between the source tree on top and the file viewer below, with the drag handle between. */
internal data class PaneHeights(val treePx: Float, val viewerPx: Float)

internal fun paneHeights(totalHeightPx: Float, handleHeightPx: Float, viewerRatio: Float): PaneHeights {
    val treePx = ((1f - viewerRatio) * (totalHeightPx - handleHeightPx)).coerceAtLeast(MIN_PANE_HEIGHT_PX)
    val viewerPx = (totalHeightPx - treePx - handleHeightPx).coerceAtLeast(MIN_PANE_HEIGHT_PX)
    return PaneHeights(treePx, viewerPx)
}

/** Picking the node that is already shown deselects it, which closes the viewer. */
internal fun selectionAfterPick(current: TreeNode?, picked: TreeNode?): TreeNode? = if (picked == current) null else picked

/** The viewer is cleared when the file it shows is the source that was removed. */
internal fun selectionAfterRemoval(current: TreeNode?, removed: KnowledgeSourceConfig): TreeNode? = if (current is FileTreeNode && current.path == removed.resourceIdentifier) null else current

/** The node a link to [filePath] opens in the viewer, or null when it is not a file that exists. */
internal fun previewNodeFor(filePath: String): FileTreeNode? {
    val file = File(filePath)
    return if (file.exists() && file.isFile) {
        FileTreeNode(path = filePath, source = LocalFilesKnowledgeSourceConfig(resourceIdentifier = filePath))
    } else {
        null
    }
}
