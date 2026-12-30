/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentAttachmentPrompt
import io.askimo.core.agent.domain.AgentAttachment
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
    fun `patch attachment is bounded removable and does not require a disk file`() {
        val patch = AgentAttachment.patch("src/deleted.kt", "x".repeat(AgentAttachmentPrompt.MAX_PATCH_CHARS + 1))
        val set = AgentAttachmentSet(root).addPatch(patch)

        assertEquals(AgentAttachmentPrompt.MAX_PATCH_CHARS, set.items.single().patchContent?.length)
        assertTrue(set.items.single().isTruncated)
        assertEquals(set.items, resolveSendableAttachments(root, set.items))
        assertTrue(set.remove(set.items.single()).isEmpty)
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
    fun `adding another patch for the same file replaces the pending patch`() {
        val first = AgentAttachment.patch("src/Main.kt", "first")
        val second = AgentAttachment.patch("src/Main.kt", "second")

        val set = AgentAttachmentSet(root).addPatch(first).addPatch(second)

        assertEquals(1, set.items.size)
        assertEquals("second", set.items.single().patchContent)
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
    fun `pinning the active file keeps it selected after switching files`() {
        val activeFile = file("src/Active.kt")
        val nextFile = file("src/Next.kt")
        var updatedAttachments = AgentAttachmentSet(root)
        val context = AgentAttachmentContext(
            attachments = updatedAttachments,
            activeFilePath = activeFile.path,
            onAttachmentsChange = { updatedAttachments = it },
        )

        context.pinActiveAttachment()
        val pinned = context.copy(attachments = updatedAttachments)
        val switched = pinned.copy(
            activeFilePath = nextFile.path,
        )

        assertTrue(pinned.isActiveAttachmentPinned)
        assertEquals(
            listOf("src/Next.kt", "src/Active.kt"),
            switched.selectedAttachments.map { it.relativePath },
        )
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

    @Test
    fun `selection excludes a trailing line it only touches at column one`() {
        val text = "one\ntwo\nthree\n"

        val selection = editorSelectionOf("f", text, start = 4, end = 8)!!
        val acrossLines = editorSelectionOf("f", text, start = text.length, end = 0)!!

        assertEquals(2 to 2, selection.startLine to selection.endLine)
        assertEquals("two\n", selection.text)
        assertEquals(1 to 3, acrossLines.startLine to acrossLines.endLine)
        assertNull(editorSelectionOf("f", text, start = 5, end = 5))
        assertNull(editorSelectionOf("f", "a \n b", start = 1, end = 3))
    }

    @Test
    fun `the active chip follows the live selection until it is pinned`() {
        val file = file("src/Main.kt", "one\ntwo\n")
        val selection = editorSelectionOf(file.path, "one\ntwo\n", start = 4, end = 7)!!
        val live = AgentAttachmentContext(
            attachments = AgentAttachmentSet(root),
            activeFilePath = file.path,
            activeSelection = selection,
        )

        assertEquals("src/Main.kt:2", live.activeAttachment?.key)
        assertEquals(listOf("src/Main.kt:2"), live.selectedAttachments.map { it.key })

        val pinnedSet = live.attachments.addSelection(live.activeAttachment!!)
        val pinned = live.copy(attachments = pinnedSet.addSelection(live.activeAttachment!!))

        assertEquals(1, pinned.attachments.items.size)
        assertEquals("src/Main.kt", pinned.activeAttachment?.key)
        assertEquals(listOf("src/Main.kt", "src/Main.kt:2"), pinned.selectedAttachments.map { it.key })
        assertEquals(listOf("src/Main.kt:2"), pinned.pinnedAttachments.map { it.key })
        assertFalse(pinned.attachments.contains(file))
    }

    @Test
    fun `a pinned whole file stays attached while its tab has a live selection`() {
        val file = file("src/Main.kt", "one\ntwo\n")
        val selection = editorSelectionOf(file.path, "one\ntwo\n", start = 4, end = 7)!!
        val context = AgentAttachmentContext(
            attachments = AgentAttachmentSet(root).addAll(listOf(file)),
            activeFilePath = file.path,
            activeSelection = selection,
        )

        assertEquals(listOf("src/Main.kt"), context.pinnedAttachments.map { it.key })
        assertEquals(listOf("src/Main.kt:2", "src/Main.kt"), context.selectedAttachments.map { it.key })

        val selectionToggledOff = context.copy(isActiveFileSelected = false)
        assertEquals(listOf("src/Main.kt"), selectionToggledOff.selectedAttachments.map { it.key })
        assertTrue(file.absoluteFile.normalize().path in selectionToggledOff.selectedAbsolutePaths)
    }
}
