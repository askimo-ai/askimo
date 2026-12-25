/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.state.WorkspaceStateContext
import io.askimo.ui.agent.state.WorkspaceStateStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class AgentWorkspaceTabsTest {

    @Test
    fun `workspace file lookup accepts files inside the workspace only`(@org.junit.jupiter.api.io.TempDir tempDir: Path) {
        val workDir = tempDir.resolve("workspace").toFile().apply { mkdirs() }
        val file = File(workDir, "src/Main.kt").apply {
            parentFile.mkdirs()
            writeText("")
        }
        val outside = tempDir.resolve("Outside.kt").toFile().apply { writeText("") }

        assertEquals(file, workspaceFileFor(workDir, File(workDir, "src/../src/Main.kt").path))
        assertNull(workspaceFileFor(workDir, outside.path))
        assertNull(workspaceFileFor(workDir, File(workDir, "src").path))
    }

    @Test
    fun `opening an existing path selects it instead of creating a duplicate`() {
        val first = File("/workspace/one.txt")
        val second = File("/workspace/two.txt")

        val state = AgentWorkspaceTabs()
            .open(first)
            .open(second)
            .open(File("/workspace/../workspace/one.txt"))

        assertEquals(listOf(first.absoluteFile.normalize().path, second.absoluteFile.normalize().path), state.paths)
        assertEquals(first.absoluteFile.normalize().path, state.activePath)
    }

    @Test
    fun `replacing the active tab remembers the replaced file`() {
        val first = File("/workspace/one.txt").absoluteFile.normalize().path
        val second = File("/workspace/two.txt").absoluteFile.normalize().path
        val replacement = File("/workspace/three.txt").absoluteFile.normalize().path
        val state = AgentWorkspaceTabs().open(File(first)).open(File(second)).select(first)

        val replaced = state.replaceActive(File(replacement))

        assertEquals(listOf(replacement, second), replaced.paths)
        assertEquals(replacement, replaced.activePath)
        assertEquals(listOf(replacement, second), replaced.recentFirstPaths())
        assertEquals(first, replaced.closedPaths.first())
    }

    @Test
    fun `replacing with an already open file selects its existing tab`() {
        val first = File("/workspace/one.txt").absoluteFile.normalize().path
        val second = File("/workspace/two.txt").absoluteFile.normalize().path
        val state = AgentWorkspaceTabs().open(File(first)).open(File(second))

        val replaced = state.replaceActive(File(first))

        assertEquals(listOf(first, second), replaced.paths)
        assertEquals(first, replaced.activePath)
        assertEquals(listOf(first, second), replaced.recentFirstPaths())
        assertEquals(emptyList<String>(), replaced.closedPaths)
    }

    @Test
    fun `closing the active tab selects the tab to its right or left`() {
        val first = tabPath("one.txt")
        val second = tabPath("two.txt")
        val third = tabPath("three.txt")
        val state = AgentWorkspaceTabs().open(File(first)).open(File(second)).open(File(third))

        val afterMiddle = state.close(second)
        assertEquals(listOf(first, third), afterMiddle.paths)
        assertEquals(third, afterMiddle.activePath)

        val afterLast = afterMiddle.close(third)
        assertEquals(first, afterLast.activePath)
    }

    @Test
    fun `close others and close all update the active tab`() {
        val first = tabPath("one.txt")
        val second = tabPath("two.txt")
        val third = tabPath("three.txt")
        val state = AgentWorkspaceTabs().open(File(first)).open(File(second)).open(File(third))

        val onlySecond = state.closeOthers(second)
        assertEquals(listOf(second), onlySecond.paths)
        assertEquals(second, onlySecond.activePath)
        val closedAll = onlySecond.closeAll()
        assertEquals(emptyList<String>(), closedAll.paths)
        assertEquals(null, closedAll.activePath)
        assertEquals(second, closedAll.reopenLastClosed().activePath)
    }

    @Test
    fun `closing tabs to the right keeps the selected tab active`() {
        val first = tabPath("one.txt")
        val second = tabPath("two.txt")
        val third = tabPath("three.txt")
        val state = AgentWorkspaceTabs().open(File(first)).open(File(second)).open(File(third))

        val updated = state.closeToRight(second)

        assertEquals(listOf(first, second), updated.paths)
        assertEquals(second, updated.activePath)
    }

    @Test
    fun `closing tabs to the left keeps the selected tab active`() {
        val first = tabPath("one.txt")
        val second = tabPath("two.txt")
        val third = tabPath("three.txt")
        val state = AgentWorkspaceTabs().open(File(first)).open(File(second)).open(File(third))

        val updated = state.closeToLeft(second)

        assertEquals(listOf(second, third), updated.paths)
        assertEquals(second, updated.activePath)
        assertEquals(listOf(second, third), updated.recentFirstPaths())
        assertEquals(first, updated.closedPaths.first())
    }

    @Test
    fun `renaming a file updates its path and active selection`() {
        val original = tabPath("old.txt")
        val renamed = tabPath("new.txt")

        val state = AgentWorkspaceTabs().open(File(original)).rename(original, File(renamed))

        assertEquals(listOf(renamed), state.paths)
        assertEquals(renamed, state.activePath)
    }

    @Test
    fun `closing a workspace subtree removes only files beneath it`() {
        val directory = Files.createTempDirectory("agent-tabs").toFile()
        val nestedFile = File(directory, "nested/file.txt")
        val otherFile = File(directory.parentFile, "other.txt")
        val state = AgentWorkspaceTabs().open(nestedFile).open(otherFile)

        val updated = state.closeAtOrBelow(File(directory, "nested").path)

        assertEquals(listOf(otherFile.absoluteFile.normalize().path), updated.paths)
        assertEquals(otherFile.absoluteFile.normalize().path, updated.activePath)
        directory.deleteRecursively()
        otherFile.delete()
    }

    @Test
    fun `tab snapshots restore independently for each workspace after reopening`(@org.junit.jupiter.api.io.TempDir tempDir: Path) {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        try {
            val workspaceRepository = databaseManager.getWorkspaceRepository()
            val store = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val rootA = Files.createDirectories(tempDir.resolve("workspace-a"))
            val fileA = Files.writeString(rootA.resolve("one.txt"), "one")
            val fileB = Files.writeString(rootA.resolve("two.txt"), "two")
            val rootB = Files.createDirectories(tempDir.resolve("workspace-b"))
            val fileC = Files.writeString(rootB.resolve("three.txt"), "three")
            val workspaceA = workspaceRepository.upsertByPath(rootA.toFile())
            val workspaceB = workspaceRepository.upsertByPath(rootB.toFile())
            val tabsA = AgentWorkspaceTabs().open(fileA.toFile()).open(fileB.toFile()).close(fileB.toString())
            val tabsB = AgentWorkspaceTabs().open(fileC.toFile())

            store.set(EditorTabsSection, WorkspaceStateContext(workspaceA), tabsA)
            store.set(EditorTabsSection, WorkspaceStateContext(workspaceB), tabsB)
            store.flush()

            val reopenedStore = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            assertEquals(tabsA, reopenedStore.get(EditorTabsSection, WorkspaceStateContext(workspaceA)))
            assertEquals(tabsB, reopenedStore.get(EditorTabsSection, WorkspaceStateContext(workspaceB)))
        } finally {
            databaseManager.close()
        }
    }

    @Test
    fun `restored tabs discard missing and out of workspace paths and repair active tab`(@org.junit.jupiter.api.io.TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val validFile = Files.writeString(root.resolve("valid.txt"), "valid")
        val closedFile = Files.writeString(root.resolve("closed.txt"), "closed")
        val outsideFile = Files.writeString(tempDir.resolve("outside.txt"), "outside")
        val missingFile = root.resolve("missing.txt")
        val tabs = AgentWorkspaceTabs(
            paths = listOf(missingFile.toString(), outsideFile.toString(), validFile.toString()),
            activePath = missingFile.toString(),
            recentPaths = listOf(missingFile.toString(), validFile.toString()),
            closedPaths = listOf(outsideFile.toString(), closedFile.toString()),
        )

        val restored = tabs.restoredIn(root.toFile())

        assertEquals(listOf(validFile.toString()), restored.paths)
        assertEquals(validFile.toString(), restored.activePath)
        assertEquals(listOf(validFile.toString()), restored.recentPaths)
        assertEquals(listOf(closedFile.toString()), restored.closedPaths)
    }

    @Test
    fun `selecting a tab updates most recently used order`() {
        val first = File("/workspace/one.txt").absoluteFile.normalize().path
        val second = File("/workspace/two.txt").absoluteFile.normalize().path
        val third = File("/workspace/three.txt").absoluteFile.normalize().path
        val tabs = AgentWorkspaceTabs()
            .open(File(first))
            .open(File(second))
            .open(File(third))

        assertEquals(listOf(third, second, first), tabs.recentFirstPaths())
        assertEquals(second, tabs.nextRecentPath(1))
        assertEquals(first, tabs.nextRecentPath(-1))
        assertEquals(listOf(first, third, second), tabs.select(first).recentFirstPaths())
    }

    @Test
    fun `reopening a closed tab restores it and removes it from closed history`() {
        val first = File("/workspace/one.txt").absoluteFile.normalize().path
        val second = File("/workspace/two.txt").absoluteFile.normalize().path
        val tabs = AgentWorkspaceTabs().open(File(first)).open(File(second)).close(second)

        val reopened = tabs.reopenLastClosed()

        assertEquals(listOf(first, second), reopened.paths)
        assertEquals(second, reopened.activePath)
        assertEquals(emptyList<String>(), reopened.closedPaths)
    }

    /** The path [AgentWorkspaceTabs] stores for `/workspace/[name]` — absolute, so it gains a drive letter on Windows. */
    private fun tabPath(name: String): String = File("/workspace/$name").absoluteFile.normalize().path
}
