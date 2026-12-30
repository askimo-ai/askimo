/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainer
import io.askimo.core.rag.indexing.IndexingCoordinator
import io.askimo.core.rag.indexing.IndexingCoordinatorFactory
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

/** Bucket label for an index duration, as reported to analytics. */
internal fun indexDurationBucket(durationMs: Long): String = when {
    durationMs < 5_000L -> "<5s"
    durationMs < 30_000L -> "5-30s"
    else -> ">30s"
}

/**
 * Indexes one container: creates a coordinator per knowledge source, runs them one after the
 * other and reports the outcome. Used by both initial indexing and re-indexing.
 *
 * Change watchers of successfully indexed sources run in the given scope. The queued notice
 * names the container returned by `blockingContainerName`, the one whose task is currently
 * executing.
 */
internal class ContainerIndexer(
    private val appContext: AppContext,
    private val scope: CoroutineScope,
    private val registry: IndexRegistry,
    private val progress: IndexProgressTracker,
    private val blockingContainerName: () -> String?,
) {
    private val log = logger<ContainerIndexer>()

    suspend fun index(request: IndexRequest) {
        val container = request.container
        val containerKey = ContainerKey(container.id, container.type)
        val indexingStartMs = System.currentTimeMillis()

        val dimension = RagUtils.getDimensionForModel(request.embeddingModel)
        RagUtils.saveEmbeddingMetadata(container.id, dimension, request.embeddingModelId)

        // Register the store so the registry can close it and free in-memory vectors
        registry.registerEmbeddingStore(containerKey, request.embeddingStore)

        val coordinators = createCoordinators(request) ?: return
        registry.registerCoordinators(containerKey, coordinators, request.shouldAppendCoordinators)

        announceStart(container)

        // Index sources sequentially — the embedding endpoint (Docker AI, Ollama, etc.)
        // handles one request at a time; parallel calls would just queue up and appear stuck.
        val isSuccess = coordinators.map { indexSource(container.id, it) }.all { it }

        if (isSuccess) {
            completeIndexing(request, coordinators, indexingStartMs)
        } else {
            failIndexing(container, coordinators)
        }

        log.info(
            "Indexing ${if (isSuccess) "completed" else "failed"} for container ${container.id} " +
                "(${coordinators.size} knowledge source(s))",
        )
    }

    /** One coordinator per source, or null (after reporting the failure) when one can't be created. */
    private suspend fun createCoordinators(request: IndexRequest): List<IndexingCoordinator<*>>? {
        val container = request.container
        return try {
            request.knowledgeSources.map { source ->
                IndexingCoordinatorFactory.createCoordinator(
                    containerId = container.id,
                    containerName = container.name,
                    containerType = container.type,
                    knowledgeSource = source,
                    embeddingStore = request.embeddingStore,
                    embeddingModel = request.embeddingModel,
                    appContext = appContext,
                )
            }
        } catch (e: Exception) {
            log.error("Failed to create indexing coordinators for container ${container.id}", e)
            progress.reportFailure(container.id, container.name, container.type, e.message ?: "Failed to create indexing coordinators")
            null
        }
    }

    /** Notifies the UI that the container is now indexing (and, if it waited in the queue, that it left it). */
    private suspend fun announceStart(container: IndexingContainer) {
        if (progress.flow(container.id, container.type).value.status == IndexStatus.QUEUED) {
            EventBus.emit(
                IndexingQueuedEvent(
                    containerId = container.id,
                    containerName = container.name,
                    containerType = container.type,
                    blockedByContainerName = blockingContainerName() ?: container.name,
                ),
            )
        }

        progress.update(container.id, container.type, IndexProgress(status = IndexStatus.INDEXING))
        EventBus.emit(
            IndexingStartedEvent(
                containerId = container.id,
                containerName = container.name,
                containerType = container.type,
            ),
        )
    }

    /** Runs one source's indexing, returning whether it succeeded. */
    private suspend fun indexSource(containerId: String, coordinator: IndexingCoordinator<*>): Boolean {
        val sourceId = coordinator.knowledgeSourceConfig.resourceIdentifier
        val current = coordinator.progress.value

        return when {
            current.status == IndexStatus.INDEXING -> {
                log.debug("Coordinator for {} is already indexing — skipping duplicate startIndexing", sourceId)
                true
            }

            current.isComplete -> {
                log.debug("Coordinator for {} is already complete — skipping startIndexing", sourceId)
                true
            }

            else -> {
                log.info("Starting indexing for knowledge source: {}", sourceId)
                try {
                    coordinator.startIndexing()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.error("Failed to index knowledge source for container $containerId", e)
                    false
                }
            }
        }
    }

    private suspend fun completeIndexing(
        request: IndexRequest,
        coordinators: List<IndexingCoordinator<*>>,
        indexingStartMs: Long,
    ) {
        val container = request.container
        if (request.shouldWatchForChanges) {
            startWatching(container.id, coordinators)
        }

        val totals = IndexTotals.of(coordinators)
        Analytics.track(
            AnalyticsEvent.RAG_INDEXED,
            mapOf(
                "file_count" to totals.processedFiles.toString(),
                "index_duration_bucket" to indexDurationBucket(System.currentTimeMillis() - indexingStartMs),
                "container_type" to container.type.name,
            ),
        )

        EventBus.emit(
            IndexingCompletedEvent(
                containerId = container.id,
                containerName = container.name,
                containerType = container.type,
                filesIndexed = totals.processedFiles,
                skippedFileNames = totals.skippedFileNames,
            ),
        )
        progress.update(container.id, container.type, totals.toProgress(IndexStatus.READY))
    }

    private fun startWatching(containerId: String, coordinators: List<IndexingCoordinator<*>>) {
        coordinators.forEach { coordinator ->
            try {
                if (shouldWatch(coordinator)) {
                    coordinator.startWatching(scope)
                }
            } catch (e: Exception) {
                log.error("Failed to start watching for container $containerId", e)
            }
        }
    }

    /** Local folders honor their own `watchForChanges` setting; every other source type is always watched. */
    private fun shouldWatch(coordinator: IndexingCoordinator<*>): Boolean = when (val config = coordinator.knowledgeSourceConfig) {
        is LocalFoldersKnowledgeSourceConfig -> config.shouldWatchForChanges
        else -> true
    }

    private suspend fun failIndexing(container: IndexingContainer, coordinators: List<IndexingCoordinator<*>>) {
        val errors = coordinators
            .mapNotNull { it.progress.value.error }
            .joinToString("; ")
            .takeIf { it.isNotEmpty() } ?: "Unknown error"

        progress.reportFailure(container.id, container.name, container.type, errors)
    }
}
