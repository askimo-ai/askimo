/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import io.askimo.core.chat.domain.SessionMemory
import io.askimo.core.context.MessageRole
import io.askimo.core.memory.TokenAwareSummarizingMemory.MemoryState
import io.askimo.core.util.JsonUtils.json
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock

/** Converts [MemoryState] to and from the [SessionMemory] row stored in the database. */
internal object SessionMemoryCodec {

    private val messagesSerializer = ListSerializer(MemoryMessage.serializer())

    /**
     * Serialize memory state to SessionMemory domain object for database storage.
     * System messages are excluded as they are instructions, not conversation history.
     */
    fun encode(sessionId: String, state: MemoryState): SessionMemory {
        val summaryJson = state.summary?.let { json.encodeToString(SessionConversationSummary.serializer(), it) }
        val conversationMessages = state.messages.filterNot { it.type == MessageRole.SYSTEM.value }

        return SessionMemory(
            sessionId = sessionId,
            memorySummary = summaryJson,
            memoryMessages = json.encodeToString(messagesSerializer, conversationMessages),
            lastUpdated = Clock.System.now(),
        )
    }

    /** Deserialize SessionMemory from database to MemoryState. */
    fun decode(sessionMemory: SessionMemory): MemoryState {
        val summary = sessionMemory.memorySummary?.let {
            json.decodeFromString(SessionConversationSummary.serializer(), it)
        }
        val messages = json.decodeFromString(messagesSerializer, sessionMemory.memoryMessages)
        return MemoryState(messages = messages, summary = summary)
    }
}
