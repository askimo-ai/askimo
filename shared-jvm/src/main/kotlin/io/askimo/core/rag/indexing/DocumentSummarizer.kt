/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import io.askimo.core.logging.logger
import io.askimo.core.providers.ChatClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds

/**
 * Generates a short, LLM-written summary of a document — the text embedded into Tier 1's
 * [io.askimo.core.rag.DocumentSummaryStore] (see `rag.md` Section 1b) and, when
 * `AppConfig.rag.contextualChunkSummaries` is enabled, also prefixed onto that document's
 * chunk embeddings (Section 2). One summary serves both purposes — never summarized twice.
 */
class DocumentSummarizer(
    private val summaryChatClient: ChatClient,
) {
    private val log = logger<DocumentSummarizer>()

    companion object {
        /** Bounds prompt cost for long documents — the opening/intro is a reasonable proxy
         *  for "what is this document about" for routing purposes. */
        private const val MAX_INPUT_CHARS = 6000
        private const val SUMMARIZATION_TIMEOUT_SECONDS = 20L
    }

    /**
     * One short LLM call summarizing [fullText] (truncated to [MAX_INPUT_CHARS]) for
     * [fileName]. Falls back to a trivial truncation of the document itself if the LLM call
     * fails or times out, so indexing never blocks on a flaky summarizer call.
     */
    suspend fun summarize(fileName: String, fullText: String): String {
        val excerpt = fullText.take(MAX_INPUT_CHARS)
        return try {
            withTimeout(SUMMARIZATION_TIMEOUT_SECONDS.seconds) {
                val prompt = buildPrompt(fileName, excerpt)
                summaryChatClient.sendMessage(prompt).trim()
            }
        } catch (e: Exception) {
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            // Still active => it was our withTimeout() expiring, handled below like any other failure.
            log.warn("Document summarization failed for {}, falling back to a raw excerpt: {}", fileName, e.message)
            excerpt.take(500)
        }
    }

    private fun buildPrompt(fileName: String, excerpt: String): String = """
        Summarize the following document in 2-4 sentences. Focus on what the document is
        about and what questions it could answer — this summary is used to route search
        queries to the right document, not as a replacement for reading it.

        File: $fileName

        Document content:
        $excerpt

        Summary:
    """.trimIndent()
}
