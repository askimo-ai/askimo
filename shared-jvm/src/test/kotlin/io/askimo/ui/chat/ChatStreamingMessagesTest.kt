/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatStreamingMessagesTest {

    private val streaming = aiMessage(id = null, content = "partial")

    @Test
    fun `insert replaces a trailing AI message or appends after a user message`() {
        assertEquals(listOf(userMessage("u"), streaming), ChatStreamingMessages.insert(listOf(userMessage("u")), streaming, null))
        assertEquals(
            listOf(userMessage("u"), streaming),
            ChatStreamingMessages.insert(listOf(userMessage("u"), aiMessage(null, "old")), streaming, null),
        )
    }

    @Test
    fun `insert in retry mode places the bubble right after the outdated reply`() {
        val messages = listOf(userMessage("u1"), aiMessage("a1"), userMessage("u2"))

        assertEquals(listOf(userMessage("u1"), aiMessage("a1"), streaming, userMessage("u2")), ChatStreamingMessages.insert(messages, streaming, 2))
    }

    @Test
    fun `upsert in retry mode updates the existing bubble instead of adding another`() {
        val messages = listOf(userMessage("u1"), aiMessage("a1"), aiMessage(null, "old"), userMessage("u2"))
        val updated = aiMessage(null, "new")

        assertEquals(listOf(userMessage("u1"), aiMessage("a1"), updated, userMessage("u2")), ChatStreamingMessages.upsert(messages, updated, 2))
    }

    @Test
    fun `upsert in retry mode inserts when the slot holds a saved message`() {
        val messages = listOf(userMessage("u1"), aiMessage("a1"))

        assertEquals(listOf(userMessage("u1"), streaming, aiMessage("a1")), ChatStreamingMessages.upsert(messages, streaming, 1))
    }

    @Test
    fun `replaceWithSaved in retry mode swaps the temporary bubble in place`() {
        val messages = listOf(userMessage("u1"), aiMessage("a1"), streaming, userMessage("u2"))

        assertEquals(
            listOf(userMessage("u1"), aiMessage("a1"), aiMessage("saved"), userMessage("u2")),
            ChatStreamingMessages.replaceWithSaved(messages, aiMessage("saved"), 2),
        )
    }

    @Test
    fun `replaceWithSaved in retry mode falls back to the last AI message, then to appending`() {
        assertEquals(
            listOf(userMessage("u1"), aiMessage("saved"), userMessage("u2")),
            ChatStreamingMessages.replaceWithSaved(listOf(userMessage("u1"), aiMessage("a1"), userMessage("u2")), aiMessage("saved"), 2),
        )
        assertEquals(listOf(userMessage("u1"), aiMessage("saved")), ChatStreamingMessages.replaceWithSaved(listOf(userMessage("u1")), aiMessage("saved"), 1))
    }

    @Test
    fun `replaceTemporary swaps the last temporary bubble or appends`() {
        assertEquals(listOf(userMessage("u"), aiMessage("failed")), ChatStreamingMessages.replaceTemporary(listOf(userMessage("u"), streaming), aiMessage("failed")))
        assertEquals(listOf(userMessage("u"), aiMessage("failed")), ChatStreamingMessages.replaceTemporary(listOf(userMessage("u")), aiMessage("failed")))
    }

    @Test
    fun `markOutdatedFrom marks the index and everything after it`() {
        val messages = listOf(userMessage("u1"), aiMessage("a1"), userMessage("u2"))

        val result = ChatStreamingMessages.markOutdatedFrom(messages, 1)

        assertEquals(listOf(false, true, true), result.map { it.isOutdated })
        assertSame(messages, ChatStreamingMessages.markOutdatedFrom(messages, -1))
    }

    @Test
    fun `hasPlaceholder only counts temporary AI messages`() {
        assertTrue(ChatStreamingMessages.hasPlaceholder(listOf(userMessage("u"), streaming)))
        assertFalse(ChatStreamingMessages.hasPlaceholder(listOf(userMessage("u"), aiMessage("a"))))
    }
}
