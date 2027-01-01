/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.ChatMessageType

private const val BASIC_SUMMARY_FULL_LIST_LIMIT = 6
private const val BASIC_SUMMARY_EDGE_MESSAGES = 2
private const val BASIC_SUMMARY_MESSAGE_PREVIEW_CHARS = 150

/**
 * Merges [incoming] into [existing]. Key facts use LRU-by-relevance: a fact seen again moves to
 * the newest position, and the oldest facts are dropped beyond [maxKeyFacts]. Topics are
 * de-duplicated and capped to the [maxMainTopics] most recently observed. The recent context
 * always comes from [incoming].
 */
internal fun mergeSessionSummaries(
    existing: SessionConversationSummary?,
    incoming: SessionConversationSummary,
    maxKeyFacts: Int,
    maxMainTopics: Int,
): SessionConversationSummary {
    if (existing == null) return incoming

    val mergedFacts = LinkedHashMap<String, String>(existing.keyFacts)
    incoming.keyFacts.forEach { (k, v) ->
        mergedFacts.remove(k)
        mergedFacts[k] = v
    }
    val cappedFacts = if (mergedFacts.size > maxKeyFacts) {
        mergedFacts.entries
            .drop(mergedFacts.size - maxKeyFacts)
            .associate { it.toPair() }
    } else {
        mergedFacts.toMap()
    }

    val mergedTopics = (existing.mainTopics + incoming.mainTopics)
        .distinct()
        .takeLast(maxMainTopics)

    return SessionConversationSummary(
        keyFacts = cappedFacts,
        mainTopics = mergedTopics,
        recentContext = incoming.recentContext,
    )
}

/**
 * Builds a basic extractive summary (no AI required) of [messages]: all of them when there are
 * few, otherwise the first and last two, each truncated, capped at [maxLength] characters.
 */
internal fun buildBasicSummary(messages: List<ChatMessage>, maxLength: Int): String = buildString {
    append("Earlier conversation (${messages.size} messages):\n")

    val keyMessages = if (messages.size <= BASIC_SUMMARY_FULL_LIST_LIMIT) {
        messages
    } else {
        messages.take(BASIC_SUMMARY_EDGE_MESSAGES) + messages.takeLast(BASIC_SUMMARY_EDGE_MESSAGES)
    }

    keyMessages.forEach { message ->
        val text = message.getTextContent()
        val truncated = if (text.length > BASIC_SUMMARY_MESSAGE_PREVIEW_CHARS) {
            text.take(BASIC_SUMMARY_MESSAGE_PREVIEW_CHARS) + "..."
        } else {
            text
        }
        appendLine("• ${message.type()}: $truncated")
    }

    if (messages.size > BASIC_SUMMARY_FULL_LIST_LIMIT) {
        appendLine("... (${messages.size - BASIC_SUMMARY_EDGE_MESSAGES * 2} more messages)")
    }
}.take(maxLength)

/**
 * Build conversation text from messages for AI summarization.
 * Only includes User and AI messages, excluding system messages as they are instructions.
 * Base64 image data is stripped and replaced with placeholders.
 */
internal fun buildConversationText(messages: List<ChatMessage>): String = buildString {
    messages.filterNot { it.type() == ChatMessageType.SYSTEM }.forEach { message ->
        appendLine("${message.type()}: ${MemoryMessage.stripBase64Images(message.getTextContent())}")
        appendLine()
    }
}

/** System prompt text that carries a structured [summary] into the next request. */
internal fun buildStructuredSummaryMessage(summary: SessionConversationSummary): String = buildString {
    appendLine("=== CONVERSATION CONTEXT ===")
    appendLine()

    if (summary.keyFacts.isNotEmpty()) {
        appendLine("Key Facts:")
        summary.keyFacts.forEach { (key, value) ->
            appendLine("  • $key: $value")
        }
        appendLine()
    }

    if (summary.mainTopics.isNotEmpty()) {
        appendLine("Main Topics: ${summary.mainTopics.joinToString(", ")}")
        appendLine()
    }

    if (summary.recentContext.isNotBlank()) {
        appendLine("Recent Context:")
        appendLine(summary.recentContext)
        appendLine()
    }

    appendLine("Continue the conversation below with this context in mind.")
}

/** System prompt text that carries a basic (non-AI) [summary] into the next request. */
internal fun buildBasicSummaryMessage(summary: String): String = """
    |Previous conversation summary:
    |$summary
    |
    |Continue the conversation below with this context in mind.
""".trimMargin()
