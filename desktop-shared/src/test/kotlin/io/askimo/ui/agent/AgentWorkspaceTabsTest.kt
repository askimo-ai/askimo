/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class AgentWorkspaceTabsTest {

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
    fun `closing the active tab selects the tab to its right or left`() {
        val first = File("/workspace/one.txt")
        val second = File("/workspace/two.txt")
        val third = File("/workspace/three.txt")
        val state = AgentWorkspaceTabs().open(first).open(second).open(third)

        val afterMiddle = state.close(second.path)
        assertEquals(listOf(first.path, third.path), afterMiddle.paths)
        assertEquals(third.path, afterMiddle.activePath)

        val afterLast = afterMiddle.close(third.path)
        assertEquals(first.path, afterLast.activePath)
    }

    @Test
    fun `close others and close all update the active tab`() {
        val first = File("/workspace/one.txt")
        val second = File("/workspace/two.txt")
        val third = File("/workspace/three.txt")
        val state = AgentWorkspaceTabs().open(first).open(second).open(third)

        val onlySecond = state.closeOthers(second.path)
        assertEquals(listOf(second.path), onlySecond.paths)
        assertEquals(second.path, onlySecond.activePath)
        val closedAll = onlySecond.closeAll()
        assertEquals(emptyList<String>(), closedAll.paths)
        assertEquals(null, closedAll.activePath)
        assertEquals(second.path, closedAll.reopenLastClosed().activePath)
    }

    @Test
    fun `closing tabs to the right keeps the selected tab active`() {
        val first = File("/workspace/one.txt")
        val second = File("/workspace/two.txt")
        val third = File("/workspace/three.txt")
        val state = AgentWorkspaceTabs().open(first).open(second).open(third)

        val updated = state.closeToRight(second.path)

        assertEquals(listOf(first.path, second.path), updated.paths)
        assertEquals(second.path, updated.activePath)
    }

    @Test
    fun `renaming a file updates its path and active selection`() {
        val original = File("/workspace/old.txt")
        val renamed = File("/workspace/new.txt")

        val state = AgentWorkspaceTabs().open(original).rename(original.path, renamed)

        assertEquals(listOf(renamed.path), state.paths)
        assertEquals(renamed.path, state.activePath)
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
    fun `session tabs survive reopening Agents but reset when workspace changes`() {
        val file = File("/workspace/one.txt")
        val tabs = AgentWorkspaceTabs().open(file)

        AgentWorkspaceTabSessions.set("/workspace", tabs)
        assertEquals(tabs, AgentWorkspaceTabSessions.get("/workspace"))
        assertEquals(AgentWorkspaceTabs(), AgentWorkspaceTabSessions.get("/another-workspace"))
        assertEquals(AgentWorkspaceTabs(), AgentWorkspaceTabSessions.get("/workspace"))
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
}
