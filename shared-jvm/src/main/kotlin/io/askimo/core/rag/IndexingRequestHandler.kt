/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.exception.ModelNotFoundException
import dev.langchain4j.model.embedding.EmbeddingModel
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.exception.EmbeddingModelNotConfiguredException
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import io.askimo.core.rag.state.IndexStatus
import kotlinx.coroutines.CancellationException

/**
 * Turns an [IndexingRequestedEvent] or a [ReIndexEvent] into a [ContainerIndexer] run: checks the
 * embedding model, discards an index the current model can't use, and skips requests that are
 * already satisfied or in progress.
 */
internal class IndexingRequestHandler(
    private val appContext: AppContext,
    private val resolver: ContainerResolver,
    private val registry: IndexRegistry,
    private val progress: IndexProgressTracker,
    private val indexer: ContainerIndexer,
) {
    private val log = logger<IndexingRequestHandler>()

    suspend fun handleIndexingRequest(event: IndexingRequestedEvent) {
        try {
            indexRequestedContainer(event)
        } catch (e: CancellationException) {
            // Job cancelled (e.g. container deleted while indexing) — not an error, but it
            // must propagate so the job actually stops.
            throw e
        } catch (e: EmbeddingModelNotConfiguredException) {
            // No embedding model configured — a normal, recoverable state surfaced via the
            // "configure embedding model" banner, not an unexpected error. Skip quietly.
            log.debug("Skipping indexing for container ${event.containerId}: ${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            reportIndexingFailure(event, e)
        }
    }

    /**
     * Handle a re-index request. Re-index always takes priority — if the container was
     * indexing, that job has already been cancelled by the caller. Everything stored for the
     * container is wiped and rebuilt with the current embedding model, with watching on.
     */
    suspend fun handleReIndexRequest(event: ReIndexEvent) {
        try {
            reIndexContainer(event)
        } catch (e: CancellationException) {
            // Job cancelled (e.g. container deleted while re-indexing) — not an error, but it
            // must propagate so the job actually stops.
            throw e
        } catch (e: EmbeddingModelNotConfiguredException) {
            log.debug("Skipping re-index for container ${event.containerId}: ${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            reportReIndexFailure(event, e)
        }
    }

    private suspend fun indexRequestedContainer(event: IndexingRequestedEvent) {
        val containerId = event.containerId
        val containerKey = ContainerKey(containerId, event.containerType)

        // Create the embedding model early so we can check the dimension before anything else
        val embeddingModel = availableEmbeddingModel()
        val current = EmbeddingIdentity(
            dimension = RagUtils.getDimensionForModel(embeddingModel),
            modelId = appContext.activeEmbeddingModelIdentity(),
        )

        // If the container was previously indexed with an incompatible embedding model or
        // index format, wipe the stale data and re-index from scratch.
        val stored = StoredIndexInfo.read(containerId)
        if (stored.isStaleFor(current)) {
            wipeStaleIndex(containerKey, stored, current)
        } else if (event.knowledgeSources == null && isAlreadyHandled(containerKey)) {
            return
        }

        // Reuse an already-open store for this container/path instead of opening a second
        // JVector instance backed by the same persistence path — that would let watcher
        // updates write through different in-memory instances and lose/overwrite vectors.
        val embeddingStore = registry.embeddingStoreFor(containerKey)
            ?: RagUtils.getEmbeddingStoreWithDimension(containerId, current.dimension)

        val container = resolver.resolveOrNull(containerId, event.containerType, "indexing") ?: return

        // Specific sources (e.g. newly added reference material) are indexed alone and their
        // coordinators appended to the existing ones; otherwise the whole container is indexed.
        val newSources = event.knowledgeSources
        if (newSources != null) {
            log.info("Indexing {} new knowledge source(s) for container $containerId", newSources.size)
        }
        indexer.index(
            IndexRequest(
                container = container,
                knowledgeSources = newSources ?: container.knowledgeSources,
                embeddingStore = embeddingStore,
                embeddingModel = embeddingModel,
                embeddingModelId = current.modelId,
                shouldWatchForChanges = event.shouldWatchForChanges,
                shouldAppendCoordinators = newSources != null,
            ),
        )
    }

    private fun wipeStaleIndex(containerKey: ContainerKey, stored: StoredIndexInfo, current: EmbeddingIdentity) {
        log.warn(
            "Stale index detected for container {} (dimension stored={}, current={}; " +
                "model stored={}, current={}; index format stored={}, current={}). " +
                "Clearing stale index data and re-indexing.",
            containerKey.id,
            stored.dimension,
            current.dimension,
            stored.modelId,
            current.modelId,
            stored.formatVersion,
            RagUtils.CURRENT_INDEX_FORMAT_VERSION,
        )
        registry.wipeIndex(containerKey)
    }

    /**
     * Guard against duplicate whole-container requests: true when the container is already
     * fully indexed (its progress is re-broadcast) or is being indexed right now.
     */
    private fun isAlreadyHandled(containerKey: ContainerKey): Boolean {
        val existing = registry.coordinatorsFor(containerKey) ?: return false

        if (existing.all { it.progress.value.isComplete }) {
            log.debug("Container ${containerKey.id} already indexed, skipping duplicate request")
            progress.reportAlreadyIndexed(containerKey.id, containerKey.type, existing)
            return true
        }

        if (existing.any { it.progress.value.status == IndexStatus.INDEXING }) {
            log.debug("Container ${containerKey.id} is currently being indexed, skipping duplicate request")
            return true
        }
        return false
    }

    private suspend fun reIndexContainer(event: ReIndexEvent) {
        val containerId = event.containerId
        val container = resolver.resolveOrNull(containerId, event.containerType, "re-indexing") ?: return

        val embeddingModel = availableEmbeddingModel()
        val embeddingModelId = appContext.activeEmbeddingModelIdentity()

        registry.remove(containerId, event.containerType, deleteContainerFolder = false)
        log.info("Cleaned up existing index data for container $containerId, starting re-index")

        val dimension = RagUtils.getDimensionForModel(embeddingModel)
        indexer.index(
            IndexRequest(
                container = container,
                knowledgeSources = container.knowledgeSources,
                embeddingStore = RagUtils.getEmbeddingStoreWithDimension(containerId, dimension),
                embeddingModel = embeddingModel,
                embeddingModelId = embeddingModelId,
                shouldWatchForChanges = true,
            ),
        )
    }

    private suspend fun reportIndexingFailure(event: IndexingRequestedEvent, cause: Exception) {
        log.error("Failed to handle indexing request for container ${event.containerId}", cause)

        val message = ExceptionHandler.handle(cause, contextId = event.containerId)
        EventBus.emit(
            AppErrorEvent(
                title = LocalizationManager.getString("error.indexing.failed.title"),
                message = message,
            ),
        )
        progress.reportFailure(event.containerId, event.containerId, event.containerType, message)
    }

    private suspend fun reportReIndexFailure(event: ReIndexEvent, cause: Exception) {
        log.error("Failed to handle re-index request for container ${event.containerId}", cause)

        val message = cause.message.takeIf { !it.isNullOrBlank() } ?: "Unknown error"
        EventBus.emit(
            AppErrorEvent(
                title = "Failed to index knowledge source for container",
                message = message,
            ),
        )
        progress.reportFailure(event.containerId, event.containerId, event.containerType, message)
    }

    private fun availableEmbeddingModel(): EmbeddingModel = appContext.getEmbeddingModel().also(::checkEmbeddingModelAvailable)

    private fun checkEmbeddingModelAvailable(embeddingModel: EmbeddingModel) {
        try {
            embeddingModel.embed(TextSegment.from("ping"))
        } catch (e: ModelNotFoundException) {
            throw embeddingModelNotFound(e)
        } catch (e: Exception) {
            if (e.message?.contains("model not found", ignoreCase = true) == true) {
                throw embeddingModelNotFound(e)
            }
            throw e
        }
    }

    private fun embeddingModelNotFound(cause: Exception): ModelNotFoundException {
        val detail = cause.message ?: cause.javaClass.simpleName
        log.error("Embedding model not found: $detail")
        return ModelNotFoundException("Embedding model not found: $detail", cause)
    }
}
