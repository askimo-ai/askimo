/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.rag.query.Query
import dev.langchain4j.service.TokenStream
import io.askimo.core.config.AppConfig
import io.askimo.core.providers.ChatClient
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import dev.langchain4j.data.message.Content as LcMessageContent

@AskimoTestHome
class RAGContentProcessorTest {

    private fun kotlinSearch(term: String, paths: List<Path>): String {
        val processor = RAGContentProcessor(CountingRetriever(), FakeClassifierClient("INTENT: RAG"))
        val method = RAGContentProcessor::class.java.getDeclaredMethod("kotlinSearch", String::class.java, List::class.java)
        method.isAccessible = true
        return method.invoke(processor, term, paths.map { it.toString() }) as String
    }

    @Test
    fun `kotlin search skips missing binary and oversized files and preserves root order`(@TempDir dir: Path) {
        val first = Files.writeString(dir.resolve("first.txt"), "skip\nNeedle here\n")
        val binary = Files.write(dir.resolve("binary.txt"), "needle\u0000".toByteArray())
        val large = Files.writeString(dir.resolve("large.txt"), "needle" + "x".repeat(1_048_576))
        val second = Files.writeString(dir.resolve("second.txt"), "NEEDLE again")

        assertEquals(
            "${first.toAbsolutePath()}:2: Needle here\n${second.toAbsolutePath()}:1: NEEDLE again",
            kotlinSearch("needle", listOf(dir.resolve("missing"), first, binary, large, second)),
        )
    }

    @Test
    fun `kotlin search applies one character budget across roots and keeps an oversized last match`(@TempDir dir: Path) {
        val first = Files.writeString(dir.resolve("first.txt"), "hit\nhit")
        val longLine = "hit" + "x".repeat(8_000)
        val longFile = Files.writeString(dir.resolve("long.txt"), "$longLine\nhit")
        assertEquals(
            "${first.toAbsolutePath()}:1: hit\n${first.toAbsolutePath()}:2: hit\n${longFile.toAbsolutePath()}:1: $longLine",
            kotlinSearch("hit", listOf(first, longFile)),
        )
    }

    /** A [ChatClient] whose classifier [sendMessage] always returns a fixed response,
     *  regardless of the prompt — used to drive [RAGIntentClassifier] deterministically. */
    private class FakeClassifierClient(private val response: String) : ChatClient {
        override fun sendMessageStreaming(userContents: List<LcMessageContent>): TokenStream = throw UnsupportedOperationException("not used")
        override fun sendMessage(prompt: String): String = response
    }

    /** A [ContentRetriever] that counts how many times (and with which query text) it was
     *  invoked, returning one chunk per distinct query so results remain visible after fusion. */
    private class CountingRetriever : ContentRetriever {
        val seenQueries = mutableListOf<Query>()
        override fun retrieve(query: Query): List<Content> {
            seenQueries += query
            return listOf(Content.from(query.text()))
        }
    }

    private fun hybridDelegate(vector: CountingRetriever) = HybridContentRetriever(
        vectorRetriever = vector,
        keywordRetriever = ContentRetriever { emptyList() },
        maxResults = 10,
        k = 60,
    )

    @Test
    fun `both rewrites present expands the vector leg to the original plus both variants`() {
        val vector = CountingRetriever()
        val processor = RAGContentProcessor(
            delegate = hybridDelegate(vector),
            classifierChatClient = FakeClassifierClient(
                "INTENT: RAG\nPARAPHRASE: reworded question\nDOC_STYLE: declarative topic phrase",
            ),
        )

        processor.retrieve(Query.from("original question"))

        assertEquals(listOf("original question", "reworded question", "declarative topic phrase"), vector.seenQueries.map { it.text() })
    }

    @Test
    fun `no rewrites present issues only the original query`() {
        val vector = CountingRetriever()
        val processor = RAGContentProcessor(
            delegate = hybridDelegate(vector),
            classifierChatClient = FakeClassifierClient("INTENT: RAG"),
        )

        processor.retrieve(Query.from("original question"))

        assertEquals(listOf("original question"), vector.seenQueries.map { it.text() })
    }

    @Test
    fun `query expansion disabled issues only the original query even if the classifier returns rewrites`() {
        AppConfig.updateField("rag.queryExpansionEnabled", false)
        try {
            val vector = CountingRetriever()
            val processor = RAGContentProcessor(
                delegate = hybridDelegate(vector),
                classifierChatClient = FakeClassifierClient(
                    "INTENT: RAG\nPARAPHRASE: reworded question\nDOC_STYLE: declarative topic phrase",
                ),
            )

            processor.retrieve(Query.from("original question"))

            assertEquals(listOf("original question"), vector.seenQueries.map { it.text() })
        } finally {
            AppConfig.updateField("rag.queryExpansionEnabled", true)
        }
    }

    @Test
    fun `variant count is capped by queryExpansionVariants`() {
        AppConfig.updateField("rag.queryExpansionVariants", 1)
        try {
            val vector = CountingRetriever()
            val processor = RAGContentProcessor(
                delegate = hybridDelegate(vector),
                classifierChatClient = FakeClassifierClient(
                    "INTENT: RAG\nPARAPHRASE: reworded question\nDOC_STYLE: declarative topic phrase",
                ),
            )

            processor.retrieve(Query.from("original question"))

            assertEquals(listOf("original question", "reworded question"), vector.seenQueries.map { it.text() })
        } finally {
            AppConfig.updateField("rag.queryExpansionVariants", 2)
        }
    }

    @Test
    fun `a non-hybrid delegate falls back to a single retrieve call even with rewrites present`() {
        val callCount = AtomicInteger(0)
        val stubDelegate = ContentRetriever { query ->
            callCount.incrementAndGet()
            listOf(Content.from(query.text()))
        }
        val processor = RAGContentProcessor(
            delegate = stubDelegate,
            classifierChatClient = FakeClassifierClient(
                "INTENT: RAG\nPARAPHRASE: reworded question\nDOC_STYLE: declarative topic phrase",
            ),
        )

        val results = processor.retrieve(Query.from("original question"))

        assertEquals(1, callCount.get())
        assertEquals(listOf("original question"), results.map { it.textSegment().text() })
    }
}
