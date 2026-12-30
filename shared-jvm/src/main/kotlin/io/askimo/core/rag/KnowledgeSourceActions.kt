/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.internal.IndexRemovalEvent
import io.askimo.core.event.internal.KnowledgeSourceRescanRequestedEvent
import io.askimo.core.event.internal.KnowledgeSourceWatchToggledEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.indexing.IndexingCoordinatorFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

/**
 * Actions on a single knowledge source of an already-indexed container: removing its index,
 * turning change watching on or off, and rescanning it.
 * Change watchers started by [handleWatchToggle] run in the given scope.
 */
internal class KnowledgeSourceActions(
    private val appContext: AppContext,
    private val scope: CoroutineScope,
    private val resolver: ContainerResolver,
    private val registry: IndexRegistry,
) {
    private val log = logger<KnowledgeSourceActions>()

    fun handleRemove(event: IndexRemovalEvent) {
        try {
            val containerKey = ContainerKey(event.containerId, event.containerType)
            val knowledgeSource = event.knowledgeSource

            if (registry.removeSource(containerKey, knowledgeSource)) {
                log.info("Removed index for knowledge source ${knowledgeSource.resourceIdentifier} from container ${event.containerId}")
            } else {
                // No live coordinator (e.g. app restart, or edited from the list without opening
                // the detail view) — fall back to persisted-state cleanup so the source's
                // vectors/Lucene entries/segment mappings don't get silently left behind.
                log.warn(
                    "No live coordinator for knowledge source ${knowledgeSource.resourceIdentifier} in " +
                        "container ${event.containerId} — falling back to persisted-state cleanup",
                )
                removePersistedIndexForSource(event.containerId, event.containerType, knowledgeSource)
            }
        } catch (e: Exception) {
            log.error("Failed to handle index removal request for container ${event.containerId}", e)
        }
    }

    suspend fun handleWatchToggle(event: KnowledgeSourceWatchToggledEvent) {
        try {
            toggleWatching(event)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error(
                "The request to toggle change tracking could not be processed ${event.containerId}",
                e,
            )
        }
    }

    suspend fun handleRescan(event: KnowledgeSourceRescanRequestedEvent) {
        try {
            rescan(event)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error(
                "The request to rescan knowledge source could not be processed for container ${event.containerId}",
                e,
            )
        }
    }

    private suspend fun toggleWatching(event: KnowledgeSourceWatchToggledEvent) {
        val knowledgeSource = event.knowledgeSource
        val coordinator = registry.findCoordinator(ContainerKey(event.containerId, event.containerType), knowledgeSource)
        if (coordinator == null) {
            log.warn("No coordinator found for knowledge source ${knowledgeSource.resourceIdentifier} in container ${event.containerId}")
            return
        }

        if (event.shouldWatchForChanges) {
            try {
                coordinator.startWatching(scope)
            } catch (e: Exception) {
                log.error("Failed to start watching for container ${event.containerId}", e)
                EventBus.emit(
                    AppErrorEvent(
                        title = "Failed to watch knowledge source for changes",
                        message = e.message.takeIf { !it.isNullOrBlank() } ?: "Unknown error",
                    ),
                )
            }
        } else {
            coordinator.stopWatching()
        }

        log.info(
            "Updated watch state for knowledge source ${knowledgeSource.resourceIdentifier} " +
                "in container ${event.containerId} (watching=${event.shouldWatchForChanges})",
        )
    }

    private suspend fun rescan(event: KnowledgeSourceRescanRequestedEvent) {
        val knowledgeSource = event.knowledgeSource
        val coordinator = registry.findCoordinator(ContainerKey(event.containerId, event.containerType), knowledgeSource)
        if (coordinator == null) {
            log.warn("No coordinator found for knowledge source ${knowledgeSource.resourceIdentifier} in container ${event.containerId}")
            EventBus.emit(
                rescanFailed(
                    "${knowledgeSource.resourceIdentifier} hasn't finished indexing yet. " +
                        "Try rescanning again once indexing completes.",
                ),
            )
            return
        }

        try {
            if (coordinator.startIndexing()) {
                EventBus.emit(
                    IndexingCompletedEvent(
                        containerId = event.containerId,
                        containerName = resolver.resolve(event.containerId, event.containerType)?.name.orEmpty(),
                        containerType = event.containerType,
                        filesIndexed = coordinator.progress.value.processedFiles,
                        skippedFileNames = coordinator.progress.value.skippedFileNames,
                    ),
                )
            } else {
                log.warn(
                    "Rescan did not complete successfully for knowledge source " +
                        "${knowledgeSource.resourceIdentifier} in container ${event.containerId}",
                )
                EventBus.emit(rescanFailed("Rescan of ${knowledgeSource.resourceIdentifier} did not complete successfully."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Failed to rescan knowledge source for container ${event.containerId}", e)
            EventBus.emit(rescanFailed(e.message.takeIf { !it.isNullOrBlank() } ?: "Unknown error"))
        }
    }

    private fun rescanFailed(message: String) = AppErrorEvent(title = "Failed to rescan knowledge source", message = message)

    /**
     * Fallback cleanup for [handleRemove] when no live coordinator exists: builds a throwaway
     * coordinator (not registered) just to reuse its polymorphic
     * [io.askimo.core.rag.indexing.IndexingCoordinator.clearAll], instead of duplicating
     * per-source-type deletion logic here. Uses the *stored* embedding dimension, so no live
     * embedding call is required.
     */
    private fun removePersistedIndexForSource(
        containerId: String,
        containerType: IndexingContainerType,
        knowledgeSource: KnowledgeSourceConfig,
    ) {
        val dimension = RagUtils.getStoredEmbeddingDimension(containerId)
        if (dimension == null) {
            log.debug(
                "No stored index metadata for container $containerId — nothing to clean up for " +
                    "knowledge source ${knowledgeSource.resourceIdentifier}",
            )
            return
        }

        val embeddingModel = try {
            appContext.getEmbeddingModel()
        } catch (e: Exception) {
            log.warn(
                "Cannot reconstruct coordinator to remove knowledge source " +
                    "${knowledgeSource.resourceIdentifier} from container $containerId — no embedding " +
                    "model available (${e.message ?: e.javaClass.simpleName}). Persisted index data for this source was left in place.",
            )
            return
        }

        val coordinator = IndexingCoordinatorFactory.createCoordinator(
            containerId = containerId,
            containerName = resolver.resolve(containerId, containerType)?.name ?: containerId,
            containerType = containerType,
            knowledgeSource = knowledgeSource,
            embeddingStore = RagUtils.getEmbeddingStoreWithDimension(containerId, dimension),
            embeddingModel = embeddingModel,
            appContext = appContext,
        )
        try {
            coordinator.clearAll()
            log.info(
                "Removed persisted index for knowledge source ${knowledgeSource.resourceIdentifier} " +
                    "from container $containerId (no live coordinator was present)",
            )
        } finally {
            coordinator.close()
        }
    }
}
