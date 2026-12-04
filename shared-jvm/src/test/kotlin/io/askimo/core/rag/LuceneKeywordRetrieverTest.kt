/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.rag.query.Query
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@AskimoTestHome
class LuceneKeywordRetrieverTest {

    private val projectId = "test-project-keyword-retrieval"

    @BeforeEach
    fun setup() {
        LuceneIndexer.removeInstance(projectId)
    }

    @AfterEach
    fun tearDown() {
        LuceneIndexer.removeInstance(projectId)
    }

    private fun segment(fileName: String, text: String): TextSegment {
        val meta = Metadata()
        meta.put("file_name", fileName)
        return TextSegment.from(text, meta)
    }

    @Test
    fun `a match in file_name ranks above a match only in body content`() {
        val indexer = LuceneIndexer.getInstance(projectId)
        indexer.indexSegments(
            listOf(
                // term only in file_name
                segment("PaymentProcessor.kt", "This file has nothing special in its body."),
                // term only in body content
                segment("Utils.kt", "This file handles PaymentProcessor related logic in its body."),
            ),
        )

        val retriever = LuceneKeywordRetriever(projectId)
        val results = retriever.retrieve(Query.from("PaymentProcessor"))

        assertEquals(2, results.size)
        val topFileName = results.first().textSegment().metadata().getString("file_name")
        assertEquals(
            "PaymentProcessor.kt",
            topFileName,
            "expected the file_name match (2.5x boost) to rank above the body-only match",
        )
    }

    @Test
    fun `a camelCase query term matches an identifier split across subwords`() {
        val indexer = LuceneIndexer.getInstance(projectId)
        indexer.indexSegments(
            listOf(
                segment("consumer.kt", "class KafkaConsumerGroupFactory { /* ... */ }"),
            ),
        )

        val retriever = LuceneKeywordRetriever(projectId)
        val results = retriever.retrieve(Query.from("consumer"))

        assertTrue(results.isNotEmpty(), "expected a subword match via CodeAwareAnalyzer's WordDelimiterGraphFilter")
    }

    @Test
    fun `retrieve on a project with no index returns no results`() {
        val retriever = LuceneKeywordRetriever("nonexistent-project-${System.nanoTime()}")
        assertEquals(emptyList(), retriever.retrieve(Query.from("anything")))
    }
}
