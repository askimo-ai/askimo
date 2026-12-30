/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.KnowledgeSourcePriority
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.withPriority
import io.askimo.core.context.AppContext
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.IndexRemovalEvent
import io.askimo.core.event.internal.KnowledgeSourceRescanRequestedEvent
import io.askimo.core.event.internal.KnowledgeSourceWatchToggledEvent
import io.askimo.core.event.internal.ModelChangedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.event.internal.ProjectSessionsRefreshEvent
import io.askimo.core.event.internal.ProviderInstanceSavedEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingInProgressEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import io.askimo.core.rag.RagIndexer
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel for managing a single project view.
 * Handles project data, sessions, and business logic.
 */
class ProjectViewModel(
    private val scope: CoroutineScope,
    private val projectId: String,
    private val ragIndexer: RagIndexer? = null,
) {
    private val log = logger<ProjectViewModel>()
    private val projectRepository = DatabaseManager.getInstance().getProjectRepository()
    private val sessionRepository = DatabaseManager.getInstance().getChatSessionRepository()

    // State
    var currentProject by mutableStateOf<Project?>(null)
        private set

    var projectSessions by mutableStateOf<List<ChatSession>>(emptyList())
        private set

    var allProjects by mutableStateOf<List<Project>>(emptyList())
        private set

    var isLoading by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var successMessage by mutableStateOf<String?>(null)
        private set

    var indexProgress by mutableStateOf(IndexProgress())
        private set

    /**
     * True when the active provider instance has an embedding model configured, meaning
     * RAG indexing can run for this project. See [ProjectsViewModel.isEmbeddingModelConfigured]
     * for the list-view equivalent.
     */
    var isEmbeddingModelConfigured by mutableStateOf(AppContext.getInstance().isEmbeddingModelConfigured())
        private set

    /**
     * True when the active provider instance's factory supports embedding models at all.
     * See [ProjectsViewModel.isEmbeddingSupportedByProvider] for the list-view equivalent.
     */
    var isEmbeddingSupportedByProvider by mutableStateOf(AppContext.getInstance().activeProviderSupportsEmbedding())
        private set

    init {
        loadProject()
        loadSessions()
        loadAllProjects()
        observeProjectEvents()
        observeIndexProgress()
        syncInitialIndexProgress()
        observeEmbeddingModelEvents()
    }

    /**
     * Load the current project from database
     */
    fun loadProject() {
        scope.launch {
            try {
                isLoading = true
                errorMessage = null
                val project = withContext(Dispatchers.IO) {
                    projectRepository.getProject(projectId)
                }
                currentProject = project
                log.debug("Loaded project: ${project?.name ?: "none"} (${project?.id ?: "none"})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load project", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "loading project",
                    LocalizationManager.getString("project.error.loading"),
                )
            } finally {
                isLoading = false
            }
        }
    }

    /**
     * Load sessions associated with this project
     */
    fun loadSessions() {
        scope.launch {
            try {
                val sessions = withContext(Dispatchers.IO) {
                    sessionRepository.getSessionsByProjectId(projectId)
                }
                projectSessions = sessions
                log.debug("Loaded ${sessions.size} sessions for project $projectId")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load project sessions", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "loading project sessions",
                    LocalizationManager.getString("project.error.loading_sessions"),
                )
            }
        }
    }

    /**
     * Load all projects for move session dropdown
     */
    fun loadAllProjects() {
        scope.launch {
            try {
                val projects = withContext(Dispatchers.IO) {
                    projectRepository.getAllProjects()
                }
                allProjects = projects
                log.debug("Loaded ${projects.size} projects for dropdown")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load all projects", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "loading projects list",
                    LocalizationManager.getString("projects.error.loading"),
                )
            }
        }
    }

    /**
     * Update project details
     */
    fun updateProject(
        name: String,
        description: String?,
        knowledgeSources: List<KnowledgeSourceConfig>,
    ) {
        scope.launch {
            try {
                val oldKnowledgeSources = currentProject?.knowledgeSources

                withContext(Dispatchers.IO) {
                    projectRepository.updateProject(
                        projectId = projectId,
                        name = name,
                        description = description,
                        knowledgeSources = knowledgeSources,
                    )
                }

                EventBus.post(
                    ProjectRefreshEvent(
                        projectId = projectId,
                        reason = "Project updated by user",
                    ),
                )

                // Trigger re-indexing if knowledge sources changed (only when an embedding
                // model is configured — otherwise the sources are saved but left un-indexed
                // until the user configures one; see the embedding-not-configured banner).
                if (oldKnowledgeSources != knowledgeSources && isEmbeddingModelConfigured) {
                    EventBus.post(
                        ReIndexEvent(
                            containerId = projectId,
                            containerType = IndexingContainerType.PROJECT,
                            reason = "Knowledge sources updated",
                        ),
                    )
                }

                successMessage = LocalizationManager.getString("project.update.success")
                loadProject() // Refresh project data
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to update project", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "updating project",
                    LocalizationManager.getString("project.error.updating"),
                )
            }
        }
    }

    /**
     * Delete a knowledge source from the project
     */
    fun deleteKnowledgeSource(source: KnowledgeSourceConfig) {
        scope.launch {
            try {
                val project = currentProject
                if (project != null) {
                    val updatedSources = project.knowledgeSources.filter { it != source }

                    withContext(Dispatchers.IO) {
                        projectRepository.updateProject(
                            projectId = projectId,
                            name = project.name,
                            description = project.description,
                            knowledgeSources = updatedSources,
                        )
                    }

                    EventBus.post(
                        IndexRemovalEvent(
                            containerId = project.id,
                            containerType = IndexingContainerType.PROJECT,
                            knowledgeSource = source,
                            reason = "Knowledge source removed by user",
                        ),
                    )

                    EventBus.post(
                        ProjectRefreshEvent(
                            projectId = projectId,
                            reason = "Knowledge source removed from project",
                        ),
                    )

                    successMessage = LocalizationManager.getString("project.knowledge_source.delete.success")
                    loadProject()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to delete knowledge source", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "deleting knowledge source",
                    LocalizationManager.getString("project.error.deleting_knowledge_source"),
                )
            }
        }
    }

    /**
     * Request a manual rescan of a single knowledge source (issue #619).
     * Does not change any persisted config — just asks ProjectIndexer to re-index this
     * one source, without touching the rest of the project's knowledge sources.
     */
    fun rescanKnowledgeSource(source: KnowledgeSourceConfig) {
        scope.launch {
            try {
                val project = currentProject
                if (project != null) {
                    EventBus.post(
                        KnowledgeSourceRescanRequestedEvent(
                            containerId = project.id,
                            containerType = IndexingContainerType.PROJECT,
                            knowledgeSource = source,
                        ),
                    )
                }
            } catch (e: Exception) {
                log.error("Failed to request rescan for knowledge source", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "rescanning knowledge source",
                    LocalizationManager.getString("project.error.rescanning_knowledge_source"),
                )
            }
        }
    }

    /**
     * Change a source's ranking priority. Retrieval reads it at query time, so no
     * re-index is needed.
     */
    fun setPriority(source: KnowledgeSourceConfig, priority: KnowledgeSourcePriority) {
        val project = currentProject ?: return
        scope.launch {
            try {
                val updatedSources = project.knowledgeSources.map {
                    if (it.resourceIdentifier == source.resourceIdentifier) it.withPriority(priority) else it
                }

                withContext(Dispatchers.IO) {
                    projectRepository.updateProject(
                        projectId = projectId,
                        name = project.name,
                        description = project.description,
                        knowledgeSources = updatedSources,
                    )
                }

                loadProject()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to change knowledge source priority", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "changing knowledge source priority",
                    LocalizationManager.getString("project.error.updating_knowledge_source"),
                )
            }
        }
    }

    /**
     * Toggle the "watch for changes" setting for a local folder knowledge source.
     * Persists the new preference and lets ProjectIndexer start/stop the live file
     * watcher for the already-running coordinator — no re-index needed.
     */
    fun toggleWatchForChanges(source: LocalFoldersKnowledgeSourceConfig, watch: Boolean) {
        scope.launch {
            try {
                val project = currentProject
                if (project != null) {
                    val updatedSource = source.copy(shouldWatchForChanges = watch)
                    val updatedSources = project.knowledgeSources.map {
                        if (it.resourceIdentifier == source.resourceIdentifier) updatedSource else it
                    }

                    withContext(Dispatchers.IO) {
                        projectRepository.updateProject(
                            projectId = projectId,
                            name = project.name,
                            description = project.description,
                            knowledgeSources = updatedSources,
                        )
                    }

                    EventBus.post(
                        KnowledgeSourceWatchToggledEvent(
                            containerId = project.id,
                            containerType = IndexingContainerType.PROJECT,
                            knowledgeSource = updatedSource,
                            shouldWatchForChanges = watch,
                        ),
                    )

                    EventBus.post(
                        ProjectRefreshEvent(
                            projectId = projectId,
                            reason = "Knowledge source watch setting changed",
                        ),
                    )

                    loadProject()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to toggle watch for changes", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "toggling watch for changes",
                    LocalizationManager.getString("project.error.updating_knowledge_source"),
                )
            }
        }
    }

    /**
     * Move a session to another project
     */
    fun moveSessionToProject(sessionId: String, targetProjectId: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    sessionRepository.updateSessionProject(sessionId, targetProjectId)
                }

                // Refresh both projects' sessions
                EventBus.post(
                    ProjectSessionsRefreshEvent(
                        projectId = projectId,
                        reason = "Session moved to another project",
                    ),
                )
                EventBus.post(
                    ProjectSessionsRefreshEvent(
                        projectId = targetProjectId,
                        reason = "Session moved from another project",
                    ),
                )

                successMessage = LocalizationManager.getString("session.move.success")
                loadSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to move session", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "moving session",
                    LocalizationManager.getString("session.error.moving"),
                )
            }
        }
    }

    /**
     * Remove session from project (set projectId to null)
     */
    fun removeSessionFromProject(sessionId: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    sessionRepository.updateSessionProject(sessionId, null)
                }

                EventBus.post(
                    ProjectSessionsRefreshEvent(
                        projectId = projectId,
                        reason = "Session removed from project",
                    ),
                )

                successMessage = LocalizationManager.getString("session.remove.success")
                loadSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to remove session from project", e)
                errorMessage = ExceptionHandler.handle(
                    e,
                    "removing session from project",
                    LocalizationManager.getString("session.error.removing"),
                )
            }
        }
    }

    /**
     * Observe project-related events and update state accordingly
     */
    private fun observeProjectEvents() {
        // Observe ProjectRefreshEvent
        scope.launch {
            EventBus.internalEvents
                .filter { it is ProjectRefreshEvent && it.projectId == projectId }
                .collect {
                    loadProject()
                }
        }

        // Observe ProjectSessionsRefreshEvent
        scope.launch {
            EventBus.internalEvents
                .filter { it is ProjectSessionsRefreshEvent && it.projectId == projectId }
                .collect {
                    loadSessions()
                }
        }
    }

    /**
     * Observe indexing events from EventBus and update [indexProgress] state directly.
     * This is reliably event-driven — no coordinator polling or race conditions.
     */
    private fun observeIndexProgress() {
        scope.launch {
            merge(
                EventBus.internalEvents.filterIsInstance<IndexingQueuedEvent>()
                    .filter { it.containerType == IndexingContainerType.PROJECT && it.containerId == projectId },
                EventBus.internalEvents.filterIsInstance<IndexingStartedEvent>()
                    .filter { it.containerType == IndexingContainerType.PROJECT && it.containerId == projectId },
                EventBus.internalEvents.filterIsInstance<IndexingInProgressEvent>()
                    .filter { it.containerType == IndexingContainerType.PROJECT && it.containerId == projectId },
                EventBus.internalEvents.filterIsInstance<IndexingCompletedEvent>()
                    .filter { it.containerType == IndexingContainerType.PROJECT && it.containerId == projectId },
                EventBus.internalEvents.filterIsInstance<IndexingFailedEvent>()
                    .filter { it.containerType == IndexingContainerType.PROJECT && it.containerId == projectId },
            ).collect { event ->
                indexProgress = when (event) {
                    is IndexingQueuedEvent -> IndexProgress(
                        status = IndexStatus.QUEUED,
                        blockedByName = event.blockedByContainerName,
                    )

                    is IndexingStartedEvent -> IndexProgress(status = IndexStatus.INDEXING)

                    is IndexingInProgressEvent -> IndexProgress(
                        status = IndexStatus.INDEXING,
                        totalFiles = event.totalFiles,
                        processedFiles = event.filesIndexed,
                        currentFileTotalChunks = event.totalChunks,
                        currentFileProcessedChunks = event.chunksIndexed,
                        resourceIdentifier = event.resourceId,
                        currentFile = event.currentFile,
                        currentFileElapsedMs = event.currentFileElapsedMs,
                    )

                    is IndexingCompletedEvent -> IndexProgress(
                        status = IndexStatus.READY,
                        processedFiles = event.filesIndexed,
                        totalFiles = event.filesIndexed,
                        skippedFileNames = event.skippedFileNames,
                    )

                    is IndexingFailedEvent -> IndexProgress(
                        status = IndexStatus.FAILED,
                        error = event.errorMessage,
                    )

                    else -> indexProgress
                }
            }
        }
    }

    /**
     * Re-checks [isEmbeddingModelConfigured] and [isEmbeddingSupportedByProvider] against the
     * current [AppContext] state. Called on init and whenever a relevant event fires (see
     * [observeEmbeddingModelEvents]).
     */
    fun refreshEmbeddingModelStatus() {
        isEmbeddingModelConfigured = AppContext.getInstance().isEmbeddingModelConfigured()
        isEmbeddingSupportedByProvider = AppContext.getInstance().activeProviderSupportsEmbedding()
    }

    /**
     * Subscribe to events that can affect embedding-model availability: switching the active
     * provider/model, or saving provider instance settings (including inline model overrides
     * made from the AI Provider settings model-config card).
     */
    private fun observeEmbeddingModelEvents() {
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
     * Sync the current index progress from [RagIndexer] as a one-shot snapshot on init.
     * Without this, navigating back to the project view shows a blank progress bar
     * because the ViewModel is recreated and misses all prior events.
     *
     * Intentionally a single [first] read — NOT a continuous collect.
     * A continuous collect races with [observeIndexProgress] and overwrites event-driven
     * resets (e.g. the fresh INDEXING state) with stale READY(120/120) snapshots from the
     * coordinator's StateFlow, causing the "120/120 flash before counting from 1" bug.
     */
    private fun syncInitialIndexProgress() {
        if (ragIndexer == null) return
        scope.launch {
            val initial = ragIndexer.getProgressFlow(projectId, IndexingContainerType.PROJECT).first()
            // Only apply the snapshot if observeIndexProgress hasn't already set a live state.
            if (indexProgress.status == IndexStatus.NOT_STARTED) {
                indexProgress = initial
            }
        }
    }
}
