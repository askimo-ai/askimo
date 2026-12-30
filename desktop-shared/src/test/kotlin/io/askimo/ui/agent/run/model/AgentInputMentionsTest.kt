/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class AgentInputMentionsTest {

    @TempDir
    lateinit var tempDir: Path

    private val root: File get() = tempDir.toFile()

    private fun file(relative: String): File = File(root, relative).apply {
        parentFile.mkdirs()
        writeText("x")
    }

    private fun typed(text: String, cursor: Int = text.length) = TextFieldValue(text, TextRange(cursor))

    private fun token(text: String, cursor: Int = text.length) = findAgentMentionToken(typed(text, cursor), setOf('#'))

    @Test
    fun `detects a trigger that starts a word at the cursor`() {
        assertEquals(AgentMentionToken('#', 0, 1, ""), token("#"))
        assertEquals(AgentMentionToken('#', 4, 7, "ma"), token("fix #ma"))
        assertEquals(AgentMentionToken('#', 4, 9, "ma"), token("fix #main please", cursor = 7))
        assertNull(token("issue#12"))
        assertNull(token("fix #ma "))
        assertNull(findAgentMentionToken(TextFieldValue("#ma", TextRange(0, 3)), setOf('#')))
    }

    @Test
    fun `removing a token keeps the surrounding text tidy`() {
        val mid = typed("fix #ma please", cursor = 7)
        val removed = removeAgentMentionToken(mid, token("fix #ma please", cursor = 7)!!)
        assertEquals("fix please", removed.text)
        assertEquals(TextRange(3), removed.selection)

        assertEquals("fix", removeAgentMentionToken(typed("fix #ma"), token("fix #ma")!!).text)
        assertEquals("please", removeAgentMentionToken(typed("#ma please", 3), token("#ma please", 3)!!).text)
    }

    @Test
    fun `open files provider lists workspace tabs with an add-all row and filters by query`() {
        val main = file("src/Main.kt")
        val readme = file("README.md")
        val outside = File.createTempFile("outside", ".kt").apply { deleteOnExit() }
        val context = AgentAttachmentContext(
            attachments = AgentAttachmentSet(root).toggle(readme),
            openFilePaths = listOf(main.path, outside.path, readme.path),
        )
        val provider = OpenFilesMentionProvider(context)

        val all = provider.items("")
        assertEquals(listOf(AgentMentionKind.ALL_OPEN_FILES, AgentMentionKind.FILE, AgentMentionKind.FILE), all.map { it.kind })
        assertEquals(2, all.first().count)
        assertEquals(listOf("src/Main.kt", "README.md"), all.drop(1).map { it.detail })
        assertEquals(listOf(false, true), all.drop(1).map { it.isSelected })

        val filtered = provider.items("main")
        assertEquals(listOf("Main.kt"), filtered.map { it.label })
    }

    @Test
    fun `selecting add-all pins every open file and restores an excluded active file`() {
        val main = file("src/Main.kt")
        val readme = file("README.md")
        var attachments = AgentAttachmentSet(root)
        var resetCalls = 0
        val context = AgentAttachmentContext(
            attachments = attachments,
            openFilePaths = listOf(main.path, readme.path),
            activeFilePath = main.path,
            isActiveFileSelected = false,
            onAttachmentsChange = { attachments = it },
            onResetActiveFileSelection = { resetCalls++ },
        )
        val provider = OpenFilesMentionProvider(context)

        provider.select(provider.items("").first())

        assertEquals(listOf("src/Main.kt", "README.md"), attachments.items.map { it.relativePath })
        assertEquals(1, resetCalls)
    }

    @Test
    fun `files cannot be added once attachments are full`() {
        val extra = file("extra.kt")
        val full = (1..MAX_AGENT_ATTACHMENTS).map { file("f$it.txt") }
        val context = AgentAttachmentContext(
            attachments = AgentAttachmentSet(root).addAll(full),
            openFilePaths = listOf(extra.path, full.first().path),
        )

        val items = OpenFilesMentionProvider(context).items("")

        assertFalse(items.first().isEnabled)
        assertFalse(items.single { it.label == "extra.kt" }.isEnabled)
        assertTrue(items.single { it.label == "f1.txt" }.isEnabled)
    }
}
