/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.chat

import androidx.compose.ui.unit.dp
import io.askimo.core.chat.domain.LocalFilesKnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.desktop.knowledgesource.FileTreeNode
import io.askimo.desktop.knowledgesource.FolderTreeNode
import io.askimo.desktop.knowledgesource.TreeNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class ProjectSidePanelRulesTest {

    @TempDir
    lateinit var tmp: Path

    private fun fileNode(path: String): TreeNode = FileTreeNode(path, LocalFilesKnowledgeSourceConfig(path))

    @Test
    fun `every indexing state has its own message and a percentage only while it is known`() {
        assertEquals(RagStatusMessage("rag.status.started"), ragStatusMessage("started", 40))
        assertEquals(RagStatusMessage("rag.status.inprogress", 40), ragStatusMessage("inprogress", 40))
        assertEquals(RagStatusMessage("rag.status.inprogress.unknown"), ragStatusMessage("inprogress", null))
        assertEquals(RagStatusMessage("rag.status.queued"), ragStatusMessage("queued", 40))
        assertEquals(RagStatusMessage("rag.status.ready"), ragStatusMessage("completed", 40))
        assertEquals(RagStatusMessage("rag.status.failed"), ragStatusMessage("failed", 40))
        assertEquals(RagStatusMessage("rag.status.not.indexed"), ragStatusMessage(null, 40))
        assertEquals(RagStatusMessage("rag.status.not.indexed"), ragStatusMessage("anything else", 40))
    }

    @Test
    fun `only the outcomes are tinted`() {
        assertEquals(RagStatusTint.READY, ragStatusTint("completed"))
        assertEquals(RagStatusTint.FAILED, ragStatusTint("failed"))
        assertEquals(RagStatusTint.NEUTRAL, ragStatusTint(null))
        assertEquals(RagStatusTint.NEUTRAL, ragStatusTint("queued"))
    }

    @Test
    fun `started, running and queued runs are active`() {
        listOf("started", "inprogress", "queued").forEach { assertTrue(isRagIndexingActive(it), it) }
        listOf(null, "completed", "failed", "idle").forEach { assertFalse(isRagIndexingActive(it), it.toString()) }
    }

    @Test
    fun `a re-index asks first only while a run reads or writes the index`() {
        assertTrue(shouldConfirmReIndex("started"))
        assertTrue(shouldConfirmReIndex("inprogress"))
        listOf(null, "queued", "completed", "failed").forEach { assertFalse(shouldConfirmReIndex(it), it.toString()) }
    }

    @Test
    fun `dragging left widens the panel and dragging right narrows it`() {
        assertEquals(420.dp, panelWidthAfterDrag(400.dp, (-20).dp))
        assertEquals(380.dp, panelWidthAfterDrag(400.dp, 20.dp))
    }

    @Test
    fun `the panel width stays between 250 and 600`() {
        assertEquals(MIN_PANEL_WIDTH, panelWidthAfterDrag(260.dp, 100.dp))
        assertEquals(250.dp, MIN_PANEL_WIDTH)
        assertEquals(MAX_PANEL_WIDTH, panelWidthAfterDrag(590.dp, (-100).dp))
        assertEquals(600.dp, MAX_PANEL_WIDTH)
        assertEquals(250.dp, panelWidthAfterDrag(250.dp, 0.dp))
        assertEquals(600.dp, panelWidthAfterDrag(600.dp, 0.dp))
    }

    @Test
    fun `dragging up grows the viewer share and dragging down shrinks it`() {
        assertEquals(0.6f, viewerRatioAfterDrag(0.5f, -100f, 1000f), 0.0001f)
        assertEquals(0.4f, viewerRatioAfterDrag(0.5f, 100f, 1000f), 0.0001f)
    }

    @Test
    fun `the viewer share stays between 20 and 80 percent`() {
        assertEquals(MIN_VIEWER_RATIO, viewerRatioAfterDrag(0.25f, 500f, 1000f))
        assertEquals(0.2f, MIN_VIEWER_RATIO)
        assertEquals(MAX_VIEWER_RATIO, viewerRatioAfterDrag(0.75f, -500f, 1000f))
        assertEquals(0.8f, MAX_VIEWER_RATIO)
    }

    @Test
    fun `the viewer share splits the height around the handle`() {
        val heights = paneHeights(totalHeightPx = 706f, handleHeightPx = 6f, viewerRatio = 0.5f)

        assertEquals(350f, heights.treePx, 0.001f)
        assertEquals(350f, heights.viewerPx, 0.001f)
    }

    @Test
    fun `a larger viewer share gives the viewer more of the height`() {
        val heights = paneHeights(totalHeightPx = 1006f, handleHeightPx = 6f, viewerRatio = 0.8f)

        assertEquals(200f, heights.treePx, 0.001f)
        assertEquals(800f, heights.viewerPx, 0.001f)
    }

    @Test
    fun `a pane is never squeezed below 60 px`() {
        val squeezed = paneHeights(totalHeightPx = 100f, handleHeightPx = 6f, viewerRatio = 0.8f)

        assertEquals(MIN_PANE_HEIGHT_PX, squeezed.treePx, 0.001f)
        assertEquals(60f, MIN_PANE_HEIGHT_PX, 0.001f)
        assertEquals(MIN_PANE_HEIGHT_PX, squeezed.viewerPx, 0.001f)
    }

    @Test
    fun `picking another node selects it and picking the same node again deselects it`() {
        val first = fileNode("/a/one.txt")
        val second = fileNode("/a/two.txt")

        assertEquals(first, selectionAfterPick(null, first))
        assertEquals(second, selectionAfterPick(first, second))
        assertNull(selectionAfterPick(first, first))
        assertNull(selectionAfterPick(first, null))
        assertNull(selectionAfterPick(null, null))
    }

    @Test
    fun `removing the source of the shown file clears the viewer`() {
        val shown = fileNode("/a/one.txt")

        assertNull(selectionAfterRemoval(shown, LocalFilesKnowledgeSourceConfig("/a/one.txt")))
    }

    @Test
    fun `removing any other source keeps the shown file`() {
        val shown = fileNode("/a/one.txt")

        assertEquals(shown, selectionAfterRemoval(shown, LocalFilesKnowledgeSourceConfig("/a/two.txt")))
        assertEquals(shown, selectionAfterRemoval(shown, UrlKnowledgeSourceConfig("https://example.com")))
        assertNull(selectionAfterRemoval(null, LocalFilesKnowledgeSourceConfig("/a/one.txt")))
    }

    @Test
    fun `removing the folder source of the shown folder keeps the selection`() {
        val folder = FolderTreeNode("/a", LocalFoldersKnowledgeSourceConfig("/a"))

        assertEquals(folder, selectionAfterRemoval(folder, LocalFoldersKnowledgeSourceConfig("/a")))
    }

    @Test
    fun `a link to an existing file opens it in the viewer`() {
        val file = File(tmp.toFile(), "notes.txt").apply { writeText("n") }

        assertEquals(fileNode(file.absolutePath), previewNodeFor(file.absolutePath))
    }

    @Test
    fun `a link to a missing path or a folder opens nothing`() {
        assertNull(previewNodeFor(File(tmp.toFile(), "gone.txt").absolutePath))
        assertNull(previewNodeFor(tmp.toFile().absolutePath))
    }
}
