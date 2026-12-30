/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.output.Response
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.repository.ResourceSegmentRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.rag.LuceneIndexer
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

@AskimoTestHome
class HybridIndexerTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var db: DatabaseManager
    private lateinit var segmentRepository: ResourceSegmentRepository
    private lateinit var embeddingStore: EmbeddingStore<TextSegment>
    private lateinit var embeddingModel: EmbeddingModel
    private lateinit var indexer: HybridIndexer

    private val projectId = "test-project"

    @BeforeEach
    fun setup() {
        db = DatabaseManager.getInMemoryTestInstance(this)
        segmentRepository = db.getResourceSegmentRepository()

        embeddingStore = mock()
        embeddingModel = mock()

        // Stub: return a fixed 3-dim embedding per segment — no real model needed
        whenever(embeddingModel.embedAll(any())).thenAnswer { invocation ->
            val segments = invocation.getArgument<List<TextSegment>>(0)
            val embeddings = segments.map { Embedding.from(floatArrayOf(0.1f, 0.2f, 0.3f)) }
            Response.from(embeddings)
        }

        LuceneIndexer.removeInstance(projectId)

        db.getProjectRepository().createProject(
            Project(
                id = projectId,
                name = "Test Project",
                description = null,
                knowledgeSources = emptyList(),
                createdAt = Clock.System.now(),
                updatedAt = Clock.System.now(),
            ),
        )

        indexer = HybridIndexer(
            embeddingStore = embeddingStore,
            embeddingModel = embeddingModel,
            containerId = projectId,
            segmentRepository = segmentRepository,
        )
    }

    @AfterEach
    fun tearDown() {
        LuceneIndexer.removeInstance(projectId)
        db.close()
        DatabaseManager.reset()
    }

    private fun segment(filePath: Path, chunkIndex: Int = 0, text: String = "content $chunkIndex"): TextSegment {
        val meta = Metadata()
        meta.put("file_path", filePath.toAbsolutePath().toString())
        meta.put("file_name", filePath.fileName.toString())
        meta.put("chunk_index", chunkIndex)
        return TextSegment.from(text, meta)
    }

    private fun file(name: String, content: String = "hello"): Path = tempDir.resolve(name).apply { writeText(content) }

    private fun dir(name: String): Path = tempDir.resolve(name).apply { createDirectories() }

    @Nested
    inner class AddAndFlush {

        @Test
        fun `single segment is stored in DB after flush`() = runBlocking<Unit> {
            val f = file("a.txt")
            indexer.addSegmentToBatch(segment(f), f)
            val ok = indexer.flushRemainingSegments()

            assertTrue(ok)
            assertEquals(1, segmentRepository.getSegmentIdsForFile(projectId, f).size)
        }

        @Test
        fun `multiple segments for same file are all stored`() = runBlocking<Unit> {
            val f = file("multi.kt", "line1\nline2\nline3")
            (0..2).forEach { i -> indexer.addSegmentToBatch(segment(f, i, "chunk $i"), f) }
            indexer.flushRemainingSegments()

            assertEquals(3, segmentRepository.getSegmentIdsForFile(projectId, f).size)
        }

        @Test
        fun `segments from different files are stored separately`() = runBlocking<Unit> {
            val f1 = file("f1.kt")
            val f2 = file("f2.kt")
            indexer.addSegmentToBatch(segment(f1), f1)
            indexer.addSegmentToBatch(segment(f2), f2)
            indexer.flushRemainingSegments()

            assertEquals(1, segmentRepository.getSegmentIdsForFile(projectId, f1).size)
            assertEquals(1, segmentRepository.getSegmentIdsForFile(projectId, f2).size)
        }

        @Test
        fun `embedding store receives all embeddings on flush`() = runBlocking<Unit> {
            val f = file("b.txt")
            indexer.addSegmentToBatch(segment(f), f)
            indexer.flushRemainingSegments()

            verify(embeddingStore).addAll(any(), any())
        }

        @Test
        fun `flush on empty batch returns true without calling embedding model`() = runBlocking<Unit> {
            val result = indexer.flushRemainingSegments()

            assertTrue(result)
            verify(embeddingModel, never()).embedAll(any())
        }

        @Test
        fun `embeds the prefixed text but stores and indexes the clean text`() = runBlocking<Unit> {
            val f = file("contextual.kt")
            val clean = segment(f, text = "fun createUser() { ... }")
            val embedInput = TextSegment.from("File: contextual.kt — Function/Class: createUser\n\nfun createUser() { ... }", clean.metadata())

            indexer.addSegmentToBatch(clean, f, embedInput)
            indexer.flushRemainingSegments()

            val embedCaptor = org.mockito.kotlin.argumentCaptor<List<TextSegment>>()
            verify(embeddingModel).embedAll(embedCaptor.capture())
            assertEquals(listOf(embedInput.text()), embedCaptor.firstValue.map { it.text() })

            val storeCaptor = org.mockito.kotlin.argumentCaptor<List<TextSegment>>()
            verify(embeddingStore).addAll(any(), storeCaptor.capture())
            assertEquals(listOf(clean.text()), storeCaptor.firstValue.map { it.text() })
        }

        @Test
        fun `addSegmentToBatch without an explicit embedInput embeds and stores the same text`() = runBlocking<Unit> {
            val f = file("plain.txt")
            val plain = segment(f, text = "plain content")

            indexer.addSegmentToBatch(plain, f)
            indexer.flushRemainingSegments()

            val embedCaptor = org.mockito.kotlin.argumentCaptor<List<TextSegment>>()
            verify(embeddingModel).embedAll(embedCaptor.capture())
            assertEquals(listOf("plain content"), embedCaptor.firstValue.map { it.text() })
        }
    }

    @Nested
    inner class RemoveFile {

        @Test
        fun `removes DB segment mappings after indexing`() = runBlocking<Unit> {
            val f = file("remove-me.txt")
            indexer.addSegmentToBatch(segment(f), f)
            indexer.flushRemainingSegments()

            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, f).isNotEmpty())

            indexer.removeFileFromIndex(f)

            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, f).isEmpty())
        }

        @Test
        fun `calls embeddingStore removeAll with the indexed segment IDs`() = runBlocking<Unit> {
            val f = file("vec-remove.txt")
            indexer.addSegmentToBatch(segment(f), f)
            indexer.flushRemainingSegments()

            indexer.removeFileFromIndex(f)

            verify(embeddingStore).removeAll(any<Collection<String>>())
        }

        @Test
        fun `is a no-op when file has no indexed segments`() = runBlocking<Unit> {
            val f = file("ghost.txt")

            indexer.removeFileFromIndex(f)

            // No embeddings stored → removeAll should never be called
            verify(embeddingStore, never()).removeAll(any<Collection<String>>())
        }

        @Test
        fun `does not affect other files in same project`() = runBlocking<Unit> {
            val f1 = file("keep.kt")
            val f2 = file("delete.kt")
            indexer.addSegmentToBatch(segment(f1), f1)
            indexer.addSegmentToBatch(segment(f2), f2)
            indexer.flushRemainingSegments()

            indexer.removeFileFromIndex(f2)

            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, f1).isNotEmpty(), "f1 must be untouched")
            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, f2).isEmpty(), "f2 must be gone")
        }
    }

    @Nested
    inner class RemoveDirectory {

        @Test
        fun `removes all files under directory from DB`() = runBlocking<Unit> {
            val sub = dir("src")
            val f1 = sub.resolve("A.kt").apply { writeText("class A") }
            val f2 = sub.resolve("B.kt").apply { writeText("class B") }
            val outside = file("Root.kt", "root")

            indexer.addSegmentToBatch(segment(f1), f1)
            indexer.addSegmentToBatch(segment(f2), f2)
            indexer.addSegmentToBatch(segment(outside), outside)
            indexer.flushRemainingSegments()

            indexer.removeDirectoryFromIndex(sub)

            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, f1).isEmpty(), "f1 inside dir should be removed")
            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, f2).isEmpty(), "f2 inside dir should be removed")
            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, outside).isNotEmpty(), "outside file must be untouched")
        }

        @Test
        fun `calls embeddingStore removeAll for files inside directory`() = runBlocking<Unit> {
            val sub = dir("pkg")
            val f = sub.resolve("X.kt").apply { writeText("class X") }
            indexer.addSegmentToBatch(segment(f), f)
            indexer.flushRemainingSegments()

            indexer.removeDirectoryFromIndex(sub)

            verify(embeddingStore).removeAll(any<Collection<String>>())
        }

        @Test
        fun `is a no-op when directory has no indexed files`() = runBlocking {
            val empty = dir("empty")

            indexer.removeDirectoryFromIndex(empty)

            verify(embeddingStore, never()).removeAll(any<Collection<String>>())
        }

        @Test
        fun `handles deeply nested directories`() = runBlocking {
            val deep = tempDir.resolve("a/b/c").apply { createDirectories() }
            val deepFile = deep.resolve("deep.kt").apply { writeText("deep") }
            val shallowFile = tempDir.resolve("a").resolve("top.kt").apply { writeText("top") }

            indexer.addSegmentToBatch(segment(deepFile), deepFile)
            indexer.addSegmentToBatch(segment(shallowFile), shallowFile)
            indexer.flushRemainingSegments()

            // Remove from "a" — should wipe both deep and shallow inside "a"
            indexer.removeDirectoryFromIndex(tempDir.resolve("a"))

            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, deepFile).isEmpty(), "deep file should be removed")
            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, shallowFile).isEmpty(), "shallow file in 'a' should be removed")
        }

        @Test
        fun `does not remove sibling directory with similar name prefix`() = runBlocking<Unit> {
            val moduleA = dir("moduleA")
            val moduleAExtra = dir("moduleAExtra")
            val fA = moduleA.resolve("Foo.kt").apply { writeText("foo") }
            val fExtra = moduleAExtra.resolve("Bar.kt").apply { writeText("bar") }

            indexer.addSegmentToBatch(segment(fA), fA)
            indexer.addSegmentToBatch(segment(fExtra), fExtra)
            indexer.flushRemainingSegments()

            indexer.removeDirectoryFromIndex(moduleA)

            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, fA).isEmpty(), "moduleA/Foo.kt should be removed")
            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, fExtra).isNotEmpty(), "moduleAExtra/Bar.kt must be untouched")
        }
    }

    @Nested
    inner class ProjectDeletedDuringIndexing {

        // `file_segments.container_id` no longer has a hard FK to `projects(id)` — this table is
        // shared between Projects and Resource Collections, so a single-table FK is no longer valid
        // (see SchemaMigrations, migration #44). Deleting the owning project row mid-indexing
        // therefore no longer causes a SQLITE_CONSTRAINT_FOREIGNKEY failure; segment mapping inserts
        // succeed regardless, and cleanup of orphaned rows is handled at the application level
        // (RagIndexer.clearIndex -> removeAllSegmentMappingsForProject) rather than via DB cascade.

        @Test
        fun `flushRemainingSegments still succeeds when project row deleted mid-indexing`() = runBlocking<Unit> {
            val f = file("doc.txt")
            indexer.addSegmentToBatch(segment(f), f)

            // Simulate the production scenario: project row deleted while indexing is running
            db.getProjectRepository().deleteProject(projectId)

            val result = indexer.flushRemainingSegments()

            assertTrue(result, "flush must still succeed — file_segments no longer has an FK to projects")
            assertTrue(segmentRepository.getSegmentIdsForFile(projectId, f).isNotEmpty())
        }

        @Test
        fun `addSegmentToBatch still succeeds when a full batch flush occurs after project deletion`() = runBlocking<Unit> {
            val f = file("batch.txt")

            // Fill batch to default batch size - 1 (49) — no auto-flush yet
            repeat(49) { i -> indexer.addSegmentToBatch(segment(f, i, "chunk $i"), f) }

            // Delete the project row before the 50th add triggers the batch flush
            db.getProjectRepository().deleteProject(projectId)

            val result = indexer.addSegmentToBatch(segment(f, 49, "chunk 49"), f)

            assertTrue(result, "addSegmentToBatch must still succeed — no FK blocks the insert anymore")
            assertEquals(50, segmentRepository.getSegmentIdsForFile(projectId, f).size)
        }
    }

    @Nested
    inner class CancelledDuringFlush {

        @Test
        fun `cancellation propagates instead of being reported as an indexing failure`() = runBlocking<Unit> {
            val f = file("cancel.txt")
            val userEvents = mutableListOf<Event>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) { EventBus.userEvents.collect { userEvents += it } }

            lateinit var indexingJob: Job
            whenever(embeddingModel.embedAll(any())).thenAnswer { invocation ->
                indexingJob.cancel() // e.g. re-index or container deletion preempting the active job
                val segments = invocation.getArgument<List<TextSegment>>(0)
                Response.from(segments.map { Embedding.from(floatArrayOf(0.1f, 0.2f, 0.3f)) })
            }

            var flushResult: Boolean? = null
            indexingJob = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                indexer.addSegmentToBatch(segment(f), f)
                flushResult = indexer.flushRemainingSegments()
            }
            indexingJob.join()
            yield()
            collector.cancel()

            assertTrue(indexingJob.isCancelled)
            assertNull(flushResult, "flush must not return normally once the job is cancelled")
            assertTrue(userEvents.none { it is ShellErrorEvent }, "cancellation must not surface an error: $userEvents")
        }
    }
}
