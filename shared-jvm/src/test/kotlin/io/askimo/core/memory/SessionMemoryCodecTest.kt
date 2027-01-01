/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import io.askimo.core.context.MessageRole
import io.askimo.core.memory.TokenAwareSummarizingMemory.MemoryState
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SessionMemoryCodecTest {

    private val createdAt = Instant.parse("2026-01-02T03:04:05Z")

    @Test
    fun `round trip keeps conversation messages and summary but drops system messages`() {
        val user = MemoryMessage(content = "hello", type = MessageRole.USER.value, createdAt = createdAt)
        val assistant = MemoryMessage(
            content = "",
            type = MessageRole.ASSISTANT.value,
            createdAt = createdAt,
            toolExecutionRequests = listOf(ToolCallData(id = "1", name = "search", arguments = "{}")),
        )
        val system = MemoryMessage(content = "be nice", type = MessageRole.SYSTEM.value, createdAt = createdAt)
        val summary = SessionConversationSummary(keyFacts = mapOf("lang" to "Kotlin"), mainTopics = listOf("detekt"))

        val encoded = SessionMemoryCodec.encode("session-1", MemoryState(listOf(user, system, assistant), summary))
        val decoded = SessionMemoryCodec.decode(encoded)

        assertEquals("session-1", encoded.sessionId)
        assertEquals(listOf(user, assistant), decoded.messages)
        assertEquals(summary, decoded.summary)
    }

    @Test
    fun `a missing summary stays missing`() {
        val encoded = SessionMemoryCodec.encode("session-1", MemoryState(emptyList(), summary = null))

        assertNull(encoded.memorySummary)
        assertNull(SessionMemoryCodec.decode(encoded).summary)
    }
}
