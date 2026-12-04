/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.rag.content.Content
import dev.langchain4j.service.TokenStream
import io.askimo.core.providers.ChatClient
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import dev.langchain4j.data.message.Content as ChatContent

class LLMRerankerTest {

    /** A [ChatClient] whose [sendMessage] returns a fixed [response], or throws [toThrow] if set. */
    private class FakeChatClient(private val response: String = "", private val toThrow: Exception? = null) : ChatClient {
        override fun sendMessageStreaming(userContents: List<ChatContent>): TokenStream = throw UnsupportedOperationException("not used")

        override fun sendMessage(prompt: String): String {
            toThrow?.let { throw it }
            return response
        }
    }

    private fun content(name: String): Content = Content.from(TextSegment.from(name, Metadata.from(mapOf("file_path" to "$name.txt"))))

    private fun texts(contents: List<Content>) = contents.map { it.textSegment().text() }

    @Test
    fun `reorders candidates per a valid response`() {
        val candidates = listOf(content("a"), content("b"), content("c"))
        val reranker = LLMReranker(FakeChatClient("2,0,1"))

        val result = runBlocking { reranker.rerank("q", candidates) }

        assertEquals(listOf("c", "a", "b"), texts(result))
    }

    @Test
    fun `appends candidates missing from a partial order without dropping any`() {
        val candidates = listOf(content("a"), content("b"), content("c"))
        val reranker = LLMReranker(FakeChatClient("2"))

        val result = runBlocking { reranker.rerank("q", candidates) }

        assertEquals(listOf("c", "a", "b"), texts(result))
    }

    @Test
    fun `fails open to the original order on a malformed response`() {
        val candidates = listOf(content("a"), content("b"), content("c"))
        val reranker = LLMReranker(FakeChatClient("I cannot help with that."))

        val result = runBlocking { reranker.rerank("q", candidates) }

        assertEquals(listOf("a", "b", "c"), texts(result))
    }

    @Test
    fun `fails open to the original order when the model call throws (simulating a timeout)`() {
        val candidates = listOf(content("a"), content("b"), content("c"))
        val reranker = LLMReranker(FakeChatClient(toThrow = RuntimeException("simulated timeout")))

        val result = runBlocking { reranker.rerank("q", candidates) }

        assertEquals(listOf("a", "b", "c"), texts(result))
    }

    @Test
    fun `does not call the model for 0 or 1 candidates`() {
        val reranker = LLMReranker(FakeChatClient("unused"))

        assertEquals(emptyList(), runBlocking { reranker.rerank("q", emptyList()) })
        assertEquals(listOf("a"), texts(runBlocking { reranker.rerank("q", listOf(content("a"))) }))
    }

    @Test
    fun `only reorders the top N considered, appending the remainder unchanged`() {
        val candidates = (1..5).map { content("c$it") }
        // topNToConsider=3: candidate order should be reversed within the considered window,
        // candidates beyond it (c4, c5) appended untouched in original order.
        val reranker = LLMReranker(FakeChatClient("2,1,0"), topNToConsider = 3)

        val result = runBlocking { reranker.rerank("q", candidates) }

        assertEquals(listOf("c3", "c2", "c1", "c4", "c5"), texts(result))
    }
}
