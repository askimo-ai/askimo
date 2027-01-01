/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ToolCallUnitsTest {

    private fun toolCall(id: String): AiMessage = AiMessage.from(
        ToolExecutionRequest.builder().id(id).name("search").arguments("{}").build(),
    )

    private fun toolResult(id: String): ToolExecutionResultMessage = ToolExecutionResultMessage.from(id, "search", "result $id")

    @Test
    fun `tool results stay attached to the unit before them`() {
        val user = UserMessage.from("find it")
        val call = toolCall("1")
        val result1 = toolResult("1")
        val result2 = toolResult("1b")
        val answer = AiMessage.from("found")

        val units = groupIntoToolCallUnits(listOf(user, call, result1, result2, answer))

        assertEquals(listOf(listOf(user), listOf(call, result1, result2), listOf(answer)), units)
    }

    @Test
    fun `a leading tool result starts its own unit`() {
        val orphan = toolResult("1")

        assertEquals(listOf(listOf<ChatMessage>(orphan)), groupIntoToolCallUnits(listOf(orphan)))
    }

    @Test
    fun `selection takes the oldest fraction of unprotected units`() {
        val messages = (1..10).map { UserMessage.from("m$it") }

        val selected = selectMessagesToSummarize(messages, protectedUnits = 4, pruneFraction = 0.5)

        assertEquals(messages.take(3), selected)
    }

    @Test
    fun `selection takes at least one unit when any is unprotected`() {
        val messages = (1..3).map { UserMessage.from("m$it") }

        val selected = selectMessagesToSummarize(messages, protectedUnits = 2, pruneFraction = 0.1)

        assertEquals(messages.take(1), selected)
    }

    @Test
    fun `selection never splits a tool call from its result`() {
        val call = toolCall("1")
        val result = toolResult("1")
        val messages = listOf(call, result, AiMessage.from("a"), UserMessage.from("b"))

        val selected = selectMessagesToSummarize(messages, protectedUnits = 2, pruneFraction = 0.1)

        assertEquals(listOf<ChatMessage>(call, result), selected)
    }

    @Test
    fun `when every unit is protected only the fallback selects everything`() {
        val messages = (1..3).map { UserMessage.from("m$it") }

        assertTrue(selectMessagesToSummarize(messages, protectedUnits = 6, pruneFraction = 0.65).isEmpty())
        assertEquals(
            messages,
            selectMessagesToSummarize(messages, protectedUnits = 6, pruneFraction = 0.65, summarizeAllWhenAllProtected = true),
        )
    }

    @Test
    fun `finalized turns lose their tool round-trip while an unfinished turn keeps it`() {
        val firstUser = UserMessage.from("q1")
        val firstAnswer = AiMessage.from("a1")
        val secondUser = UserMessage.from("q2")
        val pendingCall = toolCall("2")
        val pendingResult = toolResult("2")
        val history = listOf(firstUser, toolCall("1"), toolResult("1"), firstAnswer, secondUser, pendingCall, pendingResult)

        val pruned = pruneFinalizedToolCallUnits(history)

        assertEquals(listOf(firstUser, firstAnswer, secondUser, pendingCall, pendingResult), pruned)
        assertEquals(pruned, pruneFinalizedToolCallUnits(pruned))
    }

    @Test
    fun `pruning an empty history returns it unchanged`() {
        val empty = emptyList<ChatMessage>()

        assertSame(empty, pruneFinalizedToolCallUnits(empty))
    }

    @Test
    fun `current turn pruning only touches messages from the turn start`() {
        val oldCall = toolCall("0")
        val oldResult = toolResult("0")
        val user = UserMessage.from("q")
        val answer = AiMessage.from("a")
        val messages = mutableListOf(oldCall, oldResult, user, toolCall("1"), toolResult("1"), answer)

        val removed = pruneCurrentTurnIfFinalized(messages, turnStart = 2)

        assertEquals(2, removed)
        assertEquals(listOf(oldCall, oldResult, user, answer), messages)
    }

    @Test
    fun `current turn pruning does nothing without a terminal answer or with a bad start`() {
        val messages = mutableListOf(UserMessage.from("q"), toolCall("1"), toolResult("1"))
        val snapshot = messages.toList()

        assertEquals(0, pruneCurrentTurnIfFinalized(messages, turnStart = 0))
        assertEquals(0, pruneCurrentTurnIfFinalized(messages, turnStart = 5))
        assertEquals(snapshot, messages)
    }
}
