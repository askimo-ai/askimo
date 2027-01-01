/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.util.AskimoHome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.time.Clock

class AttachmentPromptFormatterTest {

    @TempDir
    lateinit var tempDir: Path

    // FileContentExtractor reads its size limit from AppConfig, which needs a registered home.
    private lateinit var homeScope: AskimoHome.TestBaseScope

    @BeforeEach
    fun setUp() {
        homeScope = AskimoHome.withTestBase(tempDir.resolve("home"))
    }

    @AfterEach
    fun tearDown() {
        homeScope.close()
    }

    private fun attachment(
        fileName: String,
        content: String? = null,
        filePath: String? = null,
        storagePath: String? = null,
    ) = FileAttachmentDTO(
        id = fileName,
        fileName = fileName,
        mimeType = "text/plain",
        size = 2048,
        createdAt = Clock.System.now(),
        content = content,
        filePath = filePath,
        storagePath = storagePath,
    )

    private fun message(vararg attachments: FileAttachmentDTO) = ChatMessageDTO(
        id = "m1",
        content = "What do these say?",
        isUser = true,
        timestamp = null,
        attachments = attachments.toList(),
    )

    @Test
    fun `message without attachments is just the user text`() {
        assertEquals("What do these say?\n", AttachmentPromptFormatter.format(message()))
    }

    @Test
    fun `inline attachment content is wrapped with metadata before the user text`() {
        val prompt = AttachmentPromptFormatter.format(message(attachment("notes.txt", content = "hello")))

        assertEquals(
            "---\nAttached file: notes.txt\nFile size: 2 KB\n\nhello\n---\n\nWhat do these say?\n",
            prompt,
        )
    }

    @Test
    fun `storage path is preferred over the temporary file path`() {
        val stored = tempDir.resolve("stored.txt").apply { writeText("from storage") }
        val temp = tempDir.resolve("temp.txt").apply { writeText("from temp") }

        val prompt = AttachmentPromptFormatter.format(
            message(attachment("doc.txt", filePath = temp.toString(), storagePath = stored.toString())),
        )

        assertTrue(prompt.contains("from storage"))
        assertFalse(prompt.contains("from temp"))
    }

    @Test
    fun `unreadable attachments are skipped entirely`() {
        val prompt = AttachmentPromptFormatter.format(
            message(
                attachment("missing.txt", filePath = tempDir.resolve("missing.txt").toString()),
                attachment("no-path.txt"),
            ),
        )

        assertEquals("What do these say?\n", prompt)
    }
}
