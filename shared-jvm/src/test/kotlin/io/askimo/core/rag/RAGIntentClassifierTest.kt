/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.message.Content
import dev.langchain4j.service.TokenStream
import io.askimo.core.config.AppConfig
import io.askimo.core.providers.ChatClient
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@AskimoTestHome
class RAGIntentClassifierTest {

    /** A [ChatClient] that returns a fixed [response] and records the last prompt it was sent. */
    private class FakeChatClient(private val response: String) : ChatClient {
        var lastPrompt: String? = null

        override fun sendMessageStreaming(userContents: List<Content>): TokenStream = throw UnsupportedOperationException("not used")

        override fun sendMessage(prompt: String): String {
            lastPrompt = prompt
            return response
        }
    }

    private fun classify(response: String): RagClassification {
        val classifier = RAGIntentClassifier(FakeChatClient(response))
        return runBlocking { classifier.classify("How do I handle my account payments?", emptyList()) }
    }

    @Test
    fun `parses the new labeled format with both rewrites present`() {
        val result = classify(
            """
            INTENT: RAG
            PARAPHRASE: What is the process for managing payments on my account?
            DOC_STYLE: Payment processing steps for account holders
            """.trimIndent(),
        )

        assertEquals(RAGIntent.RAG, result.intent)
        assertEquals("What is the process for managing payments on my account?", result.paraphrase)
        assertEquals("Payment processing steps for account holders", result.docStyle)
    }

    @Test
    fun `parses the labeled format with only a paraphrase present`() {
        val result = classify("INTENT: RAG\nPARAPHRASE: What is the retry policy?")

        assertEquals(RAGIntent.RAG, result.intent)
        assertEquals("What is the retry policy?", result.paraphrase)
        assertNull(result.docStyle)
    }

    @Test
    fun `parses the labeled format with only a doc-style rewrite present`() {
        val result = classify("INTENT: RAG\nDOC_STYLE: Retry and backoff policy")

        assertEquals(RAGIntent.RAG, result.intent)
        assertNull(result.paraphrase)
        assertEquals("Retry and backoff policy", result.docStyle)
    }

    @Test
    fun `parses the labeled format with neither rewrite present`() {
        val result = classify("INTENT: RAG")

        assertEquals(RAGIntent.RAG, result.intent)
        assertNull(result.paraphrase)
        assertNull(result.docStyle)
    }

    @Test
    fun `rewrites are ignored when the intent is not RAG`() {
        val result = classify("INTENT: SEARCH\nPARAPHRASE: should never surface\nDOC_STYLE: should never surface")

        assertEquals(RAGIntent.SEARCH, result.intent)
        assertNull(result.paraphrase)
        assertNull(result.docStyle)
    }

    @Test
    fun `legacy bare-word response still classifies with no rewrites`() {
        val result = classify("RAG")

        assertEquals(RAGIntent.RAG, result.intent)
        assertNull(result.paraphrase)
        assertNull(result.docStyle)
    }

    @Test
    fun `chatty non-compliant response without an INTENT label still falls back correctly`() {
        val result = classify("I'll classify this as **SEARCH** since it's a pattern query.")

        assertEquals(RAGIntent.SEARCH, result.intent)
        assertNull(result.paraphrase)
        assertNull(result.docStyle)
    }

    @Test
    fun `malformed response with no recognizable intent defaults to RAG with no rewrites`() {
        val result = classify("I'm not sure how to classify this one.")

        assertEquals(RAGIntent.RAG, result.intent)
        assertNull(result.paraphrase)
        assertNull(result.docStyle)
    }

    @Test
    fun `a classifier that throws still defaults to RAG with no rewrites`() = runBlocking {
        val throwingClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = throw UnsupportedOperationException("not used")
            override fun sendMessage(prompt: String): String = throw RuntimeException("provider unavailable")
        }
        val classifier = RAGIntentClassifier(throwingClient)

        val result = classifier.classify("anything", emptyList())

        assertEquals(RAGIntent.RAG, result.intent)
        assertNull(result.paraphrase)
        assertNull(result.docStyle)
    }

    @Test
    fun `prompt requests rewrites when query expansion is enabled (the default)`() {
        val chatClient = FakeChatClient("INTENT: RAG")
        val classifier = RAGIntentClassifier(chatClient)

        runBlocking { classifier.classify("How do I handle my account payments?", emptyList()) }

        assertTrue(chatClient.lastPrompt!!.contains("PARAPHRASE:"))
        assertTrue(chatClient.lastPrompt!!.contains("DOC_STYLE:"))
    }

    @Test
    fun `prompt omits rewrite instructions when query expansion is disabled`() {
        AppConfig.updateField("rag.queryExpansionEnabled", false)
        try {
            val chatClient = FakeChatClient("RAG")
            val classifier = RAGIntentClassifier(chatClient)

            runBlocking { classifier.classify("How do I handle my account payments?", emptyList()) }

            assertFalse(chatClient.lastPrompt!!.contains("PARAPHRASE:"))
            assertFalse(chatClient.lastPrompt!!.contains("DOC_STYLE:"))
            assertTrue(chatClient.lastPrompt!!.contains("Respond with exactly one word"))
        } finally {
            AppConfig.updateField("rag.queryExpansionEnabled", true)
        }
    }
}
