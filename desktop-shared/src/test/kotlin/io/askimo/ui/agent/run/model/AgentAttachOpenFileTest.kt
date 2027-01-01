/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentAttachOpenFileTest {

    @TempDir
    lateinit var workDir: File

    @Test
    fun `open files show their workspace path and are marked active or attached`() {
        val main = write("src/Main.kt")
        val util = write("src/Util.kt")
        val context = AgentAttachmentContext(
            attachments = AgentAttachmentSet(workDir).addAll(listOf(util)),
            openFilePaths = listOf(main.path, util.path),
            activeFilePath = main.path,
        )

        val rows = agentAttachOpenFiles(context)

        assertEquals(listOf("src/Main.kt", "src/Util.kt"), rows.map { it.pathLabel })
        assertEquals(listOf(true, false), rows.map { it.isActive })
        assertEquals(listOf(true, true), rows.map { it.isAttached }, "the selected active file counts as attached")
        assertTrue(rows.all { it.isEnabled })
    }

    @Test
    fun `a file outside the workspace shows its full path and cannot be picked`() {
        val outside = File(workDir.parentFile, "outside.kt")
        val context = AgentAttachmentContext(attachments = AgentAttachmentSet(workDir), openFilePaths = listOf(outside.path))

        val row = agentAttachOpenFiles(context).single()

        assertEquals(outside.toPath().toAbsolutePath().normalize().toString(), row.pathLabel)
        assertFalse(row.isEnabled)
    }

    @Test
    fun `at the limit only attached or active open files can be picked`() {
        val pinned = (1..MAX_AGENT_ATTACHMENTS).map { write("pinned/File$it.kt") }
        val active = write("src/Active.kt")
        val other = write("src/Other.kt")
        val context = AgentAttachmentContext(
            attachments = AgentAttachmentSet(workDir).addAll(pinned),
            openFilePaths = listOf(pinned.first().path, active.path, other.path),
            activeFilePath = active.path,
            isActiveFileSelected = false,
        )

        assertEquals(listOf(true, true, false), agentAttachOpenFiles(context).map { it.isEnabled })
    }

    @Test
    fun `an attached file can always be picked again and a new one needs room`() {
        assertTrue(canPickAttachFile(isAttached = true, isFull = true))
        assertTrue(canPickAttachFile(isAttached = false, isFull = false))
        assertFalse(canPickAttachFile(isAttached = false, isFull = true))
    }

    @Test
    fun `the active chip is dimmed only while it is neither selected nor pinned`() {
        assertEquals(1f, agentActiveChipAlpha(isSelected = true, isPinned = false))
        assertEquals(1f, agentActiveChipAlpha(isSelected = false, isPinned = true))
        assertEquals(0.45f, agentActiveChipAlpha(isSelected = false, isPinned = false))
    }

    private fun write(relativePath: String): File = File(workDir, relativePath).apply {
        parentFile.mkdirs()
        writeText(relativePath)
    }.absoluteFile.normalize()
}
