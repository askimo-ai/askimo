/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.ui.text.input.TextFieldValue
import io.askimo.core.agent.service.WorkspaceWatcher
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

private class RecordingVcs : WorkspaceVcsStatusProvider by NoOpWorkspaceVcsStatusProvider {
    var invalidations = 0
    val stale = mutableListOf<Collection<Path>>()

    override fun invalidateVisible() {
        invalidations++
    }

    override fun markStale(paths: Collection<Path>) {
        stale += paths
    }
}

class WorkspaceFilesStateTest {
    @TempDir
    lateinit var root: File

    private val watchers = mutableListOf<WorkspaceWatcher>()
    private val vcs = RecordingVcs()

    @AfterEach
    fun closeWatchers() {
        watchers.forEach { it.close() }
    }

    private fun newState(workDir: File = root): WorkspaceFilesState {
        val watcher = WorkspaceWatcher(workDir).also { watchers += it }
        return WorkspaceFilesState(workDir, watcher) { vcs }
    }

    private fun file(vararg parts: String, text: String = "x"): File = File(root, parts.joinToString(File.separator)).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    private fun folder(vararg parts: String): File = File(root, parts.joinToString(File.separator)).apply { mkdirs() }

    private fun WorkspaceFilesState.tree(): List<WorkspaceRenderItem> = buildWorkspaceTree(rootNode, rootChildren, expandedPaths)

    private fun nodeOf(file: File): WorkspaceNode = if (file.isDirectory) WorkspaceFolderNode(file) else WorkspaceFileNode(file)

    // ── Loading ──────────────────────────────────────────────────────────────

    @Test
    fun `a new state is loading and shows an expanded workspace folder`() {
        val state = newState()

        assertTrue(state.isLoading)
        assertTrue(state.rootChildren.isEmpty())
        assertEquals(true, state.expandedPaths[root.absolutePath])
        assertEquals(0, state.selectedCount)
    }

    @Test
    fun `reload lists folders before files and stops loading`() {
        file("b.txt")
        folder("zdir")
        file("A.txt")
        val state = newState()

        runBlocking { state.reload() }

        assertFalse(state.isLoading)
        assertEquals(listOf("zdir", "A.txt", "b.txt"), state.rootChildren.map { it.displayName })
    }

    @Test
    fun `reconcile forgets selections whose files no longer exist and keeps the others`() {
        val kept = file("kept.txt")
        val gone = file("gone.txt")
        val state = newState()
        state.selectNode(nodeOf(gone), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)
        state.selectNode(nodeOf(kept), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)
        state.selectNode(nodeOf(gone), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)
        assertEquals(gone.absolutePath, state.lastSelectedPath)
        gone.delete()

        runBlocking { state.reconcileSelection() }

        assertEquals(setOf(kept.absolutePath), state.selectedPaths.keys.toSet())
        assertNull(state.lastSelectedPath)
        assertNull(state.selectedFile)
        assertNull(state.selectedRowPath)
    }

    @Test
    fun `reconcile keeps a selected file that still exists`() {
        val kept = file("kept.txt")
        val state = newState()
        state.selectNode(nodeOf(kept), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)

        runBlocking { state.reconcileSelection() }

        assertEquals(kept, state.selectedFile)
        assertEquals(kept.absolutePath, state.selectedRowPath)
    }

    @Test
    fun `a refresh invalidates the visible git status and asks for a reload`() {
        val state = newState()

        state.refresh()

        assertEquals(1, vcs.invalidations)
        assertEquals(1, state.reloadCount)
    }

    @Test
    fun `changed files mark the git status stale and ask for a reload`() {
        val state = newState()
        val changed = setOf(root.toPath().resolve("a.txt"))

        state.onFilesChanged(changed)

        assertEquals(listOf<Collection<Path>>(changed), vcs.stale)
        assertEquals(1, state.reloadCount)
    }

    // ── Expansion ────────────────────────────────────────────────────────────

    @Test
    fun `toggling a folder expands and collapses it`() {
        val dir = folder("src")
        val state = newState()

        state.toggleExpand(dir.absolutePath)
        assertEquals(true, state.expandedPaths[dir.absolutePath])

        state.toggleExpand(dir.absolutePath)
        assertEquals(false, state.expandedPaths[dir.absolutePath])
    }

    @Test
    fun `an expanded folder lists its children in the tree`() {
        val dir = folder("src")
        file("src", "Main.kt")
        file("top.txt")
        val state = newState()
        runBlocking { state.reload() }

        assertEquals(listOf("src", "top.txt"), state.tree().drop(1).map { it.node.displayName })

        state.toggleExpand(dir.absolutePath)

        assertEquals(listOf("src", "Main.kt", "top.txt"), state.tree().drop(1).map { it.node.displayName })
    }

    // ── Selection ────────────────────────────────────────────────────────────

    @Test
    fun `a single click on a file previews it when there is no editor`() {
        val a = file("a.txt")
        val state = newState()

        state.selectNode(nodeOf(a), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)

        assertEquals(a, state.selectedFile)
        assertEquals(a.absolutePath, state.selectedRowPath)
    }

    @Test
    fun `a single click on a file opens it in the editor instead of previewing it`() {
        val a = file("a.txt")
        val state = newState()
        val opened = mutableListOf<File>()

        state.selectNode(nodeOf(a), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = { opened += it })

        assertEquals(listOf(a), opened)
        assertNull(state.selectedFile)
        assertEquals(a.absolutePath, state.selectedRowPath)
    }

    @Test
    fun `a single click on a folder selects its row without a preview`() {
        val dir = folder("src")
        val state = newState()

        state.selectNode(nodeOf(dir), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)

        assertNull(state.selectedFile)
        assertEquals(dir.absolutePath, state.selectedRowPath)
    }

    @Test
    fun `toggle clicks build a multi-selection that never includes the workspace folder`() {
        val a = file("a.txt")
        val b = file("b.txt")
        val state = newState()
        runBlocking { state.reload() }

        state.selectNode(nodeOf(a), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)
        state.selectNode(nodeOf(b), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)
        assertEquals(2, state.selectedCount)

        state.selectNode(state.rootNode, WorkspaceClickKind.RANGE, state.tree(), onOpenFile = null)
        assertEquals(setOf(a.absolutePath, b.absolutePath), state.selectedPaths.filterValues { it }.keys)
    }

    @Test
    fun `pressing a row selects it and drops the multi-selection`() {
        val a = file("a.txt")
        val b = file("b.txt")
        val state = newState()
        state.selectNode(nodeOf(a), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)

        state.pressNode(nodeOf(b))

        assertEquals(b.absolutePath, state.selectedRowPath)
        assertEquals(0, state.selectedCount)
    }

    @Test
    fun `clearing the selection forgets the anchor of a range`() {
        val a = file("a.txt")
        val state = newState()
        state.selectNode(nodeOf(a), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)

        state.clearSelection()

        assertEquals(0, state.selectedCount)
        assertNull(state.lastSelectedPath)
    }

    @Test
    fun `closing the preview clears the previewed file`() {
        val a = file("a.txt")
        val state = newState()
        state.selectNode(nodeOf(a), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)

        state.closePreview()

        assertNull(state.selectedFile)
    }

    @Test
    fun `the pressed row is the only highlight even when the editor has another file open`() {
        val a = file("a.txt")
        val b = file("b.txt")
        val state = newState()
        state.pressNode(nodeOf(a))

        assertTrue(state.isRowSelected(nodeOf(a), openFilePath = b.absolutePath))
        assertFalse(state.isRowSelected(nodeOf(b), openFilePath = b.absolutePath))
    }

    @Test
    fun `without a pressed row the editor's open file is highlighted, whatever the spelling of its path`() {
        val a = file("a.txt")
        val b = file("b.txt")
        val state = newState()

        assertTrue(state.isRowSelected(nodeOf(a), openFilePath = File(root, "./a.txt").path))
        assertFalse(state.isRowSelected(nodeOf(b), openFilePath = File(root, "./a.txt").path))
    }

    @Test
    fun `without an open file the previewed file is highlighted, and folders never are`() {
        val a = file("a.txt")
        val dir = folder("src")
        val state = newState()
        state.selectNode(nodeOf(a), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)
        state.selectedRowPath = null

        assertTrue(state.isRowSelected(nodeOf(a), openFilePath = null))
        assertFalse(state.isRowSelected(nodeOf(dir), openFilePath = dir.absolutePath))
    }

    // ── Rename ───────────────────────────────────────────────────────────────

    @Test
    fun `starting a rename shows the current name in the field`() {
        val a = file("a.txt")
        val state = newState()

        state.startRename(nodeOf(a))

        assertEquals(a.absolutePath, state.renamingPath)
        assertEquals("a.txt", state.renameText)
    }

    @Test
    fun `renaming the previewed file keeps it previewed and highlighted under its new name`() {
        val a = file("a.txt")
        val state = newState()
        val node = nodeOf(a)
        state.selectNode(node, WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)
        val renames = mutableListOf<Pair<File, File>>()
        state.startRename(node)
        state.renameText = "  b.txt "

        state.confirmRename(node) { old, new -> renames += old to new }

        val renamed = File(root, "b.txt")
        assertTrue(renamed.exists())
        assertFalse(a.exists())
        assertEquals(renamed, state.selectedFile)
        assertEquals(renamed.absolutePath, state.selectedRowPath)
        assertEquals(listOf(a to renamed), renames)
        assertNull(state.renamingPath)
        assertEquals(1, vcs.invalidations)
    }

    @Test
    fun `renaming another file leaves the preview and highlight alone`() {
        val a = file("a.txt")
        val b = file("b.txt")
        val state = newState()
        state.selectNode(nodeOf(a), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)
        state.startRename(nodeOf(b))
        state.renameText = "c.txt"

        state.confirmRename(nodeOf(b), onFileRenamed = null)

        assertEquals(a, state.selectedFile)
        assertEquals(a.absolutePath, state.selectedRowPath)
    }

    @Test
    fun `a blank or unchanged name renames nothing but still ends the edit and refreshes`() {
        val a = file("a.txt")
        val state = newState()
        val renames = mutableListOf<Pair<File, File>>()

        for (text in listOf("   ", "a.txt", " a.txt ")) {
            state.startRename(nodeOf(a))
            state.renameText = text
            state.confirmRename(nodeOf(a)) { old, new -> renames += old to new }
            assertNull(state.renamingPath)
        }

        assertTrue(a.exists())
        assertTrue(renames.isEmpty())
        assertEquals(3, vcs.invalidations)
    }

    @Test
    fun `cancelling a rename ends the edit without touching the file`() {
        val a = file("a.txt")
        val state = newState()
        state.startRename(nodeOf(a))
        state.renameText = "b.txt"

        state.cancelRename()

        assertNull(state.renamingPath)
        assertTrue(a.exists())
        assertEquals(0, vcs.invalidations)
    }

    // ── Delete ───────────────────────────────────────────────────────────────

    @Test
    fun `deleting a row outside the selection asks about that row only`() {
        val a = file("a.txt")
        val b = file("b.txt")
        val c = file("c.txt")
        val state = newState()
        runBlocking { state.reload() }
        state.selectNode(nodeOf(a), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)
        state.selectNode(nodeOf(b), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)

        state.requestDelete(nodeOf(c), state.tree())

        assertEquals(listOf(nodeOf(c)), state.deleteConfirmNodes)
    }

    @Test
    fun `deleting a row inside a multi-selection asks about the whole selection in tree order`() {
        val a = file("a.txt")
        val b = file("b.txt")
        file("c.txt")
        val state = newState()
        runBlocking { state.reload() }
        state.selectNode(nodeOf(b), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)
        state.selectNode(nodeOf(a), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)

        state.requestDelete(nodeOf(b), state.tree())

        assertEquals(listOf(nodeOf(a), nodeOf(b)), state.deleteConfirmNodes)
    }

    @Test
    fun `a single selected row is deleted on its own`() {
        val a = file("a.txt")
        val state = newState()
        state.selectNode(nodeOf(a), WorkspaceClickKind.TOGGLE, state.tree(), onOpenFile = null)

        state.requestDelete(nodeOf(a), state.tree())

        assertEquals(listOf(nodeOf(a)), state.deleteConfirmNodes)
    }

    @Test
    fun `the selection bar deletes the selected rows but never the workspace folder`() {
        val a = file("a.txt")
        file("b.txt")
        val state = newState()
        runBlocking { state.reload() }
        state.selectedPaths[state.rootPath] = true
        state.selectedPaths[a.absolutePath] = true

        state.requestDeleteSelection()

        assertEquals(listOf(nodeOf(a)), state.deleteConfirmNodes)
    }

    @Test
    fun `the selection bar has nothing to delete when only the workspace folder is selected`() {
        file("a.txt")
        val state = newState()
        runBlocking { state.reload() }
        state.selectedPaths[state.rootPath] = true

        state.requestDeleteSelection()

        assertNull(state.deleteConfirmNodes)
    }

    @Test
    fun `dismissing the confirmation forgets what was asked`() {
        val a = file("a.txt")
        val state = newState()
        state.requestDelete(nodeOf(a), state.tree())

        state.dismissDelete()

        assertNull(state.deleteConfirmNodes)
        assertTrue(a.exists())
    }

    @Test
    fun `deleting a folder drops a preview and highlight inside it and reports the folder`() {
        val dir = folder("src")
        val nested = file("src", "deep", "Main.kt")
        val state = newState()
        state.selectNode(nodeOf(nested), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)
        state.selectedPaths[dir.absolutePath] = true
        val deleted = mutableListOf<File>()

        state.deleteNodes(listOf(nodeOf(dir))) { deleted += it }

        assertFalse(dir.exists())
        assertNull(state.selectedFile)
        assertNull(state.selectedRowPath)
        assertEquals(0, state.selectedCount)
        assertEquals(listOf(dir), deleted)
        assertEquals(1, vcs.invalidations)
    }

    @Test
    fun `deleting a file keeps the preview of a sibling whose name only starts the same`() {
        val dir = folder("a")
        val sibling = file("ab", "x.txt")
        val state = newState()
        state.selectNode(nodeOf(sibling), WorkspaceClickKind.SINGLE, state.tree(), onOpenFile = null)

        state.deleteNodes(listOf(nodeOf(dir)), onFileDeleted = null)

        assertFalse(dir.exists())
        assertEquals(sibling, state.selectedFile)
        assertEquals(sibling.absolutePath, state.selectedRowPath)
    }

    @Test
    fun `the workspace folder cannot be deleted from the tree`() {
        val a = file("a.txt")
        val state = newState()
        val deleted = mutableListOf<File>()

        state.deleteNodes(listOf(state.rootNode)) { deleted += it }

        assertTrue(root.exists())
        assertTrue(a.exists())
        assertTrue(deleted.isEmpty())
    }

    // ── Create and duplicate ─────────────────────────────────────────────────

    @Test
    fun `requesting a new item starts with an empty name`() {
        val state = newState()
        state.newItemNameValue = TextFieldValue("left over")

        state.requestNewItem(root, isFolder = true)

        assertEquals(WorkspaceNewItemTarget(root, isFolder = true), state.newItemTarget)
        assertEquals("", state.newItemName)
    }

    @Test
    fun `submitting a new file creates it under the trimmed name and closes the dialog`() {
        val dir = folder("src")
        val state = newState()
        state.requestNewItem(dir, isFolder = false)
        state.newItemNameValue = TextFieldValue("  Main.kt ")

        state.submitNewItem(checkNotNull(state.newItemTarget))

        assertTrue(File(dir, "Main.kt").isFile)
        assertNull(state.newItemTarget)
        assertEquals("", state.newItemName)
        assertEquals(1, vcs.invalidations)
    }

    @Test
    fun `submitting a new folder creates a directory`() {
        val state = newState()
        state.requestNewItem(root, isFolder = true)
        state.newItemNameValue = TextFieldValue("docs")

        state.submitNewItem(checkNotNull(state.newItemTarget))

        assertTrue(File(root, "docs").isDirectory)
    }

    @Test
    fun `dismissing the new item dialog forgets the typed name`() {
        val state = newState()
        state.requestNewItem(root, isFolder = false)
        state.newItemNameValue = TextFieldValue("draft")

        state.dismissNewItem()

        assertNull(state.newItemTarget)
        assertEquals("", state.newItemName)
        assertEquals(0, vcs.invalidations)
    }

    @Test
    fun `duplicating a file copies it next to itself and refreshes`() {
        val a = file("a.txt", text = "hello")
        val state = newState()

        state.duplicate(a)

        assertEquals("hello", File(root, "a copy.txt").readText())
        assertEquals(1, vcs.invalidations)
    }

    // ── Reveal ───────────────────────────────────────────────────────────────

    @Test
    fun `a reveal waits for the tree to load`() {
        val target = file("src", "deep", "Main.kt")
        val state = newState()
        val targetPath = normalizedWorkspacePath(target.path)

        assertFalse(state.expandForReveal(requestKey = 1, target = targetPath))

        runBlocking { state.reload() }

        assertTrue(state.expandForReveal(requestKey = 1, target = targetPath))
    }

    @Test
    fun `a reveal expands every folder above the file and finds its row`() {
        val target = file("src", "deep", "Main.kt")
        file("zzz.txt")
        val state = newState()
        runBlocking { state.reload() }
        val targetPath = normalizedWorkspacePath(target.path)

        assertTrue(state.expandForReveal(requestKey = 1, target = targetPath))

        assertEquals(true, state.expandedPaths[File(root, "src").absolutePath])
        assertEquals(true, state.expandedPaths[File(root, "src/deep").absolutePath])
        val index = state.completeReveal(requestKey = 1, target = targetPath)
        assertEquals(listOf("src", "deep", "Main.kt", "zzz.txt"), state.tree().drop(1).map { it.node.displayName })
        assertEquals(3, index)
    }

    @Test
    fun `a revealed request is not revealed again`() {
        val target = file("a.txt")
        val state = newState()
        runBlocking { state.reload() }
        val targetPath = normalizedWorkspacePath(target.path)
        state.expandForReveal(requestKey = 4, target = targetPath)
        state.completeReveal(requestKey = 4, target = targetPath)

        assertFalse(state.expandForReveal(requestKey = 4, target = targetPath))
        assertTrue(state.expandForReveal(requestKey = 5, target = targetPath))
    }

    @Test
    fun `request key zero never reveals`() {
        val target = file("a.txt")
        val state = newState()
        runBlocking { state.reload() }

        assertFalse(state.expandForReveal(requestKey = 0, target = normalizedWorkspacePath(target.path)))
    }

    @Test
    fun `a file that is not in the tree yet does not settle the request`() {
        val state = newState()
        runBlocking { state.reload() }
        val late = file("late.txt")
        val targetPath = normalizedWorkspacePath(late.path)
        assertTrue(state.expandForReveal(requestKey = 2, target = targetPath))

        assertEquals(-1, state.completeReveal(requestKey = 2, target = targetPath))

        assertTrue(state.expandForReveal(requestKey = 2, target = targetPath))
    }

    @Test
    fun `a reveal ignores files outside the workspace, folders and missing files`() {
        val outside = File(root.parentFile, "outside-${System.nanoTime()}.txt").apply { writeText("x") }
        try {
            val dir = folder("src")
            val state = newState()
            runBlocking { state.reload() }

            assertFalse(state.expandForReveal(1, normalizedWorkspacePath(outside.path)))
            assertFalse(state.expandForReveal(1, normalizedWorkspacePath(dir.path)))
            assertFalse(state.expandForReveal(1, normalizedWorkspacePath(File(root, "missing.txt").path)))
            assertFalse(state.expandForReveal(1, null))
        } finally {
            outside.delete()
        }
    }
}
