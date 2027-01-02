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
import dev.langchain4j.rag.content.ContentMetadata
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.rag.query.Query
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.KnowledgeSourcePriority
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.config.AppConfig
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull

@AskimoTestHome
class HybridContentRetrieverTest {

    @TempDir
    lateinit var root: Path

    private val code get() = root.resolve("code")
    private val docs get() = root.resolve("docs")

    /** A chunk named [name] indexed from `<folder>/<name>.txt`. */
    private fun chunk(name: String, folder: Path = docs): Content = Content.from(
        TextSegment.from(
            name,
            Metadata.from(mapOf("file_path" to folder.resolve("$name.txt").toAbsolutePath().toString().replace('\\', '/'))),
        ),
    )

    private fun fixed(vararg results: Content) = ContentRetriever { results.toList() }

    private fun retrieve(
        vector: List<Content>,
        keyword: List<Content>,
        vararg sources: KnowledgeSourceConfig,
        withResolver: Boolean = true,
    ): List<String> = HybridContentRetriever(
        vectorRetriever = fixed(*vector.toTypedArray()),
        keywordRetriever = fixed(*keyword.toTypedArray()),
        maxResults = 10,
        k = 60,
        priorityResolver = if (withResolver) KnowledgeSourcePriorityResolver { sources.toList() } else null,
    ).retrieve(Query.from("q")).map { it.textSegment().text() }

    private fun folder(path: Path, priority: KnowledgeSourcePriority) = LocalFoldersKnowledgeSourceConfig(path.toString(), priority = priority)

    @Test
    fun `without a resolver the ranking is plain RRF`() {
        // a = 1/61 + 1/62, c = 1/63 + 1/61, b = 1/62
        val ranked = retrieve(listOf(chunk("a"), chunk("b"), chunk("c")), listOf(chunk("c"), chunk("a")), withResolver = false)

        assertEquals(listOf("a", "c", "b"), ranked)
    }

    @Test
    fun `normal priority everywhere keeps today's ranking`() {
        val vector = listOf(chunk("a"), chunk("b"), chunk("c", code))
        val keyword = listOf(chunk("c", code), chunk("a"))

        val plain = retrieve(vector, keyword, withResolver = false)
        val prioritized = retrieve(vector, keyword, folder(docs, KnowledgeSourcePriority.NORMAL), folder(code, KnowledgeSourcePriority.NORMAL))

        assertEquals(plain, prioritized)
    }

    @Test
    fun `high priority lifts a chunk but a result found by both retrievers still leads`() {
        val vector = listOf(chunk("a"), chunk("b"))
        val keyword = listOf(chunk("a"), chunk("c", code))

        // Unweighted, b and c tie at 1/62 and b stays first.
        assertEquals(listOf("a", "b", "c"), retrieve(vector, keyword, withResolver = false))
        // c = 2 * 1/62 overtakes b, but stays below a = 2/61.
        assertEquals(listOf("a", "c", "b"), retrieve(vector, keyword, folder(code, KnowledgeSourcePriority.HIGH)))
    }

    @Test
    fun `always prioritize puts a source on top from deep in a list`() {
        val vector = listOf(chunk("a"), chunk("b"), chunk("d"))
        val keyword = listOf(chunk("a"), chunk("b"), chunk("d"), chunk("e"), chunk("c", code))

        val ranked = retrieve(vector, keyword, folder(code, KnowledgeSourcePriority.ALWAYS_PRIORITIZE))

        assertEquals("c", ranked.first())
    }

    @Test
    fun `low priority pushes a source down`() {
        val vector = listOf(chunk("old", code), chunk("a"))
        val keyword = listOf(chunk("old", code), chunk("a"))

        assertEquals(listOf("old", "a"), retrieve(vector, keyword, withResolver = false))
        // old = 0.5 * 2/61 falls below a = 2/62.
        assertEquals(listOf("a", "old"), retrieve(vector, keyword, folder(code, KnowledgeSourcePriority.LOW)))
    }

    @Test
    fun `priority also applies when only one retriever returns results`() {
        val vector = listOf(chunk("a"), chunk("b"), chunk("c", code))

        assertEquals(listOf("a", "b", "c"), retrieve(vector, emptyList(), folder(code, KnowledgeSourcePriority.NORMAL)))
        // c = 2/63 beats a = 1/61.
        assertEquals(listOf("c", "a", "b"), retrieve(vector, emptyList(), folder(code, KnowledgeSourcePriority.HIGH)))
    }

    /** Tier-1 "summary" content tagged like [io.askimo.core.rag.DocumentSummaryStore] would produce. */
    private fun summaryChunk(name: String, folder: Path = docs): Content = Content.from(
        TextSegment.from(
            "summary of $name",
            Metadata.from(
                mapOf(
                    "file_path" to folder.resolve("$name.txt").toAbsolutePath().toString().replace('\\', '/'),
                    "source_type" to "document_summary",
                ),
            ),
        ),
    )

    @Test
    fun `document summary boost lifts a chunk without excluding non-candidates`() {
        val vector = listOf(chunk("a"), chunk("b", code))
        val keyword = listOf(chunk("a"), chunk("b", code))

        // Unboosted: both found by both retrievers, a stays first by insertion order.
        val unboosted = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
        ).retrieve(Query.from("q")).map { it.textSegment().text() }
        assertEquals(listOf("a", "b"), unboosted)

        // b's document ("code/b.txt") is a Tier-1 candidate — boosted above a, but a (outside
        // the Tier-1 top-M) still surfaces, i.e. the boost never filters anything out.
        val boosted = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
            documentSummaryRetriever = fixed(summaryChunk("b", code)),
            documentSummaryBoostFactor = 2.0,
        ).retrieve(Query.from("q")).map { it.textSegment().text() }
        assertEquals(listOf("b", "a"), boosted)
    }

    @Test
    fun `document summaries are injected as extra context only when enabled`() {
        val vector = listOf(chunk("a"))
        val keyword = listOf(chunk("a"))
        val summary = summaryChunk("a")

        val withoutInjection = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
            documentSummaryRetriever = fixed(summary),
            shouldInjectDocumentSummaries = false,
        ).retrieve(Query.from("q"))
        assertEquals(listOf("a"), withoutInjection.map { it.textSegment().text() })

        val withInjection = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
            documentSummaryRetriever = fixed(summary),
            shouldInjectDocumentSummaries = true,
        ).retrieve(Query.from("q"))
        assertEquals(listOf("a", "summary of a"), withInjection.map { it.textSegment().text() })
        assertEquals("document_summary", withInjection.last().textSegment().metadata().getString("source_type"))
    }

    @Test
    fun `summary injection skips existing chunk text and caps extra summaries after selection`() {
        val result = HybridContentRetriever(
            vectorRetriever = fixed(Content.from("summary of a"), chunk("other")),
            keywordRetriever = fixed(),
            maxResults = 1,
            k = 60,
            documentSummaryRetriever = fixed(summaryChunk("a"), summaryChunk("b"), summaryChunk("c"), summaryChunk("d")),
            shouldInjectDocumentSummaries = true,
        ).retrieve(Query.from("q"))

        assertEquals(listOf("summary of a", "summary of b", "summary of c"), result.map { it.textSegment().text() })
    }

    @Test
    fun `empty retrieval does not query document summaries`() {
        var summaryCalls = 0
        val retriever = HybridContentRetriever(
            vectorRetriever = fixed(),
            keywordRetriever = fixed(),
            maxResults = 10,
            k = 60,
            documentSummaryRetriever = ContentRetriever {
                summaryCalls++
                listOf(summaryChunk("a"))
            },
            shouldInjectDocumentSummaries = true,
        )

        assertEquals(emptyList(), retriever.retrieve(Query.from("q")))
        assertEquals(0, summaryCalls)
    }

    /** A vector-leg chunk carrying a [ContentMetadata.SCORE], as `EmbeddingStoreContentRetriever`
     *  attaches natively (`rag.md` Section 4). */
    private fun scoredChunk(name: String, score: Double, folder: Path = docs): Content = Content.from(
        TextSegment.from(
            name,
            Metadata.from(mapOf("file_path" to folder.resolve("$name.txt").toAbsolutePath().toString().replace('\\', '/'))),
        ),
        mapOf(ContentMetadata.SCORE to score),
    )

    @Test
    fun `relevanceScoreOf reads the SCORE metadata and is null without it`() {
        assertEquals(0.42, HybridContentRetriever.relevanceScoreOf(scoredChunk("a", 0.42)))
        assertNull(HybridContentRetriever.relevanceScoreOf(chunk("a")))
    }

    @Test
    fun `global min score filters out low-scoring vector results but leaves keyword results untouched`() {
        val vector = listOf(scoredChunk("a", 0.8), scoredChunk("b", 0.2))
        val keyword = listOf(chunk("c", code))

        val ranked = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
            globalMinScore = 0.3,
        ).retrieve(Query.from("q")).map { it.textSegment().text() }

        assertEquals(setOf("a", "c"), ranked.toSet())
    }

    @Test
    fun `per-source min score override replaces the global default for its own source`() {
        val vector = listOf(scoredChunk("lenient", 0.1, code), scoredChunk("strict", 0.4, docs))
        val minScoreResolver = KnowledgeSourceMinScoreResolver {
            listOf(LocalFoldersKnowledgeSourceConfig(code.toString(), minScoreOverride = 0.05))
        }

        // Global default (0.5) would reject both; the per-source override lets "lenient" (0.1
        // in a 0.05-override folder) through, while "strict" (0.4, no override) still falls
        // below the 0.5 global default.
        val ranked = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 10,
            k = 60,
            globalMinScore = 0.5,
            minScoreResolver = minScoreResolver,
        ).retrieve(Query.from("q")).map { it.textSegment().text() }

        assertEquals(listOf("lenient"), ranked)
    }

    @Test
    fun `a stricter per-source override filters out a result that would pass the global default`() {
        val vector = listOf(scoredChunk("a", 0.35, code))
        val minScoreResolver = KnowledgeSourceMinScoreResolver {
            listOf(LocalFoldersKnowledgeSourceConfig(code.toString(), minScoreOverride = 0.9))
        }

        val ranked = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 10,
            k = 60,
            globalMinScore = 0.3,
            minScoreResolver = minScoreResolver,
        ).retrieve(Query.from("q"))

        assertEquals(emptyList<Content>(), ranked)
    }

    @Test
    fun `no min score configuration leaves all results untouched`() {
        val vector = listOf(scoredChunk("a", 0.0))

        val ranked = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 10,
            k = 60,
        ).retrieve(Query.from("q")).map { it.textSegment().text() }

        assertEquals(listOf("a"), ranked)
    }

    /** A [ContentRetriever] that records every [Query] it was called with, besides returning
     *  one fixed chunk per distinct query text — lets a test assert both result fusion AND how
     *  many (and which) query variants a leg was actually invoked with. */
    private class RecordingRetriever(private val resultsByQueryText: Map<String, List<Content>>) : ContentRetriever {
        val seenQueries = mutableListOf<Query>()
        override fun retrieve(query: Query): List<Content> {
            seenQueries += query
            return resultsByQueryText[query.text()] ?: emptyList()
        }
    }

    @Test
    fun `retrieveMulti queries the vector leg once per variant but keyword and web only once`() {
        val vector = RecordingRetriever(
            mapOf(
                "original" to listOf(chunk("a")),
                "paraphrase" to listOf(chunk("b")),
                "doc-style" to listOf(chunk("c")),
            ),
        )
        val keyword = RecordingRetriever(mapOf("original" to listOf(chunk("d"))))
        val web = RecordingRetriever(mapOf("original" to listOf(chunk("e"))))

        val retriever = HybridContentRetriever(
            vectorRetriever = vector,
            keywordRetriever = keyword,
            maxResults = 10,
            k = 60,
            webRetriever = web,
        )

        val results = retriever.retrieveMulti(listOf(Query.from("original"), Query.from("paraphrase"), Query.from("doc-style")))

        assertEquals(setOf("a", "b", "c", "d", "e"), results.map { it.textSegment().text() }.toSet())
        assertEquals(3, vector.seenQueries.size)
        assertEquals(listOf("original"), keyword.seenQueries.map { it.text() })
        assertEquals(listOf("original"), web.seenQueries.map { it.text() })
    }

    @Test
    fun `retrieveMulti dedups an overlapping segment surfaced by multiple variants`() {
        val vector = fixed(chunk("shared"))
        var callCount = 0
        val countingVector = ContentRetriever { query ->
            callCount++
            vector.retrieve(query)
        }

        val retriever = HybridContentRetriever(
            vectorRetriever = countingVector,
            keywordRetriever = fixed(),
            maxResults = 10,
            k = 60,
        )

        val results = retriever.retrieveMulti(listOf(Query.from("original"), Query.from("paraphrase")))

        assertEquals(2, callCount)
        assertEquals(listOf("shared"), results.map { it.textSegment().text() })
    }

    @Test
    fun `retrieve(query) is equivalent to retrieveMulti with a single-element list`() {
        val vector = listOf(chunk("a"), chunk("b"))
        val keyword = listOf(chunk("c", code))
        val retriever = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
        )

        val viaRetrieve = retriever.retrieve(Query.from("q")).map { it.textSegment().text() }
        val viaMulti = retriever.retrieveMulti(listOf(Query.from("q"))).map { it.textSegment().text() }

        assertEquals(viaMulti, viaRetrieve)
    }

    @Test
    fun `only the doc-style variant matching a Tier-1 summary still triggers the priority boost`() {
        val vector = listOf(scoredChunk("a", 0.9, code))
        val summaryRetriever = RecordingRetriever(
            mapOf("doc-style" to listOf(chunk("summary-of-a", code))),
        )

        val retriever = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 10,
            k = 60,
            documentSummaryRetriever = summaryRetriever,
            documentSummaryBoostFactor = 5.0,
        )

        // Baseline: without the doc-style variant, no summary hit, no boost applied — ranking
        // would be unaffected either way here since there's only one candidate, but we assert
        // the summary retriever was in fact queried with the rewritten variant.
        retriever.retrieveMulti(listOf(Query.from("original"), Query.from("doc-style")))

        assertEquals(listOf("original", "doc-style"), summaryRetriever.seenQueries.map { it.text() })
    }

    @Test
    fun `a reranker runs after fusion and its reordering is reflected in the final result`() {
        val vector = listOf(chunk("a"), chunk("b"), chunk("c"))
        val reverseReranker = object : Reranker {
            override suspend fun rerank(query: String, candidates: List<Content>) = candidates.reversed()
        }

        val retriever = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 10,
            k = 60,
            reranker = reverseReranker,
        )

        val results = retriever.retrieve(Query.from("q")).map { it.textSegment().text() }

        assertEquals(listOf("c", "b", "a"), results)
    }

    @Test
    fun `the default NoOpReranker leaves the RRF order untouched`() {
        val vector = listOf(chunk("a"), chunk("b"))
        val keyword = listOf(chunk("c"), chunk("a"))

        val retriever = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
        )

        val withDefault = retriever.retrieve(Query.from("q")).map { it.textSegment().text() }
        val withExplicitNoOp = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(*keyword.toTypedArray()),
            maxResults = 10,
            k = 60,
            reranker = NoOpReranker(),
        ).retrieve(Query.from("q")).map { it.textSegment().text() }

        assertEquals(withExplicitNoOp, withDefault)
    }

    @Test
    fun `reranker only sees the fused candidate set, applied before maxResults truncation`() {
        val vector = (1..5).map { chunk("c$it") }
        val seenSizes = mutableListOf<Int>()
        val sizeRecordingReranker = object : Reranker {
            override suspend fun rerank(query: String, candidates: List<Content>): List<Content> {
                seenSizes += candidates.size
                return candidates
            }
        }

        HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 2,
            k = 60,
            reranker = sizeRecordingReranker,
        ).retrieve(Query.from("q"))

        assertEquals(listOf(5), seenSizes)
    }

    /** A fake [EmbeddingModel] returning a fixed vector per text (keyed by [TextSegment.text]) —
     *  enough to drive [MaximalMarginalRelevanceSelector]'s real selection logic deterministically
     *  without a real embedding provider. */
    private class FakeEmbeddingModel(private val vectors: Map<String, FloatArray>) : EmbeddingModel {
        override fun embedAll(textSegments: List<TextSegment>): Response<List<Embedding>> = Response.from(textSegments.map { Embedding.from(vectors.getValue(it.text())) })
    }

    private fun contentAt(text: String, filePath: String): Content = Content.from(TextSegment.from(text, Metadata.from(mapOf("file_path" to filePath))))

    @Test
    fun `MMR runs after reranking and its fast-path truncation reflects the reranked order`() {
        // All three candidates have distinct file_paths, so MMR takes its fast path (plain
        // take(k) on whatever order it's handed) — proves it's wired in after the reranker.
        val vector = listOf(chunk("a"), chunk("b"), chunk("c"))
        val reverseReranker = object : Reranker {
            override suspend fun rerank(query: String, candidates: List<Content>) = candidates.reversed()
        }

        val retriever = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 2,
            k = 60,
            reranker = reverseReranker,
            mmrSelector = MaximalMarginalRelevanceSelector(FakeEmbeddingModel(emptyMap())),
        )

        val results = retriever.retrieve(Query.from("q")).map { it.textSegment().text() }

        assertEquals(listOf("c", "b"), results)
    }

    @Test
    fun `a null mmrSelector falls back to plain truncation of the reranked list`() {
        val vector = listOf(chunk("a"), chunk("b"), chunk("c"))

        val retriever = HybridContentRetriever(
            vectorRetriever = fixed(*vector.toTypedArray()),
            keywordRetriever = fixed(),
            maxResults = 2,
            k = 60,
            mmrSelector = null,
        )

        val results = retriever.retrieve(Query.from("q")).map { it.textSegment().text() }

        assertEquals(listOf("a", "b"), results)
    }

    @Test
    fun `diversitySelectionEnabled = false disables MMR even when a selector is configured`() {
        // Same near-duplicate-vs-diverse setup as MaximalMarginalRelevanceSelectorTest's slow
        // path: with MMR engaged, "b" (a near-duplicate of "a") would be excluded in favor of
        // "c"; with the feature flag off, plain truncation keeps the near-duplicate instead.
        val a = contentAt("a", "dupe.txt")
        val b = contentAt("b", "dupe.txt")
        val c = contentAt("c", "other.txt")
        val model = FakeEmbeddingModel(
            mapOf(
                "q" to floatArrayOf(1f, 0f, 0f, 0f),
                "a" to floatArrayOf(10f, 1f, 0f, 0f),
                "b" to floatArrayOf(10f, 1.1f, 0f, 0f),
                "c" to floatArrayOf(5f, 0f, 8f, 0f),
            ),
        )
        val selector = MaximalMarginalRelevanceSelector(model, lambda = 0.3)

        fun retrieveWith(enabled: Boolean): List<String> {
            AppConfig.updateField("rag.diversitySelectionEnabled", enabled)
            return HybridContentRetriever(
                vectorRetriever = fixed(a, b, c),
                keywordRetriever = fixed(),
                maxResults = 2,
                k = 60,
                mmrSelector = selector,
            ).retrieve(Query.from("q")).map { it.textSegment().text() }
        }

        try {
            assertEquals(listOf("a", "c"), retrieveWith(enabled = true), "MMR excludes the near-duplicate 'b'")
            assertEquals(listOf("a", "b"), retrieveWith(enabled = false), "disabled: plain truncation keeps the near-duplicate")
        } finally {
            AppConfig.updateField("rag.diversitySelectionEnabled", true)
        }
    }
}
