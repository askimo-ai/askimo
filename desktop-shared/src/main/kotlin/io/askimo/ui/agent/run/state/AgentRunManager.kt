/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.AgentRunCompletedEvent
import io.askimo.core.logging.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Global service managing [AgentRunViewModel] instances across the entire application.
 *
 * ViewModels survive navigation (e.g., to Settings, Projects, Chat) so in-flight agent runs
 * can complete in the background. One instance per application lifetime.
 *
 * Run completion is published via [EventBus] to prevent stale callback issues when ViewModels
 * persist while observers change. Cache is bounded to [MAX_CACHED_VIEWMODELS]; ViewModels that no host
 * shows ([markOpen]/[markClosed]) and that are not running are cleaned up on capacity. Open or running
 * ViewModels are never evicted, so the cache may exceed the bound while many workspaces are in use.
 *
 * Accessed from the UI thread only.
 */
internal object AgentRunManager {
    private val log = logger<AgentRunManager>()

    private const val MAX_CACHED_VIEWMODELS = 10

    // AgentRunViewModel instances by workspace ID, with the hosts showing each workspace
    private val agentRunViewModels = AgentRunCache<AgentRunViewModel>(
        maxSize = MAX_CACHED_VIEWMODELS,
        isRunning = { it.isRunning },
        cancelRun = { it.cancelRun() },
        close = { it.close() },
    )

    // Shared coroutine scope for all agent runs (not tied to any UI context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Repository for saving agent run history
    private val historyRepo: AgentRunHistoryRepository = DatabaseManager.getInstance().getAgentRunHistoryRepository()

    init {
        Runtime.getRuntime().addShutdownHook(
            Thread {
                shutdown()
            },
        )
        log.debug("AgentRunManager initialized")
    }

    /**
     * Get or create a cached [AgentRunViewModel]. Cleans up inactive ViewModels at capacity.
     * Run completion is published via [EventBus] so all observers get notified.
     */
    internal fun getOrCreateAgentRunViewModel(
        workspace: Workspace,
        skills: List<SkillDefinition>,
        skillsLoaded: Boolean = true,
    ): AgentRunViewModel {
        agentRunViewModels[workspace.id]?.let { runViewModel ->
            if (skillsLoaded) runViewModel.updateSkills(skills)
            return runViewModel
        }

        // Clean up inactive ViewModels before creating a new one (mirrors SessionManager pattern)
        agentRunViewModels.evictOneIfFull()?.let { workspaceId ->
            log.debug("Removed inactive ViewModel: $workspaceId (total cached: ${agentRunViewModels.size})")
        }

        val viewModel = AgentRunViewModel(
            workspace = workspace,
            skills = skills,
            historyRepo = historyRepo,
            onRunCompleted = { publishRunCompleted(workspace.id) },
            initialSkillsLoaded = skillsLoaded,
        )

        agentRunViewModels[workspace.id] = viewModel
        log.debug("Created AgentRunViewModel for workspace: ${workspace.id} (total cached: ${agentRunViewModels.size})")
        return viewModel
    }

    /**
     * Publish a run completion event to the EventBus.
     * Called internally by AgentRunViewModel when a run finishes.
     */
    private fun publishRunCompleted(workspaceId: String) {
        EventBus.post(AgentRunCompletedEvent(workspaceId))
    }

    /**
     * Close and remove a cached [AgentRunViewModel].
     * Only call this for explicit cleanup (workspace deletion).
     *
     * @param workspaceId The workspace ID to close the ViewModel for
     */
    internal fun closeAgentRun(workspaceId: String) {
        agentRunViewModels.remove(workspaceId)?.let { viewModel ->
            viewModel.close()
            log.debug("Closed AgentRunViewModel for workspace: $workspaceId (total cached: ${agentRunViewModels.size})")
        }
    }

    internal fun isWorkspaceRunning(workspaceId: String): Boolean = agentRunViewModels.isWorkspaceRunning(workspaceId)

    /** Workspaces with a run in progress, whether or not a host shows them. */
    internal fun runningCount(): Int = agentRunViewModels.runningCount()

    /** Records that one more host shows [workspaceId]; pair every call with [markClosed]. */
    internal fun markOpen(workspaceId: String) = agentRunViewModels.markOpen(workspaceId)

    /** Records that a host stopped showing [workspaceId]. Its ViewModel stays cached until evicted. */
    internal fun markClosed(workspaceId: String) = agentRunViewModels.markClosed(workspaceId)

    /** Cancels the in-flight run of [workspaceId], if any; the ViewModel and its history stay. */
    internal fun cancelRuns(workspaceId: String) = agentRunViewModels.cancelRuns(workspaceId)

    /** Cancels every in-flight run; ViewModels and their history stay. */
    internal fun cancelAllRuns() = agentRunViewModels.cancelAllRuns()

    /**
     * Shutdown hook — cancels all in-flight agent runs and cleans up resources.
     * Called automatically on application shutdown.
     */
    private fun shutdown() {
        log.info("Shutting down AgentRunManager. Closing ${agentRunViewModels.size} agent run ViewModels.")
        agentRunViewModels.clear()
        scope.cancel()
    }
}
