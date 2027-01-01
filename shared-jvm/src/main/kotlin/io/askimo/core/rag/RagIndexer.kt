/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.context.AppContext
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ContainerDeletedEvent
import io.askimo.core.event.internal.IndexRemovalEvent
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.KnowledgeSourceRescanRequestedEvent
import io.askimo.core.event.internal.KnowledgeSourceWatchToggledEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Manager for RAG (Retrieval-Augmented Generation) indexing of any
 * [io.askimo.core.rag.container.IndexingContainer]
 * — a [io.askimo.core.chat.domain.Project] or a [io.askimo.core.chat.domain.ResourceCollection].
 * Each container can have multiple coordinators — one per knowledge source.
 *
 * Concurrency model: a single [Channel]-based queue ensures only one indexing job runs at a
 * time across all containers (projects and collections alike). This avoids aggressive
 * concurrent embedding calls to remote endpoints (Ollama, Docker AI, etc.). A [ReIndexEvent]
 * or [ContainerDeletedEvent] for the currently-running container cancels it immediately;
 * other containers wait their turn in the FIFO queue.
 *
 * This class owns the event wiring and the queue. The work itself lives in collaborators:
 * [IndexingRequestHandler] and [ContainerIndexer] index containers, [KnowledgeSourceActions]
 * handles single-source actions, [IndexRegistry] holds the live coordinators and
 * [IndexProgressTracker] the per-container progress.
 */
class RagIndexer(
    appContext: AppContext,
    projectRepository: ProjectRepository,
    resourceCollectionRepository: ResourceCollectionRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val log = logger<RagIndexer>()

    // ── Single-queue concurrency model ──────────────────────────────────────────────────────
    // A single consumer coroutine processes tasks one at a time. ReIndex and Delete preempt
    // a running job for the *same* container; otherwise tasks wait in FIFO order. One global
    // queue is shared by projects and resource collections so we never run concurrent
    // embedding calls against the same (often rate/cost limited) endpoint.

    private sealed interface IndexingTask {
        val containerId: String
        val containerType: IndexingContainerType

        val key: ContainerKey get() = ContainerKey(containerId, containerType)

        data class Index(
            override val containerId: String,
            override val containerType: IndexingContainerType,
            val event: IndexingRequestedEvent,
        ) : IndexingTask

        data class ReIndex(
            override val containerId: String,
            override val containerType: IndexingContainerType,
            val event: ReIndexEvent,
        ) : IndexingTask

        data class Delete(
            override val containerId: String,
            override val containerType: IndexingContainerType,
        ) : IndexingTask

        data class RemoveSource(
            override val containerId: String,
            override val containerType: IndexingContainerType,
            val event: IndexRemovalEvent,
        ) : IndexingTask

        data class ToggleWatch(
            override val containerId: String,
            override val containerType: IndexingContainerType,
            val event: KnowledgeSourceWatchToggledEvent,
        ) : IndexingTask

        data class RescanSource(
            override val containerId: String,
            override val containerType: IndexingContainerType,
            val event: KnowledgeSourceRescanRequestedEvent,
        ) : IndexingTask
    }

    // Key of the container whose task is currently executing. Written only by the consumer
    // coroutine; read by event-collectors to detect when to show QUEUED.
    @Volatile private var activeContainerKey: ContainerKey? = null

    // Active job reference — written by the consumer, read + cancelled by the ReIndexEvent
    // collector to preempt a running job immediately on re-index request.
    @Volatile private var activeJob: Job? = null

    // Name of the container currently being indexed. Set alongside activeContainerKey,
    // before the child job launches, so collectors that see one also see the other.
    @Volatile private var activeBlockingContainerName: String? = null

    private val taskChannel = Channel<IndexingTask>(capacity = Channel.UNLIMITED)

    // Prevents duplicate ReIndex tasks from piling up for a queued (non-active) container.
    // Uses ConcurrentHashMap.newKeySet for thread-safe add/remove/contains.
    private val pendingReIndexKeys = ConcurrentHashMap.newKeySet<ContainerKey>()

    private val resolver = ContainerResolver(projectRepository, resourceCollectionRepository)
    private val progress = IndexProgressTracker(resourceCollectionRepository, resolver)
    private val registry = IndexRegistry(progress)
    private val containerIndexer = ContainerIndexer(appContext, scope, registry, progress) { activeBlockingContainerName }
    private val requestHandler = IndexingRequestHandler(appContext, resolver, registry, progress, containerIndexer)
    private val sourceActions = KnowledgeSourceActions(appContext, scope, resolver, registry)

    init {
        progress.recoverInterruptedIndexingStatuses()

        listenFor(::onContainerDeleted)
        listenFor(::onReIndexRequested)
        listenFor(::onIndexingRequested)
        listenFor<IndexRemovalEvent> { event ->
            log.info("Indexing removal requested for ${event.containerType} ${event.containerId}")
            taskChannel.send(IndexingTask.RemoveSource(event.containerId, event.containerType, event))
        }
        listenFor<KnowledgeSourceWatchToggledEvent> { event ->
            log.info(
                "Watch toggle requested for ${event.containerType} ${event.containerId}, " +
                    "source ${event.knowledgeSource.resourceIdentifier}: ${event.shouldWatchForChanges}",
            )
            taskChannel.send(IndexingTask.ToggleWatch(event.containerId, event.containerType, event))
        }
        listenFor<KnowledgeSourceRescanRequestedEvent> { event ->
            log.info(
                "Rescan requested for ${event.containerType} ${event.containerId}, " +
                    "source ${event.knowledgeSource.resourceIdentifier}",
            )
            taskChannel.send(IndexingTask.RescanSource(event.containerId, event.containerType, event))
        }

        // Single consumer — one task at a time
        scope.launch {
            for (task in taskChannel) {
                runTask(task)
            }
        }
    }

    /** Stops handling events and cancels the running task by cancelling [scope]; the indexer can't be used afterwards. */
    fun close() {
        scope.cancel()
    }

    private inline fun <reified T : Event> listenFor(crossinline handler: suspend (T) -> Unit) {
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<T>()
                .collect { handler(it) }
        }
    }

    private suspend fun onContainerDeleted(event: ContainerDeletedEvent) {
        log.info("${event.containerType} deleted, cleaning up coordinator: ${event.containerId}")
        val taskKey = ContainerKey(event.containerId, event.containerType)
        if (activeContainerKey == taskKey) {
            // Cancel immediately so the consumer doesn't wait for the active job to finish.
            log.info("Container deleted while active — cancelling current indexing immediately: $taskKey")
            activeJob?.cancel()
        }
        taskChannel.send(IndexingTask.Delete(event.containerId, event.containerType))
    }

    private suspend fun onReIndexRequested(event: ReIndexEvent) {
        log.info("Re-index requested for ${event.containerType} ${event.containerId}: ${event.reason}")
        val taskKey = ContainerKey(event.containerId, event.containerType)
        val isActive = activeContainerKey == taskKey
        if (!isActive && !pendingReIndexKeys.add(taskKey)) {
            // Already queued for this container — ignore duplicate.
            log.debug("Re-index for container {} already queued, ignoring duplicate", taskKey)
            return
        }

        if (isActive) {
            // Cancel the running job immediately so the consumer's join() unblocks
            // right away instead of waiting for the current indexing to finish first
            // (otherwise it finishes normally, then re-index starts — two full cycles).
            log.info("Re-index for active container $taskKey — cancelling current indexing immediately")
            activeJob?.cancel()
        } else if (activeContainerKey != null) {
            // A different container is running; this one waits in the queue
            progress.markQueued(event.containerId, event.containerType, activeBlockingContainerName)
        }
        taskChannel.send(IndexingTask.ReIndex(event.containerId, event.containerType, event))
    }

    private suspend fun onIndexingRequested(event: IndexingRequestedEvent) {
        log.info("Indexing requested for ${event.containerType} ${event.containerId}")
        val taskKey = ContainerKey(event.containerId, event.containerType)
        val currentActiveKey = activeContainerKey
        if (currentActiveKey != null && currentActiveKey != taskKey) {
            progress.markQueued(event.containerId, event.containerType, activeBlockingContainerName)
        }

        taskChannel.send(IndexingTask.Index(event.containerId, event.containerType, event))
    }

    private suspend fun runTask(task: IndexingTask) {
        // Preemption of a running job for the same container happens in the event collectors
        // (onContainerDeleted / onReIndexRequested), which cancel activeJob before enqueueing.
        // Tasks for different containers are never cancelled — they wait their turn.
        activeContainerKey = task.key
        activeBlockingContainerName = resolver.resolve(task.containerId, task.containerType)?.name
        val job = scope.launch { execute(task) }
        activeJob = job
        job.join() // sequential — next task starts only after this one finishes
        activeContainerKey = null
        activeBlockingContainerName = null
    }

    private suspend fun execute(task: IndexingTask) {
        when (task) {
            is IndexingTask.Index -> requestHandler.handleIndexingRequest(task.event)

            is IndexingTask.ReIndex -> {
                pendingReIndexKeys.remove(task.key)
                requestHandler.handleReIndexRequest(task.event)
            }

            is IndexingTask.Delete -> registry.remove(task.containerId, task.containerType, deleteContainerFolder = true)

            is IndexingTask.RemoveSource -> sourceActions.handleRemove(task.event)

            is IndexingTask.ToggleWatch -> sourceActions.handleWatchToggle(task.event)

            is IndexingTask.RescanSource -> sourceActions.handleRescan(task.event)
        }
    }

    /**
     * Returns a persistent flow of a container's index progress, updated eagerly on every
     * state transition (QUEUED → INDEXING → READY/FAILED) so a newly created ViewModel always
     * gets the current state without missing events.
     */
    fun getProgressFlow(containerId: String, containerType: IndexingContainerType): Flow<IndexProgress> = progress.flow(containerId, containerType)

    /**
     * Check if a container has been successfully indexed.
     * @param containerId The container ID to check
     * @param containerType Whether this is a project or resource collection
     * @return true if the container has a valid index
     */
    fun isContainerIndexed(containerId: String, containerType: IndexingContainerType): Boolean = registry.isFullyIndexed(ContainerKey(containerId, containerType)) || hasLuceneSegments(containerId)

    // Index files exist on disk (container indexed in a previous session).
    // LuceneIndexer stores its segment files under index/lucene, not directly under
    // index/, so we must look there rather than at the top-level index directory.
    // Lucene segment files indicate a valid index.
    private fun hasLuceneSegments(containerId: String): Boolean = RagUtils.getProjectLuceneIndexDir(containerId)
        .toFile()
        .listFiles()
        ?.any { it.name.startsWith("segments_") } == true
}
