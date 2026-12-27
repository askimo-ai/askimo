/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class WorkspaceFileIndexTest {

    @Test
    fun `fuzzy matching accepts ordered characters and rejects missing characters`() {
        assertNotNull(fuzzyMatchScore("src/AgentWorkspaceEditor.kt", "awe"))
        assertNull(fuzzyMatchScore("src/AgentWorkspaceEditor.kt", "xyz"))
    }

    @Test
    fun `filename matches rank ahead of path-only matches`() {
        val root = Files.createTempDirectory("agent-quick-open").toFile()
        try {
            val nameMatch = File(root, "foo.kt").apply { createNewFile() }
            val pathMatch = File(root, "foo/other.kt").apply {
                parentFile.mkdirs()
                createNewFile()
            }

            val results = rankWorkspaceFiles(root, listOf(pathMatch, nameMatch), "foo", emptyList())

            assertEquals(listOf(nameMatch.name, pathMatch.name), results.map { it.file.name })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `empty query puts recent files first and sorts the rest by relative path`() {
        val root = Files.createTempDirectory("agent-quick-open").toFile()
        try {
            val first = File(root, "z-last.txt")
            val recent = File(root, "b-recent.txt")
            val third = File(root, "a-first.txt")

            val results = rankWorkspaceFiles(
                workDir = root,
                files = listOf(first, third, recent),
                query = "",
                recentPaths = listOf(recent.absolutePath),
            )

            assertEquals(listOf("b-recent.txt", "a-first.txt", "z-last.txt"), results.map { it.file.name })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `workspace indexing skips generated and dependency directories`() {
        val root = Files.createTempDirectory("agent-quick-open").toFile()
        try {
            File(root, "src/App.kt").apply {
                parentFile.mkdirs()
                writeText("content")
            }
            File(root, "node_modules/pkg/index.js").apply {
                parentFile.mkdirs()
                writeText("content")
            }
            File(root, ".git/config").apply {
                parentFile.mkdirs()
                writeText("content")
            }
            File(root, "build/generated.kt").apply {
                parentFile.mkdirs()
                writeText("content")
            }

            val relativePaths = indexWorkspaceFiles(root).map {
                root.toPath().relativize(it.toPath()).toString().replace(File.separatorChar, '/')
            }

            assertEquals(listOf("src/App.kt"), relativePaths)
        } finally {
            root.deleteRecursively()
        }
    }
}
