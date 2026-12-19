/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class AgentAttachmentsTest {

    @TempDir
    lateinit var tempDir: Path

    private val root: File get() = tempDir.toFile()

    private fun file(relative: String, content: String = "x"): File = File(root, relative).apply {
        parentFile.mkdirs()
        writeText(content)
    }

    @Test
    fun `toggle adds a workspace file with a relative slash path and size`() {
        val file = file("src/Main.kt", "hello")

        val set = AgentAttachmentSet(root).toggle(file)

        assertEquals(listOf("src/Main.kt"), set.items.map { it.relativePath })
        assertEquals(5L, set.items.single().sizeBytes)
        assertTrue(set.contains(file))
    }

    @Test
    fun `toggle removes an attached file`() {
        val file = file("a.txt")

        val set = AgentAttachmentSet(root).toggle(file).toggle(file)

        assertTrue(set.isEmpty)
        assertFalse(set.contains(file))
    }

    @Test
    fun `files outside the workspace, directories and missing files are rejected`() {
        val outside = File.createTempFile("outside", ".txt").apply { deleteOnExit() }
        file("dir/inner.txt")

        val set = AgentAttachmentSet(root)
            .toggle(outside)
            .toggle(File(root, "dir"))
            .toggle(File(root, "missing.txt"))
            .toggle(root)

        assertTrue(set.isEmpty)
        assertNull(toAgentAttachment(root, outside))
    }

    @Test
    fun `addAll dedupes and keeps first-seen order`() {
        val a = file("a.txt")
        val b = file("b.txt")

        val set = AgentAttachmentSet(root).addAll(listOf(a, b, a))

        assertEquals(listOf("a.txt", "b.txt"), set.items.map { it.relativePath })
    }

    @Test
    fun `non-normalized paths resolve to the same attachment`() {
        val a = file("sub/a.txt")

        val set = AgentAttachmentSet(root).toggle(a).addAll(listOf(File(root, "sub/../sub/a.txt")))

        assertEquals(1, set.items.size)
    }

    @Test
    fun `attachments are capped`() {
        val files = (1..MAX_AGENT_ATTACHMENTS + 5).map { file("f$it.txt") }

        val set = AgentAttachmentSet(root).addAll(files)
        val afterToggle = set.toggle(files.last())

        assertEquals(MAX_AGENT_ATTACHMENTS, set.items.size)
        assertTrue(set.isFull)
        assertEquals(MAX_AGENT_ATTACHMENTS, afterToggle.items.size)
        assertFalse(afterToggle.contains(files.last()))
    }

    @Test
    fun `remove and clear update the set`() {
        val a = file("a.txt")
        val b = file("b.txt")
        val set = AgentAttachmentSet(root).addAll(listOf(a, b))

        assertEquals(listOf("b.txt"), set.remove(set.items.first()).items.map { it.relativePath })
        assertTrue(set.clear().isEmpty)
    }

    @Test
    fun `absolutePaths matches normalized picker paths`() {
        val a = file("pkg/a.txt")

        val set = AgentAttachmentSet(root).toggle(a)

        assertTrue(a.absoluteFile.normalize().path in set.absolutePaths)
    }

    @Test
    fun `sending drops attachments whose file no longer exists`() {
        val kept = file("keep.txt")
        val gone = file("gone.txt")
        val set = AgentAttachmentSet(root).addAll(listOf(kept, gone))
        gone.delete()

        val sendable = resolveSendableAttachments(root, set.items)

        assertEquals(listOf("keep.txt"), sendable.map { it.relativePath })
    }

    @Test
    fun `active file is selected by default and can be toggled off`() {
        val activeFile = file("src/Active.kt")
        val activePath = activeFile.absoluteFile.normalize().path
        var activeSelected = true
        var updatedAttachments = AgentAttachmentSet(root)
        val context = AgentAttachmentContext(
            attachments = updatedAttachments,
            activeFilePath = activePath,
            isActiveFileSelected = activeSelected,
            onAttachmentsChange = { updatedAttachments = it },
            onActiveFileToggle = { activeSelected = !activeSelected },
        )

        assertEquals(listOf("src/Active.kt"), context.selectedAttachments.map { it.relativePath })
        assertTrue(activePath in context.selectedAbsolutePaths)

        context.toggleFile(activeFile)
        val deselected = context.copy(
            attachments = updatedAttachments,
            isActiveFileSelected = activeSelected,
        )

        assertTrue(deselected.selectedAttachments.isEmpty())
        assertFalse(activePath in deselected.selectedAbsolutePaths)
    }

    @Test
    fun `active file toggle removes duplicate explicit selection`() {
        val activeFile = file("src/Active.kt")
        val activePath = activeFile.absoluteFile.normalize().path
        var activeSelected = true
        var updatedAttachments = AgentAttachmentSet(root).toggle(activeFile)
        val context = AgentAttachmentContext(
            attachments = updatedAttachments,
            activeFilePath = activePath,
            isActiveFileSelected = activeSelected,
            onAttachmentsChange = { updatedAttachments = it },
            onActiveFileToggle = { activeSelected = !activeSelected },
        )

        context.toggleFile(activeFile)
        val deselected = context.copy(
            attachments = updatedAttachments,
            isActiveFileSelected = activeSelected,
        )

        assertTrue(deselected.selectedAttachments.isEmpty())
        assertTrue(updatedAttachments.isEmpty)
    }
}
