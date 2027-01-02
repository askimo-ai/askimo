/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.ui.agent.git.model.WorkspaceGitDecoration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

class WorkspaceTreeTest {
    @TempDir
    lateinit var root: File

    private fun file(vararg parts: String): File = File(root, parts.joinToString(File.separator)).apply {
        parentFile.mkdirs()
        writeText("x")
    }

    private fun folder(vararg parts: String): File = File(root, parts.joinToString(File.separator)).apply { mkdirs() }

    private fun fileNode(file: File) = WorkspaceFileNode(file)

    private fun folderNode(file: File) = WorkspaceFolderNode(file)

    // ── handleWorkspaceClick ─────────────────────────────────────────────────

    private class ClickHarness(val items: List<WorkspaceRenderItem>) {
        val selected = mutableMapOf<String, Boolean>()
        var last: String? = null
        val singles = mutableListOf<File?>()

        fun click(node: WorkspaceNode, kind: WorkspaceClickKind) = handleWorkspaceClick(
            node = node,
            kind = kind,
            renderItems = items,
            selectedPaths = selected,
            lastSelectedPath = last,
            onLastSelectedPathChange = { last = it },
            onSelectSingleFile = { singles += it },
        )

        fun selectedNames() = selected.filterValues { it }.keys.map { File(it).name }.sorted()
    }

    private fun harness(vararg names: String): Pair<ClickHarness, List<WorkspaceFileNode>> {
        val nodes = names.map { fileNode(File(root, it)) }
        return ClickHarness(nodes.map { WorkspaceRenderItem(it, 1) }) to nodes
    }

    @Test
    fun `a single click on a file selects it alone and reports it`() {
        val (h, nodes) = harness("a", "b")
        h.selected["x"] = true

        h.click(nodes[1], WorkspaceClickKind.SINGLE)

        assertTrue(h.selected.isEmpty())
        assertEquals(nodes[1].file.absolutePath, h.last)
        assertEquals(listOf<File?>(nodes[1].file), h.singles)
    }

    @Test
    fun `a single click on a folder reports no file`() {
        val dir = folderNode(folder("src"))
        val h = ClickHarness(listOf(WorkspaceRenderItem(dir, 1)))

        h.click(dir, WorkspaceClickKind.SINGLE)

        assertTrue(h.singles.isEmpty())
        assertEquals(dir.file.absolutePath, h.last)
    }

    @Test
    fun `a toggle click adds a row and a second toggle removes it`() {
        val (h, nodes) = harness("a", "b")

        h.click(nodes[0], WorkspaceClickKind.TOGGLE)
        h.click(nodes[1], WorkspaceClickKind.TOGGLE)
        assertEquals(listOf("a", "b"), h.selectedNames())

        h.click(nodes[0], WorkspaceClickKind.TOGGLE)
        assertEquals(listOf("b"), h.selectedNames())
        assertEquals(nodes[0].file.absolutePath, h.last)
    }

    @Test
    fun `a range click selects every row between the anchor and the target, in either direction`() {
        val (h, nodes) = harness("a", "b", "c", "d", "e")
        h.last = nodes[1].file.absolutePath

        h.click(nodes[3], WorkspaceClickKind.RANGE)
        assertEquals(listOf("b", "c", "d"), h.selectedNames())

        h.selected.clear()
        h.last = nodes[3].file.absolutePath
        h.click(nodes[0], WorkspaceClickKind.RANGE)
        assertEquals(listOf("a", "b", "c", "d"), h.selectedNames())
        assertEquals(nodes[0].file.absolutePath, h.last)
    }

    @Test
    fun `a range click without an anchor selects only the target`() {
        val (h, nodes) = harness("a", "b", "c")

        h.click(nodes[2], WorkspaceClickKind.RANGE)

        assertEquals(listOf("c"), h.selectedNames())
    }

    @Test
    fun `a range click whose anchor is no longer a row selects only the target`() {
        val (h, nodes) = harness("a", "b", "c")
        h.last = File(root, "vanished").absolutePath

        h.click(nodes[1], WorkspaceClickKind.RANGE)

        assertEquals(listOf("b"), h.selectedNames())
    }

    // ── tree building ────────────────────────────────────────────────────────

    @Test
    fun `the workspace folder is always the first row, and a collapsed one hides its contents`() {
        val rootNode = folderNode(root)
        val children = listOf<WorkspaceNode>(fileNode(file("a.txt")))

        val collapsed = buildWorkspaceTree(rootNode, children, mapOf(root.absolutePath to false))
        val expanded = buildWorkspaceTree(rootNode, children, mapOf(root.absolutePath to true))

        assertEquals(listOf(rootNode to 0), collapsed.map { it.node to it.depth })
        assertEquals(listOf("${root.name}:0", "a.txt:1"), expanded.map { "${it.node.displayName}:${it.depth}" })
    }

    @Test
    fun `an expanded folder lists its children from disk one level deeper`() {
        val src = folder("src")
        file("src", "Main.kt")
        folder("src", "pkg")
        val rootNode = folderNode(root)

        val tree = buildWorkspaceTree(
            rootNode,
            loadWorkspaceChildren(root),
            mapOf(root.absolutePath to true, src.absolutePath to true),
        )

        assertEquals(listOf("src:1", "pkg:2", "Main.kt:2"), tree.drop(1).map { "${it.node.displayName}:${it.depth}" })
    }

    @Test
    fun `folders and files inherit hidden-folder ancestry`() {
        val git = folder(".git")
        val hooks = folder(".git", "hooks")
        val preCommit = file(".git", "hooks", "pre-commit")
        val src = folder("src")
        val main = file("src", "Main.kt")
        val rootNode = folderNode(root)

        val tree = buildWorkspaceTree(
            rootNode,
            loadWorkspaceChildren(root),
            mapOf(
                root.absolutePath to true,
                git.absolutePath to true,
                hooks.absolutePath to true,
                src.absolutePath to true,
            ),
        )

        assertEquals(
            mapOf(
                ".git" to true,
                "hooks" to true,
                "pre-commit" to true,
                "src" to false,
                "Main.kt" to false,
            ),
            tree.associate { it.node.displayName to it.isInsideHiddenFolder }.filterKeys { it in setOf(".git", "hooks", "pre-commit", "src", "Main.kt") },
        )
    }

    @Test
    fun `children are listed folders first, then files, each sorted without regard to case`() {
        file("beta.txt")
        file("Alpha.txt")
        folder("zeta")
        folder("Omega")

        val names = loadWorkspaceChildren(root).map { it.displayName }

        assertEquals(listOf("Omega", "zeta", "Alpha.txt", "beta.txt"), names)
        assertTrue(loadWorkspaceChildren(root).take(2).all { it is WorkspaceFolderNode })
    }

    @Test
    fun `a missing folder or a file has no children`() {
        val a = file("a.txt")

        assertTrue(loadWorkspaceChildren(File(root, "missing")).isEmpty())
        assertTrue(loadWorkspaceChildren(a).isEmpty())
    }

    // ── paths ────────────────────────────────────────────────────────────────

    @Test
    fun `a path is inside itself and its folders but not a sibling that shares a prefix`() {
        val dir = root.resolve("a").absolutePath

        assertTrue(dir.isSameOrInside(dir))
        assertTrue(root.resolve("a/b/c.txt").absolutePath.isSameOrInside(dir))
        assertFalse(root.resolve("ab/c.txt").absolutePath.isSameOrInside(dir))
        assertFalse(root.absolutePath.isSameOrInside(dir))
        assertFalse(null.isSameOrInside(dir))
    }

    @Test
    fun `only an existing file inside the workspace can be revealed`() {
        val workDir = normalizedWorkspacePath(root.path)
        val inside = file("src", "Main.kt")
        val dir = folder("pkg")

        assertTrue(canRevealWorkspaceFile(workDir, normalizedWorkspacePath(inside.path)))
        assertFalse(canRevealWorkspaceFile(workDir, normalizedWorkspacePath(dir.path)))
        assertFalse(canRevealWorkspaceFile(workDir, workDir))
        assertFalse(canRevealWorkspaceFile(workDir, normalizedWorkspacePath(File(root, "missing.txt").path)))
        assertFalse(canRevealWorkspaceFile(workDir, normalizedWorkspacePath(File(root.parentFile, "other.txt").path)))
        assertFalse(canRevealWorkspaceFile(workDir, null))
    }

    @Test
    fun `the folders to expand for a file run from the outermost to the innermost`() {
        val workDir = normalizedWorkspacePath(root.path)
        val deep = file("a", "b", "c.txt")

        val folders = workspaceRevealFolders(workDir, normalizedWorkspacePath(deep.path))

        assertEquals(listOf(File(root, "a"), File(root, "a/b")), folders)
    }

    @Test
    fun `a file directly in the workspace needs no folders expanded`() {
        val workDir = normalizedWorkspacePath(root.path)
        val top = file("top.txt")

        assertEquals(emptyList<File>(), workspaceRevealFolders(workDir, normalizedWorkspacePath(top.path)))
    }

    @Test
    fun `a file outside the workspace has no folders to expand`() {
        val workDir = normalizedWorkspacePath(root.path)

        assertNull(workspaceRevealFolders(workDir, normalizedWorkspacePath(File(root.parentFile, "other/x.txt").path)))
    }

    // ── git decoration ───────────────────────────────────────────────────────

    private fun norm(file: File): Path = file.toPath().toAbsolutePath().normalize()

    @Test
    fun `an empty snapshot decorates nothing`() {
        val decoration = VcsStatusSnapshot.EMPTY.decorationFor(fileNode(file("a.txt")), isWorkspaceRoot = false)

        assertEquals(WorkspaceGitDecoration.NONE, decoration)
    }

    @Test
    fun `a changed file shows its status and an unchanged one shows nothing`() {
        val changed = file("changed.txt")
        val clean = file("clean.txt")
        val snapshot = VcsStatusSnapshot(files = mapOf(norm(changed) to VcsFileStatus.MODIFIED))

        assertEquals(WorkspaceGitDecoration(status = VcsFileStatus.MODIFIED), snapshot.decorationFor(fileNode(changed), false))
        assertEquals(WorkspaceGitDecoration.NONE, snapshot.decorationFor(fileNode(clean), false))
    }

    @Test
    fun `a folder shows untracked only for itself and changes for what is inside it`() {
        val dir = folder("src")
        val untracked = folder("new")
        val snapshot = VcsStatusSnapshot(
            files = mapOf(norm(untracked) to VcsFileStatus.UNTRACKED, norm(dir) to VcsFileStatus.MODIFIED),
            dirtyFolders = setOf(norm(dir)),
        )

        assertEquals(WorkspaceGitDecoration(status = null, hasFolderChanges = true), snapshot.decorationFor(folderNode(dir), false))
        assertEquals(
            WorkspaceGitDecoration(status = VcsFileStatus.UNTRACKED, hasFolderChanges = true),
            snapshot.decorationFor(folderNode(untracked), false),
        )
    }

    @Test
    fun `only the workspace folder shows the branch of a repository that contains it`() {
        val sub = folder("sub")
        val repo = VcsRepoInfo(norm(root).parent, "main")
        val snapshot = VcsStatusSnapshot(repos = mapOf(repo.root to repo))

        assertEquals(repo, snapshot.decorationFor(folderNode(root), isWorkspaceRoot = true).repo)
        assertNull(snapshot.decorationFor(folderNode(sub), isWorkspaceRoot = false).repo)
    }

    @Test
    fun `a folder that is itself a repository root shows its branch`() {
        val sub = folder("sub")
        val repo = VcsRepoInfo(norm(sub), "dev")
        val snapshot = VcsStatusSnapshot(repos = mapOf(repo.root to repo))

        assertEquals(repo, snapshot.decorationFor(folderNode(sub), isWorkspaceRoot = false).repo)
    }

    // ── collectWorkspaceChanges ──────────────────────────────────────────────

    /** A stand-in for [io.askimo.core.agent.service.WorkspaceWatcher.run] that blocks until interrupted. */
    private class FakeWatch {
        private val started = CountDownLatch(1)
        private val callback = arrayOfNulls<(List<Path>) -> Unit>(1)
        val wasInterrupted = AtomicBoolean(false)

        fun watch(onChange: (List<Path>) -> Unit) {
            callback[0] = onChange
            started.countDown()
            try {
                CountDownLatch(1).await()
            } catch (_: InterruptedException) {
                wasInterrupted.set(true)
            }
        }

        fun emit(vararg paths: Path) {
            started.await()
            callback[0]!!.invoke(paths.toList())
        }
    }

    private fun p(name: String): Path = File(root, name).toPath()

    @Test
    fun `a burst of events is delivered once, as the union of its paths`() = runBlocking {
        val fake = FakeWatch()
        val delivered = CompletableDeferred<Set<Path>>()
        val job = launch(Dispatchers.Default) {
            collectWorkspaceChanges(fake::watch) { delivered.complete(it) }
        }

        fake.emit(p("a"))
        fake.emit(p("b"), p("a"))
        fake.emit(p("c"))

        assertEquals(setOf(p("a"), p("b"), p("c")), withTimeout(5_000) { delivered.await() })
        job.cancelAndJoin()
    }

    @Test
    fun `events after a quiet period are delivered separately`() = runBlocking {
        val fake = FakeWatch()
        val first = CompletableDeferred<Set<Path>>()
        val second = CompletableDeferred<Set<Path>>()
        val job = launch(Dispatchers.Default) {
            collectWorkspaceChanges(fake::watch) { changes -> if (!first.isCompleted) first.complete(changes) else second.complete(changes) }
        }

        fake.emit(p("a"))
        assertEquals(setOf(p("a")), withTimeout(5_000) { first.await() })
        fake.emit(p("b"))

        assertEquals(setOf(p("b")), withTimeout(5_000) { second.await() })
        job.cancelAndJoin()
    }

    @Test
    fun `cancelling the collection stops the watcher`() = runBlocking {
        val fake = FakeWatch()
        val job = launch(Dispatchers.Default) { collectWorkspaceChanges(fake::watch) { } }
        fake.emit(p("a"))
        delay(600)

        job.cancelAndJoin()

        withTimeout(5_000) { while (!fake.wasInterrupted.get()) delay(10) }
        assertTrue(fake.wasInterrupted.get())
    }

    @Test
    fun `a watcher that fails does not end the collection`() = runBlocking {
        val job = launch(Dispatchers.Default) {
            collectWorkspaceChanges(watch = { error("watch service closed") }) { }
        }

        delay(300)

        assertTrue(job.isActive)
        job.cancelAndJoin()
    }
}
