/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.output.Response
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.db.DatabaseManager
import io.askimo.core.rag.state.DocumentSummaryRepository
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Covers Tier-1 document-summary indexing (`rag.md` Section 1b) — hash-gated upsert, removal, directory removal. */
@AskimoTestHome
class DocumentSummaryStoreTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var db: DatabaseManager
    private lateinit var embeddingStore: EmbeddingStore<TextSegment>
    private lateinit var embeddingModel: EmbeddingModel
    private lateinit var store: DocumentSummaryStore

    private val containerId = "proj-summary-test"

    @BeforeEach
    fun setup() {
        db = DatabaseManager.getInMemoryTestInstance(this)
        embeddingStore = mock()
        embeddingModel = mock()

        whenever(embeddingModel.embed(any<TextSegment>())).thenAnswer {
            Response.from(Embedding.from(floatArrayOf(0.1f, 0.2f, 0.3f)))
        }
        whenever(embeddingStore.add(any(), any<TextSegment>())).thenReturn("embed-id-1")

        store = DocumentSummaryStore(containerId, embeddingStore, DocumentSummaryRepository(db))
    }

    @AfterEach
    fun tearDown() {
        db.close()
        DatabaseManager.reset()
    }

    private fun file(name: String): Path = tempDir.resolve(name).also { it.writeText("content") }

    @Test
    fun `upsert embeds and stores a new summary`() {
        val f = file("a.txt")

        store.upsert(embeddingModel, f, "a.txt", "summary text", DocumentSummaryStore.hashOf("summary text"))

        verify(embeddingModel).embed(any<TextSegment>())
        verify(embeddingStore).add(any(), any<TextSegment>())
    }

    @Test
    fun `upsert is a no-op when content hash is unchanged`() {
        val f = file("b.txt")
        val hash = DocumentSummaryStore.hashOf("summary text")
        store.upsert(embeddingModel, f, "b.txt", "summary text", hash)

        // Re-upsert with the exact same hash — must not re-embed or re-write.
        store.upsert(embeddingModel, f, "b.txt", "summary text", hash)

        verify(embeddingModel, org.mockito.kotlin.times(1)).embed(any<TextSegment>())
        verify(embeddingStore, org.mockito.kotlin.times(1)).add(any(), any<TextSegment>())
    }

    @Test
    fun `upsert re-embeds and removes the stale embedding when content hash changes`() {
        val f = file("c.txt")
        whenever(embeddingStore.add(any(), any<TextSegment>()))
            .thenReturn("embed-id-1")
            .thenReturn("embed-id-2")

        store.upsert(embeddingModel, f, "c.txt", "old summary", DocumentSummaryStore.hashOf("old summary"))
        store.upsert(embeddingModel, f, "c.txt", "new summary", DocumentSummaryStore.hashOf("new summary"))

        verify(embeddingStore).removeAll(listOf("embed-id-1"))
        verify(embeddingModel, org.mockito.kotlin.times(2)).embed(any<TextSegment>())
    }

    @Test
    fun `remove deletes the tracked embedding for a file`() {
        val f = file("d.txt")
        store.upsert(embeddingModel, f, "d.txt", "summary", DocumentSummaryStore.hashOf("summary"))

        store.remove(f)

        verify(embeddingStore).removeAll(listOf("embed-id-1"))
    }

    @Test
    fun `remove is a no-op for a file with no tracked summary`() {
        val f = file("never-indexed.txt")

        store.remove(f)

        verify(embeddingStore, never()).removeAll(any<Collection<String>>())
    }

    @Test
    fun `removeDirectory removes every tracked summary under the prefix`() {
        val sub = tempDir.resolve("src").also { it.createDirectories() }
        val f1 = sub.resolve("A.kt").also { it.writeText("a") }
        val f2 = sub.resolve("B.kt").also { it.writeText("b") }
        val outside = file("Root.kt")

        var counter = 0
        whenever(embeddingStore.add(any(), any<TextSegment>())).thenAnswer { "embed-${counter++}" }

        store.upsert(embeddingModel, f1, "A.kt", "summary a", DocumentSummaryStore.hashOf("summary a"))
        store.upsert(embeddingModel, f2, "B.kt", "summary b", DocumentSummaryStore.hashOf("summary b"))
        store.upsert(embeddingModel, outside, "Root.kt", "summary root", DocumentSummaryStore.hashOf("summary root"))

        store.removeDirectory(sub)

        val idsCaptor = argumentCaptor<Collection<String>>()
        verify(embeddingStore).removeAll(idsCaptor.capture())
        assertEquals(setOf("embed-0", "embed-1"), idsCaptor.firstValue.toSet())
    }

    @Test
    fun `asEmbeddingStore exposes the underlying store`() {
        assertTrue(store.asEmbeddingStore() === embeddingStore)
    }
}
