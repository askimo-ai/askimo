/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.repository.ChatMessageRepository
import io.askimo.core.chat.repository.ChatSessionRepository
import io.askimo.core.context.MessageRole
import io.askimo.core.db.PaginationDirection
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatSessionExporterServiceTest {
    private val sessionRepository = mock<ChatSessionRepository>()
    private val messageRepository = mock<ChatMessageRepository>()
    private val service = ChatSessionExporterService(sessionRepository, messageRepository)

    private fun stubMessages(vararg messages: ChatMessage) {
        whenever(
            messageRepository.getMessagesPaginated(eq("s1"), any(), anyOrNull(), eq(PaginationDirection.FORWARD)),
        ).thenReturn(messages.toList() to null)
    }

    @Test
    fun `buildMarkdown renders session header, messages and footer`() {
        whenever(sessionRepository.getSession("s1")).thenReturn(ChatSession(id = "s1", title = "My chat"))
        stubMessages(
            ChatMessage(id = "m1", sessionId = "s1", role = MessageRole.USER, content = "Hello"),
            ChatMessage(id = "m2", sessionId = "s1", role = MessageRole.ASSISTANT, content = "Result: \$\\rightarrow\$"),
        )

        val markdown = service.buildMarkdown("s1").getOrThrow()

        assertTrue(markdown.startsWith("# Chat Session: My chat"))
        assertContains(markdown, "## Message 1")
        assertContains(markdown, "## Message 2")
        assertContains(markdown, "Hello")
        assertContains(markdown, "Result: \$\\rightarrow\$")
        assertContains(markdown, "Total messages: 2")
    }

    @Test
    fun `buildMarkdown fails when session does not exist`() {
        whenever(sessionRepository.getSession("missing")).thenReturn(null)

        val result = service.buildMarkdown("missing")

        assertTrue(result.isFailure)
        assertContains(result.exceptionOrNull()?.message.orEmpty(), "Session not found")
    }

    @Test
    fun `exportToMarkdown writes the same content as buildMarkdown`() {
        whenever(sessionRepository.getSession("s1")).thenReturn(ChatSession(id = "s1", title = "Same"))
        stubMessages(ChatMessage(id = "m1", sessionId = "s1", role = MessageRole.USER, content = "Body"))

        val file = kotlin.io.path.createTempFile("session-export", ".md").toFile()
        try {
            assertTrue(service.exportToMarkdown("s1", file.absolutePath).isSuccess)
            val built = service.buildMarkdown("s1").getOrThrow()

            // Only the "Exported on" timestamp line may differ between two runs
            fun String.withoutTimestamps() = lines().filterNot { it.contains("Exported on") }
            assertEquals(built.withoutTimestamps(), file.readText().withoutTimestamps())
            assertFalse(built.contains("<html"))
        } finally {
            file.delete()
        }
    }
}
