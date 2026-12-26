/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.service.ProjectService
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.db.Pageable
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ModelChangedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.event.internal.ProjectsRefreshEvent
import io.askimo.core.event.internal.ProviderInstanceSavedEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.ui.shell.ProjectsSidebarState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

/**
 * ViewModel for managing projects in the desktop application.
 */
class ProjectsViewModel(
    private val scope: CoroutineScope,
    private val projectService: ProjectService = GlobalContext.get().get(),
) : ProjectsSidebarState {
    private val log = logger<ProjectsViewModel>()
    private val projectRepository = DatabaseManager.getInstance().getProjectRepository()

    override var projects by mutableStateOf<List<Project>>(emptyList())
        private set

    override val starredProjects: List<Project> get() = projects.filter { it.isStarred }

    var pagedProjects by mutableStateOf<Pageable<Project>?>(null)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var deleteProjectSuccessfulBannerMessage by mutableStateOf<String?>(null)
        private set

    var searchQuery by mutableStateOf("")
        private set

    /**
     * True when the active provider instance has an embedding model configured, meaning
     * RAG project indexing can run.
     *
     * Kept in sync via [subscribeToEmbeddingModelEvents] — refreshed whenever the active
     * provider/model changes or a provider instance is saved (including inline overrides
     * made from the AI Provider settings model-config card).
     */
    var isEmbeddingModelConfigured by mutableStateOf(AppContext.getInstance().isEmbeddingModelConfigured())
        private set

    /**
     * True when the active provider instance's factory supports embedding models at all
     * (regardless of whether one is configured). False for providers like Anthropic/xAI that
     * never support embeddings — used to switch the "RAG disabled" banner's copy/action from
     * "configure embedding model" to "switch provider" when configuring one is impossible.
     */
    var isEmbeddingSupportedByProvider by mutableStateOf(AppContext.getInstance().activeProviderSupportsEmbedding())
        private set

    private var searchDebounceJob: Job? = null

    private var projectsPerPage = 10

    fun setPageSize(size: Int) {
        projectsPerPage = size
        loadProjectsPaged(1)
    }

    init {
        loadProjects()
        loadProjectsPaged(1)
        subscribeToProjectEvents()
        subscribeToEmbeddingModelEvents()
    }

    /**
     * Re-checks [isEmbeddingModelConfigured] and [isEmbeddingSupportedByProvider] against the
     * current [AppContext] state. Called on init and whenever a relevant event fires (see
     * [subscribeToEmbeddingModelEvents]).
     */
    fun refreshEmbeddingModelStatus() {
        isEmbeddingModelConfigured = AppContext.getInstance().isEmbeddingModelConfigured()
        isEmbeddingSupportedByProvider = AppContext.getInstance().activeProviderSupportsEmbedding()
    }

    /**
     * Subscribe to events that can affect embedding-model availability: switching the active
     * provider/model, or saving provider instance settings (including inline model overrides).
     */
    private fun subscribeToEmbeddingModelEvents() {
        scope.launch {
            merge(
                EventBus.internalEvents.filterIsInstance<ModelChangedEvent>(),
                EventBus.internalEvents.filterIsInstance<ProviderInstanceSavedEvent>(),
            ).collect {
                refreshEmbeddingModelStatus()
            }
        }
    }

    /**
     * Subscribe to internal events to keep project list updated.
     */
    private fun subscribeToProjectEvents() {
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<ProjectsRefreshEvent>()
                .collect { event ->
                    log.debug("Projects refresh requested: ${event.reason ?: "no reason specified"}")
                    refresh()
                }
        }
    }

    /**
     * Load all projects from the database.
     */
    fun loadProjects() {
        scope.launch {
            try {
                isLoading = true
                projects = withContext(Dispatchers.IO) {
                    projectRepository.getAllProjects()
                }
                log.debug("Loaded ${projects.size} projects")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load projects", e)
                projects = emptyList()
            } finally {
                isLoading = false
            }
        }
    }

    /**
     * Load projects for a specific page, respecting any active [searchQuery].
     */
    fun loadProjectsPaged(page: Int = 1) {
        isLoading = true
        errorMessage = null

        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (searchQuery.isBlank()) {
                        projectRepository.getProjectsPaged(page, projectsPerPage)
                    } else {
                        projectRepository.searchProjectsPaged(searchQuery, page, projectsPerPage)
                    }
                }
                pagedProjects = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "loading projects",
                    LocalizationManager.getString("projects.error.loading"),
                )
            } finally {
                isLoading = false
            }
        }
    }

    /**
     * Update the search query and reload page 1 with a 300 ms debounce.
     */
    fun updateSearch(query: String) {
        searchQuery = query
        searchDebounceJob?.cancel()
        searchDebounceJob = scope.launch {
            delay(300)
            loadProjectsPaged(1)
        }
    }

    /**
     * Clear the search query and reload.
     */
    fun clearSearch() {
        searchQuery = ""
        searchDebounceJob?.cancel()
        loadProjectsPaged(1)
    }

    /**
     * Reload the current page.
     */
    fun refresh() {
        loadProjectsPaged(pagedProjects?.currentPage ?: 1)
        loadProjects()
    }

    /**
     * Go to the next page.
     */
    fun nextPage() {
        pagedProjects?.let { page ->
            if (page.hasNextPage) {
                loadProjectsPaged(page.currentPage + 1)
            }
        }
    }

    /**
     * Go to the previous page.
     */
    fun previousPage() {
        pagedProjects?.let { page ->
            if (page.hasPreviousPage) {
                loadProjectsPaged(page.currentPage - 1)
            }
        }
    }

    /**
     * Clear error message.
     */
    fun clearError() {
        errorMessage = null
    }

    /**
     * Dismiss success message.
     */
    fun dismissSuccessMessage() {
        deleteProjectSuccessfulBannerMessage = null
    }

    /**
     * Toggle the starred status of a project.
     */
    fun starProject(projectId: String, isStarred: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) {
                projectRepository.starProject(projectId, isStarred)
            }
            refresh()
        }
    }

    /**
     * Set (or clear) the default directive automatically applied to new chats
     * started within this project.
     */
    fun setDefaultDirective(projectId: String, directiveId: String?) {
        scope.launch {
            withContext(Dispatchers.IO) {
                projectRepository.setDefaultDirective(projectId, directiveId)
            }
            refresh()
        }
    }

    /**
     * Delete a project by ID.
     */
    fun deleteProject(projectId: String) {
        scope.launch {
            try {
                val wasDeleted = withContext(Dispatchers.IO) {
                    projectService.deleteProject(projectId)
                }
                if (wasDeleted) {
                    refresh()
                } else {
                    errorMessage = LocalizationManager.getString("projects.error.not.found")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "deleting project",
                    LocalizationManager.getString("projects.error.deleting"),
                )
            }
        }
    }

    /**
     * Update an existing project.
     */
    fun updateProject(projectId: String, name: String, description: String?, knowledgeSources: List<KnowledgeSourceConfig>) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    projectRepository.updateProject(
                        projectId = projectId,
                        name = name,
                        description = description,
                        knowledgeSources = knowledgeSources,
                    )
                }
                log.debug("Updated project $projectId")
                // Notify the per-project ProjectViewModel to reload its data
                EventBus.post(
                    ProjectRefreshEvent(
                        projectId = projectId,
                        reason = "Project updated by user",
                    ),
                )
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to update project $projectId", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "updating project",
                    LocalizationManager.getString("projects.error.updating"),
                )
            }
        }
    }

    /**
     * Requests a re-index, mirroring Resource Collection's re-index action; RagIndexer
     * clears and rebuilds the index. Callers should guard on [isEmbeddingModelConfigured]
     * before calling this — RagIndexer silently drops the request otherwise.
     */
    fun reindexProject(projectId: String) {
        EventBus.post(
            ReIndexEvent(
                containerId = projectId,
                containerType = IndexingContainerType.PROJECT,
                reason = "Manual re-index requested from projects list",
            ),
        )
    }
}
