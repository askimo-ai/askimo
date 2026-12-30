/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.db.DatabaseManager
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.indexing.IndexingCoordinator
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.util.AskimoHome
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

/**
 * The live indexing state of every container: one coordinator per knowledge source, plus the
 * embedding store they write to, and the cleanup that releases them and wipes their index data.
 */
internal class IndexRegistry(
    private val progress: IndexProgressTracker,
) {
    private val log = logger<IndexRegistry>()

    // Container key -> coordinators (one per knowledge source)
    private val coordinators = ConcurrentHashMap<ContainerKey, List<IndexingCoordinator<*>>>()

    // Container key -> EmbeddingStore, so we can close it when the container is removed
    private val embeddingStores = ConcurrentHashMap<ContainerKey, EmbeddingStore<TextSegment>>()

    fun coordinatorsFor(key: ContainerKey): List<IndexingCoordinator<*>>? = coordinators[key]

    fun embeddingStoreFor(key: ContainerKey): EmbeddingStore<TextSegment>? = embeddingStores[key]

    fun registerEmbeddingStore(key: ContainerKey, store: EmbeddingStore<TextSegment>) {
        embeddingStores[key] = store
    }

    /** Registers [added] for [key], keeping the existing coordinators when [append] is true. */
    fun registerCoordinators(key: ContainerKey, added: List<IndexingCoordinator<*>>, append: Boolean) {
        coordinators[key] = if (append) coordinators[key].orEmpty() + added else added
    }

    /** True when the container has coordinators and every one of them has finished indexing. */
    fun isFullyIndexed(key: ContainerKey): Boolean {
        val existing = coordinators[key]
        return existing != null && existing.all { it.progress.value.isComplete }
    }

    /**
     * The live coordinator of [source] in the container. Matched by identity, not full
     * equality: the live coordinator keeps the config it was started with, so a later watch or
     * priority change would otherwise miss it.
     */
    fun findCoordinator(key: ContainerKey, source: KnowledgeSourceConfig): IndexingCoordinator<*>? = coordinators[key]?.find { it.isFor(source) }

    /** Clears and closes the live coordinator of [source], returning false when there is none. */
    fun removeSource(key: ContainerKey, source: KnowledgeSourceConfig): Boolean {
        val existing = coordinators[key] ?: return false
        val target = existing.find { it.isFor(source) } ?: return false

        target.clearAll()
        target.close()
        coordinators[key] = existing.filterNot { it.isFor(source) }
        return true
    }

    /**
     * Remove a container's coordinators and clean up its resources.
     *
     * @param containerId The container ID
     * @param containerType Whether this is a project or resource collection
     * @param deleteContainerFolder When true, deletes the entire container folder (container
     *   was deleted). When false, only index data is cleaned up (re-index scenario).
     */
    fun remove(containerId: String, containerType: IndexingContainerType, deleteContainerFolder: Boolean) {
        val key = ContainerKey(containerId, containerType)
        release(key)

        if (deleteContainerFolder) {
            deleteContainerFolder(containerId)
        }
        // Always clear the in-memory Lucene instance + DB segment mappings — no DB cascade
        // exists for ResourceSegmentsTable, so skipping this on delete leaves them orphaned.
        cleanupIndexData(containerId)
        // Reset persistent progress so the UI shows NOT_STARTED after cleanup
        progress.update(containerId, containerType, IndexProgress())
    }

    /** Releases the container's coordinators and store, then wipes its index data (but not its folder). */
    fun wipeIndex(key: ContainerKey) {
        release(key)
        cleanupIndexData(key.id)
    }

    /** Clears and closes the container's coordinators and closes its embedding store. */
    private fun release(key: ContainerKey) {
        coordinators.remove(key)?.forEach { coordinator ->
            coordinator.clearAll()
            coordinator.close()
        }

        // Release the JVector embedding store (holds all vectors in-memory)
        (embeddingStores.remove(key) as? Closeable)?.let { store ->
            try {
                store.close()
            } catch (e: Exception) {
                log.warn("Failed to close embedding store for container ${key.id}", e)
            }
        }
    }

    private fun deleteContainerFolder(containerId: String) {
        try {
            val containerDir = AskimoHome.projectsDir().resolve(containerId)
            if (containerDir.toFile().exists()) {
                containerDir.toFile().deleteRecursively()
            }
        } catch (e: Exception) {
            log.error("Failed to delete container folder for container $containerId", e)
        }
    }

    /**
     * Clean up all index data for a container without deleting the container folder itself:
     * Lucene keyword index (in-memory + disk), JVector embedding store, DB segment mappings,
     * and the index.meta dimension marker. Used by both re-index and stale-index flows.
     */
    private fun cleanupIndexData(containerId: String) {
        // Remove in-memory Lucene instance
        LuceneIndexer.removeInstance(containerId)

        // Delete index files on disk (jvector + lucene + index.meta)
        try {
            val indexDir = RagUtils.getProjectIndexDir(containerId, createIfNotExists = false)
            if (indexDir.toFile().exists()) {
                indexDir.toFile().deleteRecursively()
            }
        } catch (e: Exception) {
            log.error("Failed to delete index files for container $containerId", e)
        }

        // Remove segment mappings from the database
        try {
            DatabaseManager.getInstance()
                .getResourceSegmentRepository()
                .removeAllSegmentMappingsForProject(containerId)
        } catch (e: Exception) {
            log.error("Failed to remove segment mappings from database for container $containerId", e)
        }

        // Remove persisted file-hash state. Without this, a coordinator rebuilt after this
        // cleanup (no live coordinator to call clearAll()/clearStates() on, e.g. post-restart)
        // loads these stale hashes, treats every unchanged-on-disk file as already indexed,
        // and marks the now-empty index READY without re-embedding anything.
        try {
            DatabaseManager.getInstance().getIndexStateRepository().clearAllStatesForContainer(containerId)
        } catch (e: Exception) {
            log.error("Failed to clear index-file state for container $containerId", e)
        }
    }

    private fun IndexingCoordinator<*>.isFor(source: KnowledgeSourceConfig) = knowledgeSourceConfig.resourceIdentifier == source.resourceIdentifier
}
