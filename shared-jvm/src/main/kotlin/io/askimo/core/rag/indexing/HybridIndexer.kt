/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing

import dev.langchain4j.community.store.embedding.jvector.JVectorEmbeddingStore
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.chat.repository.ResourceSegmentRepository
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.IndexingErrorEvent
import io.askimo.core.event.error.IndexingErrorType
import io.askimo.core.event.system.ShellErrorEvent
import io.askimo.core.logging.logger
import io.askimo.core.rag.LuceneIndexer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.apache.lucene.store.AlreadyClosedException
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * Coordinates hybrid indexing of text segments into both:
 * - JVector embedding store (for semantic/vector search)
 * - Lucene keyword index (for BM25/keyword search)
 *
 * Handles batching for efficient embedding generation and tracks
 * file-to-segment mappings for removal support.
 */
class HybridIndexer(
    private val embeddingStore: EmbeddingStore<TextSegment>,
    private val embeddingModel: EmbeddingModel,
    private val containerId: String,
    private val segmentRepository: ResourceSegmentRepository = DatabaseManager.getInstance().getResourceSegmentRepository(),
) {
    private val log = logger<HybridIndexer>()
    private val luceneIndexer = LuceneIndexer.getInstance(containerId)

    // Telemetry identifiers, resolved once at construction to avoid calling AppContext per batch.
    private val telemetryProvider: String
    private val telemetryModel: String

    init {
        val activeInstance = runCatching { AppContext.getInstance().params.activeInstance }.getOrNull()
        telemetryProvider = activeInstance?.run { providerType.name.lowercase() } ?: "unknown"
        telemetryModel = activeInstance?.run { settings.embeddingModel.takeIf { it.isNotBlank() } }
            ?: embeddingModel.javaClass.simpleName
    }

    private val batchMutex = Mutex()

    private val segmentBatch = mutableListOf<BatchEntry>()
    private val pendingMappings = mutableListOf<Triple<Path, String, Int>>() // (filePath, segmentId, chunkIndex)

    /**
     * One queued segment: [clean] is what's stored/cited (embedding store + Lucene), [embedInput]
     * is what actually gets embedded — identical unless contextual chunk prefixing (`rag.md`
     * Section 2) is active, in which case [embedInput] carries a heuristic/summary prefix that
     * must never leak into stored or cited text.
     */
    private data class BatchEntry(val clean: TextSegment, val embedInput: TextSegment, val filePath: Path)

    // Counter for periodic JVector saves, incremented on every successful batch flush.
    // Saves every SAVE_EVERY_N_BATCHES flushes (~2500 segments) to balance I/O vs crash safety.
    private var flushCount = 0

    companion object {
        private const val SAVE_EVERY_N_BATCHES = 50
    }

    /**
     * Add a segment to the batch. If full, snapshots and clears it under the lock, then
     * flushes **outside** the lock so the expensive `embedAll` call never holds
     * [batchMutex], preventing other coroutines from blocking indefinitely.
     *
     * @param segment The segment to store and index.
     * @param filePath Source file of [segment], used to record its segment mapping.
     * @param embedInput What gets embedded for [segment] — defaults to [segment] itself.
     *   Pass a differently-prefixed [TextSegment] (same metadata, different text) to apply
     *   contextual chunk prefixing without changing what's stored/cited.
     */
    suspend fun addSegmentToBatch(
        segment: TextSegment,
        filePath: Path,
        embedInput: TextSegment = segment,
    ): Boolean {
        log.trace(
            "Adding segment to batch [{}/{}] file={}, chunk={}, project={}",
            segmentBatch.size + 1,
            AppConfig.indexing.embeddingBatchSize,
            segment.metadata().getString("file_name"),
            segment.metadata().getInteger("chunk_index") ?: 0,
            containerId,
        )

        val snapshot: List<BatchEntry>? = batchMutex.withLock {
            segmentBatch.add(BatchEntry(segment, embedInput, filePath))
            if (segmentBatch.size >= AppConfig.indexing.embeddingBatchSize) {
                val snap = segmentBatch.toList()
                segmentBatch.clear()
                snap
            } else {
                null
            }
        }

        return snapshot == null || flushSnapshot(snapshot)
    }

    /**
     * Flush any remaining segments. Snapshots under the lock, then flushes outside.
     */
    suspend fun flushRemainingSegments(): Boolean {
        val snapshot = batchMutex.withLock {
            if (segmentBatch.isNotEmpty()) {
                log.trace("Flushing {} remaining segments", segmentBatch.size)
                val snap = segmentBatch.toList()
                segmentBatch.clear()
                snap
            } else {
                null
            }
        }
        return if (snapshot != null) {
            flushSnapshot(snapshot).also {
                // Final save after the last batch. Guard against an empty store: JVector
                // throws if save() is called with no embeddings added (e.g. all files
                // unchanged on re-index).
                if (flushCount > 0) (embeddingStore as? JVectorEmbeddingStore)?.save()
            }
        } else {
            // Nothing to flush — still persist pending mappings
            try {
                batchMutex.withLock { savePendingMappings() }
                if (flushCount > 0) (embeddingStore as? JVectorEmbeddingStore)?.save()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Failed to save pending mappings", e)
                false
            }
        }
    }

    /**
     * Flush a snapshotted batch. Must NOT be called while holding [batchMutex].
     */
    private suspend fun flushSnapshot(snapshot: List<BatchEntry>): Boolean {
        val segments = snapshot.map { it.clean }
        val embedInputs = snapshot.map { it.embedInput }
        val filePaths = snapshot.map { it.filePath }

        return try {
            withContext(Dispatchers.IO) {
                log.debug("embedAll: calling embeddingModel for {} segments, project {}", segments.size, containerId)
                val startMs = System.currentTimeMillis()
                val response = withTimeout(60.seconds) {
                    embeddingModel.embedAll(embedInputs)
                }
                val durationMs = System.currentTimeMillis() - startMs
                log.debug("embedAll: completed for {} segments, project {}", segments.size, containerId)

                // Record embedding token usage in telemetry (best-effort — not all providers return token counts)
                runCatching {
                    AppContext.getInstance().telemetry.recordLLMCall(
                        provider = telemetryProvider,
                        model = telemetryModel,
                        tokenUsage = response.tokenUsage(),
                        durationMs = durationMs,
                    )
                }.onFailure { e ->
                    log.debug("Failed to record embedding telemetry: {}", e.message)
                }

                val embeddings = response.content()
                val segmentIds = segments.map { generateSegmentId(it) }

                // Store the CLEAN segments (never the prefixed embedInput text) so citations
                // and any future re-read of the vector store surface real document content.
                embeddingStore.addAll(embeddings, segments)
                flushCount++
                if (flushCount % SAVE_EVERY_N_BATCHES == 0) {
                    log.debug("Periodic JVector save at batch {} (~{} segments), project {}", flushCount, flushCount * AppConfig.indexing.embeddingBatchSize, containerId)
                    (embeddingStore as? JVectorEmbeddingStore)?.save()
                }

                log.debug("Index segments by lucene {}, project={}", segments.size, containerId)
                luceneIndexer.indexSegments(segments)

                val mappings = segments.mapIndexed { i, seg ->
                    Triple(filePaths[i], segmentIds[i], seg.metadata().getInteger("chunk_index") ?: 0)
                }

                batchMutex.withLock {
                    pendingMappings.addAll(mappings)
                    savePendingMappings()
                }

                log.trace("Hybrid indexed batch of {} segments (vector + keyword) for project {}", segments.size, containerId)
            }
            true
        } catch (_: AlreadyClosedException) {
            log.debug("Lucene IndexWriter already closed for project {} — indexing was cancelled", containerId)
            false
        } catch (e: TimeoutCancellationException) {
            // TimeoutCancellationException is a CancellationException subclass — must be caught
            // explicitly before the generic Exception handler, otherwise it propagates silently
            // and kills the entire coroutine scope with no log output.
            val fileNames = filePaths.map { it.fileName.toString() }.toSet()
            val displayNames = if (fileNames.size <= 3) fileNames.joinToString() else "${fileNames.take(3).joinToString()} and ${fileNames.size - 3} more"
            log.error(
                "embedAll timed out after 60s for project {} — batch of {} segments, files: {}",
                containerId,
                segments.size,
                displayNames,
            )
            EventBus.emit(
                ShellErrorEvent(
                    cause = e,
                    title = "Embedding Timeout",
                    errorMessage = "Embedding timed out for [$displayNames] — the embedding model may be overloaded. Try re-indexing.",
                ),
            )
            false
        } catch (e: CancellationException) {
            // Must come after the TimeoutCancellationException handler: a real cancellation
            // (e.g. indexing job cancelled) must propagate, not be reported as "Indexing Failed".
            throw e
        } catch (e: Exception) {
            // FK violation = project deleted while indexing. Already logged as WARN in
            // savePendingMappings — do NOT surface a user-facing error for this.
            if (e.isForeignKeyViolation()) {
                return false
            }

            val maxSegmentChars = segments.maxOfOrNull { it.text().length } ?: 0
            val largestSegmentIndex = segments.indexOfFirst { it.text().length == maxSegmentChars }
            val largestSegment = if (largestSegmentIndex >= 0) segments[largestSegmentIndex] else null

            log.error(
                "Failed to flush segment batch for project {}: {} - " +
                    "Batch size: {} segments, " +
                    "Largest segment: {} chars ({} est. tokens), " +
                    "File: {}, Chunk: {}, Index in batch: {}",
                containerId,
                e.message,
                segments.size,
                maxSegmentChars,
                maxSegmentChars / 2,
                largestSegment?.metadata()?.getString("file_name") ?: "unknown",
                largestSegment?.metadata()?.getInteger("chunk_index") ?: 0,
                largestSegmentIndex,
                e,
            )

            emitIndexingFailure(e, filePaths)
            false
        }
    }

    /** Reports a failed embedding batch to the user: a dialog for oversized input, and always a notification. */
    private suspend fun emitIndexingFailure(e: Exception, filePaths: List<Path>) {
        val fileNames = filePaths.map { it.fileName.toString() }.toSet()
        val displayNames = if (fileNames.size <= 3) {
            fileNames.joinToString()
        } else {
            "${fileNames.take(3).joinToString()} and ${fileNames.size - 3} more"
        }

        if (e.isInputTooLargeError()) {
            // Surface as a prominent dialog (ERROR channel) so the user sees it
            // immediately, not just a passive notification-bell entry.
            EventBus.emit(
                IndexingErrorEvent(
                    projectId = containerId,
                    errorType = IndexingErrorType.EMBEDDING_INPUT_TOO_LARGE,
                    details = mapOf(
                        "files" to displayNames,
                        "message" to e.message.orEmpty(),
                    ),
                ),
            )
        }
        // Always keep a ShellErrorEvent so the notification-bell retains history
        // even after the dialog is dismissed.
        EventBus.emit(
            ShellErrorEvent(
                cause = e,
                title = "Indexing Failed",
                errorMessage = "Failed to index files [$displayNames]: ${e.message ?: e.javaClass.simpleName}",
            ),
        )
    }

    /**
     * Save pending segment mappings to the database.
     *
     * Always clears [pendingMappings], on success and failure, so a retry never resends
     * the same mappings and cascades FK errors.
     *
     * Throws on any database error so the caller ([flushSnapshot] / [flushRemainingSegments])
     * can return `false` and stop the indexing loop immediately.
     */
    private fun savePendingMappings() {
        if (pendingMappings.isEmpty()) return

        try {
            // Group by file path for batch insertion
            val groupedByFile = pendingMappings.groupBy { it.first }

            for ((filePath, mappings) in groupedByFile) {
                val segmentData = mappings.map { (_, segmentId, chunkIndex) ->
                    segmentId to chunkIndex
                }
                segmentRepository.saveSegmentMappings(containerId, filePath, segmentData)
            }

            log.trace("Saved {} segment mappings to database", pendingMappings.size)
            pendingMappings.clear()
        } catch (e: Exception) {
            // Always clear so the next call doesn't retry and trigger another FK error
            pendingMappings.clear()
            if (e.isForeignKeyViolation()) {
                // Expected when the project is deleted while indexing is still running.
                // Logged as WARN — not an application error.
                log.warn(
                    "Project {} no longer exists in DB — abandoning segment mapping saves. " +
                        "This is expected when a project is deleted while indexing is in progress.",
                    containerId,
                    e,
                )
            } else {
                log.error("Failed to save segment mappings: {}", e.message, e)
            }
            throw e // propagate so the caller returns false and the indexing loop stops
        }
    }

    private fun Exception.isForeignKeyViolation(): Boolean = message?.contains("SQLITE_CONSTRAINT_FOREIGNKEY") == true ||
        cause?.message?.contains("SQLITE_CONSTRAINT_FOREIGNKEY") == true

    /**
     * Returns true when the embedding server rejects a segment because its token count
     * exceeds the model's physical batch/context size.
     *
     * Matches error messages like:
     * - "input (767 tokens) is too large to process. increase the physical batch size (current batch size: 512)"
     * - "input is too large" / "too many tokens"
     */
    private fun Exception.isInputTooLargeError(): Boolean {
        val msg = message?.lowercase().orEmpty()
        val causeMsg = cause?.message?.lowercase().orEmpty()
        return msg.contains("too large") || msg.contains("too many tokens") ||
            causeMsg.contains("too large") || causeMsg.contains("too many tokens")
    }

    /**
     * Remove all segments for a file from both the embedding store, keyword index, and tracking database
     */
    fun removeFileFromIndex(filePath: Path) {
        try {
            val segmentIds = segmentRepository.getSegmentIdsForFile(containerId, filePath)

            if (segmentIds.isNotEmpty()) {
                log.trace("Found {} segments for file {} - removing from hybrid index", segmentIds.size, filePath.fileName)

                // Remove from embedding store
                embeddingStore.removeAll(segmentIds)
                log.trace("Removed {} embeddings from vector store", segmentIds.size)

                // Remove from keyword index
                luceneIndexer.removeFile(filePath.toString())
                log.trace("Removed segments from keyword index for file {}", filePath.fileName)

                // Remove from database
                val removed = segmentRepository.removeSegmentMappingsForFile(containerId, filePath)
                log.trace("Removed {} segment mappings from database for file {}", removed, filePath.fileName)
            } else {
                log.trace("No segments found for file {}", filePath.fileName)
            }
        } catch (e: Exception) {
            log.error("Failed to remove file from hybrid index: {}", filePath.fileName, e)
        }
    }

    /**
     * Remove all segments for every file under [dirPath] from the embedding store,
     * keyword index, and tracking database.
     */
    fun removeDirectoryFromIndex(dirPath: Path) {
        try {
            val dirPrefix = dirPath.toAbsolutePath().toString()
            val segmentIds = segmentRepository.getSegmentIdsForDirectory(containerId, dirPrefix)

            if (segmentIds.isNotEmpty()) {
                log.debug("Removing {} segments for directory {} from hybrid index", segmentIds.size, dirPath.fileName)

                // Remove from embedding store
                embeddingStore.removeAll(segmentIds)

                // Remove from Lucene keyword index (entries are keyed by file path string,
                // so removal is per-file; re-query for distinct paths under this dir).
                luceneIndexer.removeDirectory(dirPrefix)

                // Remove all DB mappings under this directory prefix
                val removed = segmentRepository.removeSegmentMappingsForDirectory(containerId, dirPrefix)
                log.debug("Removed {} segment mappings from database for directory {}", removed, dirPath.fileName)
            } else {
                log.debug("No segments found under directory {}", dirPath.fileName)
            }
        } catch (e: Exception) {
            log.error("Failed to remove directory from hybrid index: {}", dirPath.fileName, e)
        }
    }

    private fun generateSegmentId(segment: TextSegment): String {
        val filePath = segment.metadata().getString("file_path") ?: "unknown"
        val chunkIndex = segment.metadata().getInteger("chunk_index") ?: 0

        // Hash the file path to a fixed 8-character hex string for compact, deterministic IDs
        val fileHash = filePath.hashCode().toString(16).padStart(8, '0')

        return "$containerId:$fileHash:$chunkIndex"
    }
}
