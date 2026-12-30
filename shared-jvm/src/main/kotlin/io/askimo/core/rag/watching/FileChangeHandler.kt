/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.watching

import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.user.FileRemovedFromIndexEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.filter.FilterChain
import io.askimo.core.rag.indexing.DocumentSummaryIndexer
import io.askimo.core.rag.indexing.HybridIndexer
import io.askimo.core.rag.indexing.ResourceContentProcessor
import kotlinx.coroutines.CancellationException
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.walk

/**
 * Handles file change events from the file watcher
 */
class FileChangeHandler(
    private val containerId: String,
    private val containerName: String,
    private val containerType: IndexingContainerType,
    embeddingStore: EmbeddingStore<TextSegment>,
    embeddingModel: EmbeddingModel,
    appContext: AppContext,
) {
    private val log = logger<FileChangeHandler>()
    private val resourceContentProcessor = ResourceContentProcessor(appContext)
    private val batchIndexer = HybridIndexer(embeddingStore, embeddingModel, containerId)
    private val documentSummaryIndexer = DocumentSummaryIndexer(containerId, embeddingModel, appContext)

    private val filterChain: FilterChain = FilterChain.DEFAULT

    /**
     * Check if a path should be excluded from indexing
     */
    private fun shouldExcludePath(path: Path): Boolean = filterChain.shouldExcludePath(path)

    /**
     * Handle a file change event
     */
    suspend fun handleFileChange(filePath: Path, kind: WatchEvent.Kind<*>) {
        if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
            log.debug("Path deleted: {}, removing from index...", filePath.fileName)
            batchIndexer.removeDirectoryFromIndex(filePath)
            batchIndexer.removeFileFromIndex(filePath)
            documentSummaryIndexer.removeFile(filePath)
            EventBus.emit(
                FileRemovedFromIndexEvent(
                    containerId = containerId,
                    containerName = containerName,
                    containerType = containerType,
                    fileName = filePath.fileName.toString(),
                ),
            )
            return
        }

        // New directory created — index all files inside it
        if (kind == StandardWatchEventKinds.ENTRY_CREATE && filePath.isDirectory()) {
            log.debug("Directory created: {}, indexing all files inside...", filePath.fileName)
            EventBus.emit(
                IndexingStartedEvent(
                    containerId = containerId,
                    containerName = containerName,
                    containerType = containerType,
                ),
            )
            try {
                var indexedCount = 0
                filePath.walk()
                    .filter { it.isRegularFile() && !shouldExcludePath(it) }
                    .forEach { file ->
                        if (reindexFile(file)) indexedCount++
                    }
                batchIndexer.flushRemainingSegments()
                EventBus.emit(
                    IndexingCompletedEvent(
                        containerId = containerId,
                        containerName = containerName,
                        containerType = containerType,
                        filesIndexed = indexedCount,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to index new directory {}", filePath.fileName, e)
                EventBus.emit(
                    IndexingFailedEvent(
                        containerId = containerId,
                        containerName = containerName,
                        containerType = containerType,
                        errorMessage = e.message ?: "Failed to index new directory ${filePath.fileName}",
                    ),
                )
            }
            return
        }

        // For CREATE/MODIFY events on files, check if file exists and is not excluded
        if (!filePath.isRegularFile() || shouldExcludePath(filePath)) {
            return
        }

        when (kind) {
            StandardWatchEventKinds.ENTRY_CREATE,
            StandardWatchEventKinds.ENTRY_MODIFY,
            -> {
                log.debug("File changed: {}, re-indexing...", filePath.fileName)
                EventBus.emit(
                    IndexingStartedEvent(
                        containerId = containerId,
                        containerName = containerName,
                        containerType = containerType,
                    ),
                )
                val isSuccess = reindexFile(filePath)
                if (isSuccess) {
                    EventBus.emit(
                        IndexingCompletedEvent(
                            containerId = containerId,
                            containerName = containerName,
                            containerType = containerType,
                            filesIndexed = 1,
                        ),
                    )
                } else {
                    EventBus.emit(
                        IndexingFailedEvent(
                            containerId = containerId,
                            containerName = containerName,
                            containerType = containerType,
                            errorMessage = "Failed to re-index '${filePath.fileName}'",
                        ),
                    )
                }
            }
        }
    }

    /**
     * Re-index a file. Returns `true` if the file was (re-)indexed successfully or
     * intentionally skipped (e.g. blank/no extractable content), `false` if an error occurred.
     *
     * Delegates to [ResourceContentProcessor.createSegmentsForFile] — the same facade the local
     * coordinators use — instead of duplicating its text-vs-line-aware chunking branch, so the
     * two paths can never drift out of sync.
     */
    private suspend fun reindexFile(filePath: Path): Boolean {
        if (!filePath.exists()) {
            log.warn("Cannot re-index non-existent file: ${filePath.fileName}")
            return false
        }

        try {
            batchIndexer.removeFileFromIndex(filePath)

            val fullText = resourceContentProcessor.extractTextFromFile(filePath)
            val documentSummary = fullText?.let { documentSummaryIndexer.indexIfEnabled(filePath, it) }

            // Reuse the already-extracted text instead of re-extracting (avoids a second
            // Tika parse per file); falls back to null rather than re-attempting extraction.
            val segments = fullText?.let { resourceContentProcessor.createSegmentsForFile(filePath, it, documentSummary) }
            if (segments.isNullOrEmpty()) {
                log.debug("No valid chunks created for file: {}", filePath.fileName)
                return true
            }

            for (segment in segments) {
                batchIndexer.addSegmentToBatch(segment.clean, filePath, segment.embedInput)
            }
            batchIndexer.flushRemainingSegments()

            log.debug("Re-indexed {} ({} chunks)", filePath.fileName, segments.size)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Failed to re-index file {}", filePath.fileName, e)
            return false
        }
    }
}
