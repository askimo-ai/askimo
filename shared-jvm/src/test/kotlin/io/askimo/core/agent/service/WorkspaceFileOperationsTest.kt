/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class WorkspaceFileOperationsTest {

    @Test
    fun `duplicate picks the first free copy name and keeps the extension`(@TempDir dir: File) {
        val file = File(dir, "notes.md").apply { writeText("hello") }

        val first = WorkspaceFileOperations.duplicate(file)
        val second = WorkspaceFileOperations.duplicate(file)

        assertEquals(listOf("notes copy.md", "notes copy 2.md"), listOf(first.name, second.name))
        assertEquals("hello", second.readText())
    }

    @Test
    fun `create makes missing parent folders for a new file`(@TempDir dir: File) {
        WorkspaceFileOperations.create(dir, "src/main/App.kt", isFolder = false)
        WorkspaceFileOperations.create(dir, "docs/guides", isFolder = true)

        assertTrue(File(dir, "src/main/App.kt").isFile)
        assertTrue(File(dir, "docs/guides").isDirectory)
    }
}
