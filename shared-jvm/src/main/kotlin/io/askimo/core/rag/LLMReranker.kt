/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content
import io.askimo.core.logging.logger
import io.askimo.core.providers.ChatClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.milliseconds

/**
 * Opt-in [Reranker] that asks [chatClient] to reorder the top
 * [topNToConsider] fused candidates by relevance to the query, in a single extra LLM call.
 *
 * Fails open on any error (timeout, malformed response, exception) — a broken reranker must
 * never block retrieval, so [rerank] always returns a complete, valid ordering of [candidates]
 * (falling back to the original RRF order when the model's response can't be trusted).
 */
class LLMReranker(
    private val chatClient: ChatClient,
    private val topNToConsider: Int = 20,
    private val timeoutMs: Long = 5000,
) : Reranker {
    private val log = logger<LLMReranker>()

    override suspend fun rerank(query: String, candidates: List<Content>): List<Content> {
        if (candidates.size <= 1) return candidates
        val considered = candidates.take(topNToConsider)
        val prompt = buildPrompt(query, considered)
        return try {
            val response = withTimeout(timeoutMs.milliseconds) { chatClient.sendMessage(prompt) }
            val order = parseOrder(response, considered.size)
            val reranked = order.mapNotNull { idx -> considered.getOrNull(idx) }
            // Safety net: a malformed/partial response must never silently drop candidates —
            // append anything the parsed order missed, in original (RRF) order.
            val covered = reranked.toSet()
            buildList {
                addAll(reranked)
                considered.filterNotTo(this) { it in covered }
                addAll(candidates.drop(this@LLMReranker.topNToConsider))
            }
        } catch (e: Exception) {
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            // Still active => it was our withTimeout() expiring, handled below like any other failure.
            log.warn("LLM rerank failed: ${e.message ?: e.javaClass.simpleName}. Falling back to original order", e)
            candidates
        }
    }

    private fun buildPrompt(query: String, candidates: List<Content>): String = buildString {
        appendLine("Rank these ${candidates.size} passages by relevance to the query.")
        appendLine("Respond with ONLY a comma-separated list of indices (0-based), most relevant first.")
        appendLine("Query: $query")
        candidates.forEachIndexed { i, c -> appendLine("[$i] ${c.textSegment().text().take(300)}") }
    }

    private fun parseOrder(response: String, expectedSize: Int): List<Int> = Regex("""\d+""").findAll(response).map { it.value.toInt() }
        .filter { it in 0 until expectedSize }
        .distinct()
        .toList()
}
