/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.desktop.knowledgesource.KnowledgeSourceItem
import io.askimo.desktop.knowledgesource.buildKnowledgeSourceConfigs
import io.askimo.desktop.knowledgesource.mergeKnowledgeSourceConfigs

/**
 * Saves [newSources] into [project], indexes them when an embedding model is set (otherwise they wait until one
 * is), and refreshes the project.
 */
internal fun addProjectKnowledgeSources(
    project: Project,
    newSources: List<KnowledgeSourceItem>,
    isEmbeddingModelConfigured: Boolean,
    projectRepository: ProjectRepository = DatabaseManager.getInstance().getProjectRepository(),
) {
    val newConfigs = buildKnowledgeSourceConfigs(newSources)
    projectRepository.updateProject(
        projectId = project.id,
        name = project.name,
        description = project.description,
        knowledgeSources = mergeKnowledgeSourceConfigs(existing = project.knowledgeSources, new = newConfigs),
    )
    if (isEmbeddingModelConfigured) {
        EventBus.post(
            IndexingRequestedEvent(
                containerId = project.id,
                containerType = IndexingContainerType.PROJECT,
                knowledgeSources = newConfigs,
                shouldWatchForChanges = true,
            ),
        )
    }
    // The dialog doesn't know which container it adds to, so the caller refreshes the project.
    EventBus.post(ProjectRefreshEvent(projectId = project.id, reason = "Knowledge sources added via dialog"))
}
