/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.output.Response
import dev.langchain4j.rag.content.Content
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class MaximalMarginalRelevanceSelectorTest {

    /** A fake [EmbeddingModel] returning a fixed vector per text (keyed by [TextSegment.text]),
     *  and recording whether/how many texts it was asked to embed. */
    private class FakeEmbeddingModel(private val vectors: Map<String, FloatArray>) : EmbeddingModel {
        var embedAllCallCount = 0
            private set

        override fun embedAll(textSegments: List<TextSegment>): Response<List<Embedding>> {
            embedAllCallCount++
            return Response.from(textSegments.map { Embedding.from(vectors.getValue(it.text())) })
        }
    }

    private fun content(name: String, filePath: String): Content = Content.from(
        TextSegment.from(name, Metadata.from(mapOf("file_path" to filePath))),
    )

    @Test
    fun `fast path skips re-embedding when every candidate is from a distinct file`() {
        val model = FakeEmbeddingModel(emptyMap())
        val selector = MaximalMarginalRelevanceSelector(model)
        val candidates = listOf(content("a", "a.txt"), content("b", "b.txt"), content("c", "c.txt"), content("d", "d.txt"))

        val result = selector.select("query", candidates, k = 2)

        assertEquals(listOf("a", "b"), result.map { it.textSegment().text() })
        assertEquals(0, model.embedAllCallCount)
    }

    @Test
    fun `returns candidates unchanged when already at or below k`() {
        val model = FakeEmbeddingModel(emptyMap())
        val selector = MaximalMarginalRelevanceSelector(model)
        val candidates = listOf(content("a", "same.txt"), content("b", "same.txt"))

        val result = selector.select("query", candidates, k = 5)

        assertEquals(candidates, result)
        assertEquals(0, model.embedAllCallCount)
    }

    @Test
    fun `slow path prefers a diverse selection over near-duplicates from the same file`() {
        // "a" and "b" are near-identical (same file, near-identical vectors, both highly
        // relevant); "c" and "d" are distinct directions from each other and from "a"/"b",
        // meaningfully less relevant to the query but not near-duplicates of anything selected.
        // CosineSimilarity normalizes by vector norm, so these don't need to be unit vectors.
        val model = FakeEmbeddingModel(
            mapOf(
                "query" to floatArrayOf(1f, 0f, 0f, 0f),
                "a" to floatArrayOf(10f, 1f, 0f, 0f),
                "b" to floatArrayOf(10f, 1.1f, 0f, 0f),
                "c" to floatArrayOf(5f, 0f, 8f, 0f),
                "d" to floatArrayOf(5f, 0f, 0f, 8f),
            ),
        )
        val selector = MaximalMarginalRelevanceSelector(model, lambda = 0.5)
        val candidates = listOf(
            content("a", "dupe.txt"),
            content("b", "dupe.txt"),
            content("c", "other.txt"),
            content("d", "another.txt"),
        )

        val result = selector.select("query", candidates, k = 3).map { it.textSegment().text() }

        assertEquals(2, model.embedAllCallCount, "one embedAll call for the query (via the default embed(String) delegation) and one for the candidate batch")
        assertEquals(listOf("a", "c", "d"), result, "most relevant candidate 'a' is kept, near-duplicate 'b' is excluded in favor of the two more diverse candidates")
    }

    @Test
    fun `k larger than candidate count after fast path still returns everything`() {
        val model = FakeEmbeddingModel(emptyMap())
        val selector = MaximalMarginalRelevanceSelector(model)
        val candidates = listOf(content("a", "a.txt"))

        val result = selector.select("query", candidates, k = 10)

        assertEquals(candidates, result)
    }
}
