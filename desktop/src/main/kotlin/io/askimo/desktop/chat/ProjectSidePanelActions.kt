/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.chat

import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.IndexRemovalEvent
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.desktop.knowledgesource.KnowledgeSourceItem
import io.askimo.desktop.knowledgesource.buildKnowledgeSourceConfigs
import io.askimo.desktop.knowledgesource.mergeKnowledgeSourceConfigs

internal const val MANUAL_RE_INDEX_REASON = "Manual re-index from side panel"
internal const val CONFIRMED_RE_INDEX_REASON = "Manual re-index confirmed by user from side panel"

/** Drops [source] from the project, then tells the indexer to forget it and the UI to refresh. */
internal fun removeKnowledgeSource(project: Project, source: KnowledgeSourceConfig) {
    DatabaseManager.getInstance().getProjectRepository().updateProject(
        projectId = project.id,
        name = project.name,
        description = project.description,
        knowledgeSources = project.knowledgeSources.filter { it != source },
    )
    EventBus.post(
        IndexRemovalEvent(
            containerId = project.id,
            containerType = IndexingContainerType.PROJECT,
            knowledgeSource = source,
            reason = "Removed by user from side panel",
        ),
    )
    EventBus.post(ProjectRefreshEvent(projectId = project.id, reason = "Knowledge source removed"))
}

/** Adds [newSources] to the project without duplicates, then asks for them to be indexed and the UI to refresh. */
internal fun addKnowledgeSources(project: Project, newSources: List<KnowledgeSourceItem>) {
    val newConfigs = buildKnowledgeSourceConfigs(newSources)
    val mergedConfigs = mergeKnowledgeSourceConfigs(existing = project.knowledgeSources, new = newConfigs)
    DatabaseManager.getInstance().getProjectRepository().updateProject(
        projectId = project.id,
        name = project.name,
        description = project.description,
        knowledgeSources = mergedConfigs,
    )
    EventBus.post(
        IndexingRequestedEvent(
            containerId = project.id,
            containerType = IndexingContainerType.PROJECT,
            knowledgeSources = newConfigs,
            shouldWatchForChanges = true,
        ),
    )
    EventBus.post(ProjectRefreshEvent(projectId = project.id, reason = "Knowledge sources added via dialog"))
}

internal fun requestReIndex(project: Project, reason: String) {
    EventBus.post(
        ReIndexEvent(
            containerId = project.id,
            containerType = IndexingContainerType.PROJECT,
            reason = reason,
        ),
    )
}
