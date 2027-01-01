/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.context.MessageRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Instant

class ChatMessageMemoryMappingTest {

    @Test
    fun `maps content, role and timestamp for every role`() {
        val createdAt = Instant.parse("2026-03-01T10:15:30Z")
        val expectedTypes = mapOf(
            MessageRole.USER to "user",
            MessageRole.ASSISTANT to "assistant",
            MessageRole.SYSTEM to "system",
            MessageRole.TOOL_EXECUTION_RESULT_MESSAGE to "tool_result_message",
        )

        expectedTypes.forEach { (role, type) ->
            val memory = ChatMessage(id = "id", sessionId = "s", role = role, content = "text", createdAt = createdAt).toMemoryMessage()

            assertEquals("text", memory.content)
            assertEquals(type, memory.type)
            assertEquals(java.time.Instant.parse("2026-03-01T10:15:30Z"), memory.createdAt)
        }
    }
}
