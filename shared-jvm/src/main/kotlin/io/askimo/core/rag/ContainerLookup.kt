/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainer
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.container.asIndexingContainer

/** Composite key identifying a container across both projects and resource collections. */
internal data class ContainerKey(val id: String, val type: IndexingContainerType)

/** Looks up the current [IndexingContainer] for a container id, whatever its type. */
internal class ContainerResolver(
    private val projectRepository: ProjectRepository,
    private val resourceCollectionRepository: ResourceCollectionRepository,
) {
    private val log = logger<ContainerResolver>()

    /** Resolve the current container, or null if it no longer exists. */
    fun resolve(containerId: String, containerType: IndexingContainerType): IndexingContainer? = when (containerType) {
        IndexingContainerType.PROJECT -> projectRepository.getProject(containerId)?.asIndexingContainer()
        IndexingContainerType.RESOURCE_COLLECTION -> resourceCollectionRepository.getCollection(containerId)?.asIndexingContainer()
    }

    /** Like [resolve], but logs and returns null instead of throwing; [purpose] names the caller in the log. */
    fun resolveOrNull(containerId: String, containerType: IndexingContainerType, purpose: String): IndexingContainer? = try {
        resolve(containerId, containerType)
    } catch (e: Exception) {
        log.error("Failed to get container $containerId for $purpose", e)
        null
    }
}
