/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage

/** True if [message] is a turn's terminal [AiMessage] — a real answer, no pending tool calls. */
internal fun isTerminalAnswer(message: ChatMessage): Boolean = message is AiMessage && !message.hasToolExecutionRequests()

/** True if [message] is part of a tool-call round-trip (tool-call [AiMessage] or [ToolExecutionResultMessage]). */
internal fun isToolCallUnitMember(message: ChatMessage): Boolean = message is ToolExecutionResultMessage || (message is AiMessage && message.hasToolExecutionRequests())

/**
 * Groups [messages] into atomic "tool-call units": a [ToolExecutionResultMessage] always
 * stays attached to the immediately preceding unit. Mirrors
 * [io.askimo.core.providers.ChatRequestTransformers]'s private `groupIntoToolCallUnits` —
 * duplicated here (rather than shared) since the two live in different packages and this
 * copy only needs to protect summarization pruning, not request-time truncation.
 *
 * Without this, slicing conversation history by a raw message count (as summarization
 * pruning used to do) can cut between an assistant `tool_use` AiMessage and its matching
 * ToolExecutionResultMessage — pruning the AiMessage while leaving the
 * ToolExecutionResultMessage behind as the new oldest message. Anthropic then rejects the
 * next request with "unexpected tool_use_id found in tool_result blocks ... must have a
 * corresponding tool_use block in the previous message."
 */
internal fun groupIntoToolCallUnits(messages: List<ChatMessage>): List<List<ChatMessage>> {
    val groups = mutableListOf<MutableList<ChatMessage>>()
    for (msg in messages) {
        if (msg is ToolExecutionResultMessage && groups.isNotEmpty()) {
            groups.last().add(msg)
        } else {
            groups.add(mutableListOf(msg))
        }
    }
    return groups
}

/**
 * Picks the oldest messages to summarize, never splitting a tool-call unit (see
 * [groupIntoToolCallUnits]). The last [protectedUnits] units are always kept verbatim; of the
 * remaining candidate units, [pruneFraction] (at least one) are selected, oldest first.
 *
 * When every unit is protected the result is empty, unless [summarizeAllWhenAllProtected] is
 * set — the error fallback uses that to still free memory when nothing else can be pruned.
 */
internal fun selectMessagesToSummarize(
    conversationMessages: List<ChatMessage>,
    protectedUnits: Int,
    pruneFraction: Double,
    summarizeAllWhenAllProtected: Boolean = false,
): List<ChatMessage> {
    val units = groupIntoToolCallUnits(conversationMessages)
    val candidateUnits = (units.size - protectedUnits).coerceAtLeast(0)
    val minimumUnits = when {
        candidateUnits > 0 -> 1
        summarizeAllWhenAllProtected -> units.size
        else -> 0
    }
    val unitsToSummarize = (candidateUnits * pruneFraction).toInt().coerceAtLeast(minimumUnits)
    return units.take(unitsToSummarize).flatten()
}

/**
 * Returns [source] with every *finalized* tool-call round-trip collapsed away.
 *
 * A turn's tool-call [AiMessage]s/[ToolExecutionResultMessage]s become redundant once it
 * has a terminal [AiMessage] (the answer already captures what the model needed). A turn
 * still mid tool-call loop is left untouched — a `tool_use`/`tool_result` pair must never be
 * split (see [groupIntoToolCallUnits]). The audit `ChatMessage` table is unaffected either way.
 *
 * Turns are delimited by [UserMessage] and pruned independently. Pure and idempotent. Used
 * for the one-time whole-history sweep on import; adding a message uses the cheaper
 * tail-anchored [pruneCurrentTurnIfFinalized] instead.
 */
internal fun pruneFinalizedToolCallUnits(source: List<ChatMessage>): List<ChatMessage> {
    if (source.isEmpty()) return source

    val result = ArrayList<ChatMessage>(source.size)
    var turnStart = 0

    fun flushTurn(endExclusive: Int) {
        val turn = source.subList(turnStart, endExclusive)
        if (turn.any(::isTerminalAnswer)) {
            turn.filterNotTo(result, ::isToolCallUnitMember)
        } else {
            result.addAll(turn)
        }
    }

    for (index in source.indices) {
        if (index != turnStart && source[index] is UserMessage) {
            flushTurn(index)
            turnStart = index
        }
    }
    flushTurn(source.size)

    return result
}

/**
 * Tail-anchored counterpart to [pruneFinalizedToolCallUnits]. Prunes only the current turn —
 * [messages] from [turnStart] to the end — in place, instead of rescanning the whole history.
 * The caller must hold any lock guarding [messages].
 *
 * @return the number of messages removed, so the caller can tell that the in-memory state
 *   changed even when the triggering terminal [AiMessage] itself has blank text (e.g. an
 *   image-only response) and would otherwise not be persisted.
 */
internal fun pruneCurrentTurnIfFinalized(messages: MutableList<ChatMessage>, turnStart: Int): Int {
    if (turnStart !in messages.indices) return 0
    val hasTerminalAnswer = (turnStart until messages.size).any { isTerminalAnswer(messages[it]) }
    if (!hasTerminalAnswer) return 0

    var removed = 0
    for (idx in messages.size - 1 downTo turnStart) {
        if (isToolCallUnitMember(messages[idx])) {
            messages.removeAt(idx)
            removed++
        }
    }
    return removed
}
