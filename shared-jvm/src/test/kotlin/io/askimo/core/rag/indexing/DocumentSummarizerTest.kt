/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import dev.langchain4j.data.message.Content
import dev.langchain4j.service.TokenStream
import io.askimo.core.providers.ChatClient
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocumentSummarizerTest {

    /** A [ChatClient] whose [sendMessage] returns a fixed response. */
    private class FakeChatClient(
        private val response: String,
    ) : ChatClient {
        var lastPrompt: String? = null

        override fun sendMessageStreaming(userContents: List<Content>): TokenStream = throw UnsupportedOperationException("not used")

        override fun sendMessage(prompt: String): String {
            lastPrompt = prompt
            return response
        }
    }

    @Test
    fun `summarizes a document via the chat client`() = runBlocking {
        val chatClient = FakeChatClient(" This file configures the build. ")
        val summarizer = DocumentSummarizer(chatClient)

        val summary = summarizer.summarize("build.gradle.kts", "plugins { kotlin(\"jvm\") }")

        assertEquals("This file configures the build.", summary)
        assertTrue(chatClient.lastPrompt!!.contains("build.gradle.kts"))
    }

    @Test
    fun `truncates very long documents before prompting`() = runBlocking {
        val chatClient = FakeChatClient("short summary")
        val summarizer = DocumentSummarizer(chatClient)

        val hugeText = "x".repeat(50_000)
        summarizer.summarize("big.txt", hugeText)

        // Prompt must bound the excerpt length — not forward the entire 50,000-char document.
        assertTrue(chatClient.lastPrompt!!.length < 10_000)
    }

    @Test
    fun `falls back to a raw excerpt when the chat client fails`() = runBlocking {
        val failingClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = throw UnsupportedOperationException("not used")
            override fun sendMessage(prompt: String): String = throw RuntimeException("provider unavailable")
        }
        val summarizer = DocumentSummarizer(failingClient)

        val summary = summarizer.summarize("notes.txt", "Some important notes about the project.")

        assertEquals("Some important notes about the project.", summary)
    }
}
