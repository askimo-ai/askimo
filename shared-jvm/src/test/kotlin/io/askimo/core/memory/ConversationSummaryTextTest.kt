/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ConversationSummaryTextTest {

    @Test
    fun `merging into no summary returns the new one`() {
        val incoming = SessionConversationSummary(keyFacts = mapOf("a" to "1"))

        assertSame(incoming, mergeSessionSummaries(null, incoming, maxKeyFacts = 5, maxMainTopics = 5))
    }

    @Test
    fun `a fact seen again becomes the newest and the oldest facts are dropped`() {
        val existing = SessionConversationSummary(
            keyFacts = linkedMapOf("a" to "1", "b" to "2", "c" to "3"),
            mainTopics = listOf("kotlin", "gradle"),
            recentContext = "old",
        )
        val incoming = SessionConversationSummary(
            keyFacts = linkedMapOf("a" to "updated", "d" to "4"),
            mainTopics = listOf("gradle", "compose"),
            recentContext = "new",
        )

        val merged = mergeSessionSummaries(existing, incoming, maxKeyFacts = 3, maxMainTopics = 2)

        assertEquals(listOf("c" to "3", "a" to "updated", "d" to "4"), merged.keyFacts.toList())
        assertEquals(listOf("gradle", "compose"), merged.mainTopics)
        assertEquals("new", merged.recentContext)
    }

    @Test
    fun `a short basic summary lists every message`() {
        val messages = listOf(UserMessage.from("hello"), AiMessage.from("hi there"))

        val summary = buildBasicSummary(messages, maxLength = 1_000)

        assertEquals("Earlier conversation (2 messages):\n• USER: hello\n• AI: hi there\n", summary)
    }

    @Test
    fun `a long basic summary keeps the first and last two messages`() {
        val messages = (1..8).map { UserMessage.from("m$it") }

        val summary = buildBasicSummary(messages, maxLength = 1_000)

        val lines = summary.lines().filter { it.isNotEmpty() }
        assertEquals(
            listOf(
                "Earlier conversation (8 messages):",
                "• USER: m1",
                "• USER: m2",
                "• USER: m7",
                "• USER: m8",
                "... (4 more messages)",
            ),
            lines,
        )
    }

    @Test
    fun `basic summary truncates long messages and respects the max length`() {
        val summary = buildBasicSummary(listOf(UserMessage.from("x".repeat(200))), maxLength = 1_000)

        assertTrue(summary.contains("• USER: ${"x".repeat(150)}...\n"))
        assertEquals(20, buildBasicSummary(listOf(UserMessage.from("x".repeat(200))), maxLength = 20).length)
    }

    @Test
    fun `conversation text leaves out system messages`() {
        val text = buildConversationText(
            listOf(SystemMessage.from("be nice"), UserMessage.from("hello"), AiMessage.from("hi")),
        )

        assertEquals("USER: hello\n\nAI: hi\n\n", text)
    }

    @Test
    fun `structured summary message only shows the sections that have content`() {
        val onlyTopics = buildStructuredSummaryMessage(SessionConversationSummary(mainTopics = listOf("kotlin", "gradle")))

        assertTrue(onlyTopics.contains("Main Topics: kotlin, gradle"))
        assertFalse(onlyTopics.contains("Key Facts:"))
        assertFalse(onlyTopics.contains("Recent Context:"))

        val full = buildStructuredSummaryMessage(
            SessionConversationSummary(keyFacts = mapOf("lang" to "Kotlin"), recentContext = "fixing detekt"),
        )

        assertTrue(full.contains("Key Facts:\n  • lang: Kotlin\n"))
        assertTrue(full.contains("Recent Context:\nfixing detekt\n"))
    }

    @Test
    fun `basic summary message wraps the summary with instructions`() {
        assertEquals(
            "Previous conversation summary:\nearlier stuff\n\nContinue the conversation below with this context in mind.",
            buildBasicSummaryMessage("earlier stuff"),
        )
    }
}
