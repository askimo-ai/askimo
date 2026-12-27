/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class AgentBreadcrumbTest {

    @Test
    fun `breadcrumb keeps every level of deep paths`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val file = Files.createDirectories(root.resolve("one/two/three/four/five")).resolve("Agent.kt")
        Files.writeString(file, "")

        val segments = agentWorkspaceBreadcrumbSegments(root.toFile(), file.toString())

        assertEquals(
            listOf("workspace", "one", "two", "three", "four", "five", "Agent.kt"),
            segments.map { it.name },
        )
        assertEquals(root.resolve("one/two").toFile().absoluteFile, segments[2].file)
        assertEquals(file.toFile().absoluteFile, segments.last().file)
        assertEquals(listOf(false, false, false, false, false, false, true), segments.map { it.isFile })
    }

    @Test
    fun `breadcrumb excludes missing files and paths outside the workspace`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val outsideFile = Files.writeString(tempDir.resolve("outside.kt"), "")

        assertEquals(emptyList<AgentBreadcrumbSegment>(), agentWorkspaceBreadcrumbSegments(root.toFile(), outsideFile.toString()))
        assertEquals(
            emptyList<AgentBreadcrumbSegment>(),
            agentWorkspaceBreadcrumbSegments(root.toFile(), root.resolve("missing.kt").toString()),
        )
    }

    @Test
    fun `breadcrumb collapses leading segments only when they do not fit`() {
        val widths = listOf(80, 40, 50, 60, 100)

        assertEquals(0, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 330))
        assertEquals(2, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 240))
        assertEquals(4, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 150))
        assertEquals(4, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 50))
    }

    @Test
    fun `folder popup lists folders before files in case-insensitive order`(@TempDir tempDir: Path) {
        Files.createDirectories(tempDir.resolve("zeta"))
        Files.createDirectories(tempDir.resolve("Alpha"))
        Files.writeString(tempDir.resolve("b.kt"), "")
        Files.writeString(tempDir.resolve("A.md"), "")

        val entries = agentBreadcrumbFolderEntries(tempDir.toFile())

        assertEquals(listOf("Alpha", "zeta", "A.md", "b.kt"), entries.map { it.file.name })
        assertEquals(listOf(true, true, false, false), entries.map { it.isDirectory })
    }
}
