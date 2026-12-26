/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ContainerDeletedEvent
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.util.AskimoHome
import kotlin.time.Clock

/**
 * Service for managing projects.
 */
class ProjectService(
    private val projectRepository: ProjectRepository,
) {
    private val log = logger<ProjectService>()

    /**
     * Creates a new project and triggers indexing if knowledge sources are present.
     *
     * @param name Project name (will be trimmed).
     * @param description Optional project description.
     * @param knowledgeSources Knowledge source configurations to attach to the project.
     * @return The persisted [Project].
     */
    fun createProject(
        name: String,
        description: String?,
        knowledgeSources: List<KnowledgeSourceConfig> = emptyList(),
    ): Project {
        val project = Project(
            id = "",
            name = name.trim(),
            description = description?.takeIf { it.isNotBlank() },
            knowledgeSources = knowledgeSources,
            createdAt = Clock.System.now(),
            updatedAt = Clock.System.now(),
        )

        val createdProject = projectRepository.createProject(project)

        val projectDir = AskimoHome.projectsDir().resolve(createdProject.id)
        projectDir.toFile().mkdirs()
        log.debug("Created project directory at {}", projectDir)

        // Emit indexing event if the project has knowledge sources
        if (createdProject.knowledgeSources.isNotEmpty()) {
            EventBus.post(
                IndexingRequestedEvent(
                    containerId = createdProject.id,
                    containerType = IndexingContainerType.PROJECT,
                    shouldWatchForChanges = true,
                ),
            )
            log.debug("Emitted indexing event for project ${createdProject.id}")
        }

        return createdProject
    }

    /**
     * Deletes a project by ID and emits a [ContainerDeletedEvent].
     *
     * @return `true` if the project was deleted, `false` if it was not found.
     */
    fun deleteProject(projectId: String): Boolean {
        val wasDeleted = projectRepository.deleteProject(projectId)
        if (wasDeleted) {
            val projectDir = AskimoHome.projectsDir().resolve(projectId)
            projectDir.toFile().deleteRecursively()
            log.debug("Deleted project directory at {}", projectDir)
            EventBus.post(ContainerDeletedEvent(containerId = projectId, containerType = IndexingContainerType.PROJECT))
            log.debug("Deleted project $projectId and emitted ContainerDeletedEvent")
        }
        return wasDeleted
    }
}
