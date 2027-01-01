/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.service.ProjectService
import io.askimo.core.event.EventBus
import io.askimo.core.event.user.ProjectCreatedEvent
import io.askimo.core.logging.logger
import io.askimo.desktop.knowledgesource.KnowledgeSourceItem
import io.askimo.desktop.knowledgesource.buildKnowledgeSourceConfigs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val log = logger<NewProjectFormState>()

/** The fields of the new project dialog, and creating the project from them. */
@Stable
internal class NewProjectFormState(
    private val projectService: ProjectService,
    private val projectRepository: ProjectRepository,
) {
    var name by mutableStateOf("")
        private set
    var description by mutableStateOf("")
    var knowledgeSources by mutableStateOf<List<KnowledgeSourceItem>>(emptyList())
        private set
    var defaultDirectiveId by mutableStateOf<String?>(null)
    var hasNameError by mutableStateOf(false)
        private set

    /** Why the last create failed, or null. */
    var createFailure by mutableStateOf<String?>(null)
        private set

    fun updateName(value: String) {
        name = value
        hasNameError = false
    }

    fun addSources(sources: List<KnowledgeSourceItem>) {
        knowledgeSources = knowledgeSources + sources
    }

    fun removeSource(source: KnowledgeSourceItem) {
        knowledgeSources = knowledgeSources - source
    }

    /**
     * Creates the project, saves its default directive and announces it with a toast.
     * Returns null when the name is blank or creating fails; [hasNameError] or [createFailure] then says why.
     */
    suspend fun create(): Project? {
        if (name.isBlank()) {
            hasNameError = true
            return null
        }
        return try {
            val project = projectService.createProject(
                name = name.trim(),
                description = description.takeIf { it.isNotBlank() },
                knowledgeSources = buildKnowledgeSourceConfigs(knowledgeSources),
            )
            defaultDirectiveId?.let { directiveId ->
                withContext(Dispatchers.IO) { projectRepository.setDefaultDirective(project.id, directiveId) }
            }
            EventBus.post(ProjectCreatedEvent(projectId = project.id, projectName = project.name))
            project
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Failed to create project", e)
            createFailure = e.message ?: "Unknown error"
            null
        }
    }
}
