/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.event.EventBus
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.indexing.IndexingCoordinator
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Holds one persistent progress [MutableStateFlow] per container, updated eagerly at every
 * state transition. This ensures a progress flow always returns the current state immediately,
 * even when a ViewModel subscribes after the event was emitted (hot flow miss).
 */
internal class IndexProgressTracker(
    private val resourceCollectionRepository: ResourceCollectionRepository,
    private val resolver: ContainerResolver,
) {
    private val log = logger<IndexProgressTracker>()

    private val flows = ConcurrentHashMap<ContainerKey, MutableStateFlow<IndexProgress>>()

    fun flow(containerId: String, containerType: IndexingContainerType): MutableStateFlow<IndexProgress> = flows.getOrPut(ContainerKey(containerId, containerType)) { MutableStateFlow(IndexProgress()) }

    fun update(containerId: String, containerType: IndexingContainerType, progress: IndexProgress) {
        flow(containerId, containerType).value = progress
        persistCollectionIndexStatus(containerId, containerType, progress.status, progress.error)
    }

    /** Marks a container as waiting in the queue behind [blockedByName]. */
    fun markQueued(containerId: String, containerType: IndexingContainerType, blockedByName: String?) {
        update(containerId, containerType, IndexProgress(status = IndexStatus.QUEUED, blockedByName = blockedByName))
    }

    /** Publishes an [IndexingFailedEvent] and moves the container to [IndexStatus.FAILED]. */
    suspend fun reportFailure(
        containerId: String,
        containerName: String,
        containerType: IndexingContainerType,
        errorMessage: String,
    ) {
        EventBus.emit(
            IndexingFailedEvent(
                containerId = containerId,
                containerName = containerName,
                containerType = containerType,
                errorMessage = errorMessage,
            ),
        )
        update(containerId, containerType, IndexProgress(status = IndexStatus.FAILED, error = errorMessage))
    }

    /**
     * Persist the indexing status to the database for resource collections so it survives
     * app restarts and can be shown in list/detail views without depending on live in-memory
     * event state. No-op for projects (which don't currently persist index status).
     */
    private fun persistCollectionIndexStatus(
        containerId: String,
        containerType: IndexingContainerType,
        status: IndexStatus,
        error: String? = null,
    ) {
        if (containerType != IndexingContainerType.RESOURCE_COLLECTION) return
        try {
            resourceCollectionRepository.updateIndexStatus(containerId, status, error)
        } catch (e: Exception) {
            log.warn("Failed to persist index status for resource collection $containerId", e)
        }
    }

    /**
     * On fresh startup no indexing job can genuinely still be running. Any resource collection
     * persisted as [IndexStatus.QUEUED] or [IndexStatus.INDEXING] from a previous run must
     * therefore have been interrupted (app crash, force-quit, OS kill) rather than still in
     * progress. Mark those as [IndexStatus.FAILED] so the collections list surfaces an
     * actionable retry affordance instead of showing a permanently-spinning "Indexing…" row
     * that will never complete on its own.
     */
    fun recoverInterruptedIndexingStatuses() {
        try {
            val recoveredIds = resourceCollectionRepository.markInterruptedIndexingAsFailed(
                error = "Indexing was interrupted before it could finish (app was closed or crashed). Click reindex to retry.",
            )
            if (recoveredIds.isNotEmpty()) {
                log.warn(
                    "Recovered {} resource collection(s) left in QUEUED/INDEXING from a previous run " +
                        "— marked as FAILED so they can be retried on demand: {}",
                    recoveredIds.size,
                    recoveredIds,
                )
            }
        } catch (e: Exception) {
            log.warn("Failed to recover interrupted index statuses on startup", e)
        }
    }

    /**
     * Re-broadcasts current progress for a container whose indexing request was deduped
     * because it's already fully indexed. Without this, a late/re-subscribed listener (e.g.
     * a ViewModel created after indexing finished, defaulting to NOT_STARTED) would never
     * learn the container is READY/WATCHING and would show "waiting to start" forever.
     */
    fun reportAlreadyIndexed(
        containerId: String,
        containerType: IndexingContainerType,
        existingCoordinators: List<IndexingCoordinator<*>>,
    ) {
        val isWatching = existingCoordinators.any { it.progress.value.status == IndexStatus.WATCHING }
        val totals = IndexTotals.of(existingCoordinators)

        update(containerId, containerType, totals.toProgress(if (isWatching) IndexStatus.WATCHING else IndexStatus.READY))

        EventBus.post(
            IndexingCompletedEvent(
                containerId = containerId,
                containerName = containerNameOrId(containerId, containerType),
                containerType = containerType,
                filesIndexed = totals.processedFiles,
                skippedFileNames = totals.skippedFileNames,
            ),
        )
    }

    private fun containerNameOrId(containerId: String, containerType: IndexingContainerType): String = try {
        resolver.resolve(containerId, containerType)?.name
    } catch (e: Exception) {
        log.warn("Failed to resolve container name for already-indexed report: $containerId", e)
        null
    } ?: containerId
}
