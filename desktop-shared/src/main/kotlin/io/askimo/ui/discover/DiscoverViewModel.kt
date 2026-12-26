/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.discover

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.agent.repository.WorkspaceRepository
import io.askimo.core.chat.repository.ChatSessionRepository
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.db.DatabaseManager
import io.askimo.core.logging.logger
import io.askimo.core.plan.domain.PlanDef
import io.askimo.core.plan.repository.PlanDefRepository
import io.askimo.core.plan.repository.PlanExecutionRepository
import io.askimo.ui.common.preferences.ApplicationPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.CoroutineContext

/**
 * State of the Discover start page: counts, recent agent conversations and plan runs,
 * and the shortcuts behind the "New agent task" and "Run a plan" menus.
 *
 * Chats are not loaded here; the caller passes the live sidebar sessions to the view.
 * Call [refresh] each time Discover is shown so the data is current.
 *
 * @param scope scope that runs the loads and saves the Recent filter.
 * @param chatSessionRepository source of the chat count.
 * @param projectRepository source of the project count.
 * @param planDefRepository source of the plan count and the plans behind recent runs.
 * @param agentRunHistoryRepository source of the agent run count and recent agent conversations.
 * @param resourceCollectionRepository source of the resource collection count.
 * @param planExecutionRepository source of the plan run count, recent plan runs and recently run plans.
 * @param workspaceRepository source of workspace names and the most recently used workspace.
 * @param countMcpInstances returns the number of configured MCP instances (used to hide the MCP Explore card).
 * @param loadRecentFilter reads the persisted Recent filter name.
 * @param saveRecentFilter persists the Recent filter name.
 * @param ioContext context for repository and file-system reads.
 */
class DiscoverViewModel(
    private val scope: CoroutineScope,
    private val chatSessionRepository: ChatSessionRepository,
    private val projectRepository: ProjectRepository,
    private val planDefRepository: PlanDefRepository,
    private val agentRunHistoryRepository: AgentRunHistoryRepository = DatabaseManager.getInstance().getAgentRunHistoryRepository(),
    private val resourceCollectionRepository: ResourceCollectionRepository = DatabaseManager.getInstance().getResourceCollectionRepository(),
    private val planExecutionRepository: PlanExecutionRepository = DatabaseManager.getInstance().getPlanExecutionRepository(),
    private val workspaceRepository: WorkspaceRepository = DatabaseManager.getInstance().getWorkspaceRepository(),
    private val countMcpInstances: () -> Int = { 0 },
    private val loadRecentFilter: () -> String? = ApplicationPreferences::getDiscoverRecentFilter,
    private val saveRecentFilter: (String) -> Unit = ApplicationPreferences::setDiscoverRecentFilter,
    private val ioContext: CoroutineContext = Dispatchers.IO,
) {
    private val log = logger<DiscoverViewModel>()

    var totalChats by mutableStateOf<Int?>(null)
        private set

    var totalProjects by mutableStateOf<Int?>(null)
        private set

    var totalPlans by mutableStateOf<Int?>(null)
        private set

    var totalAgentRuns by mutableStateOf<Int?>(null)
        private set

    var totalResourceCollections by mutableStateOf<Int?>(null)
        private set

    var totalPlanRuns by mutableStateOf<Int?>(null)
        private set

    var mcpInstanceCount by mutableStateOf<Int?>(null)
        private set

    /** Recent agent conversations, newest first. */
    var agentConversations by mutableStateOf<List<DiscoverItem.AgentConversation>>(emptyList())
        private set

    /** Recent runs of plans that still exist, newest first. */
    var planRuns by mutableStateOf<List<DiscoverItem.PlanRun>>(emptyList())
        private set

    /** Plans run most recently, for the "Run a plan" menu. */
    var recentPlans by mutableStateOf<List<PlanDef>>(emptyList())
        private set

    /** Workspaces whose folder exists, pinned first, for the "New agent task" menu. */
    var recentWorkspaces by mutableStateOf<List<Workspace>>(emptyList())
        private set

    /** Path of the most recently used workspace if its folder exists. */
    var lastUsedWorkspacePath by mutableStateOf<String?>(null)
        private set

    /** The Recent filter tab chosen by the user. */
    var recentFilter by mutableStateOf(RecentFilter.ALL)
        private set

    /** True once the first [refresh] has finished. */
    var isLoaded by mutableStateOf(false)
        private set

    private var refreshJob: Job? = null

    /** Reloads everything; a refresh still running is cancelled. */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val snapshot = try {
                withContext(ioContext) { load() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Failed to load Discover data: ${e.message ?: e.javaClass.simpleName}", e)
                null
            }
            if (snapshot != null) {
                totalChats = snapshot.totalChats
                totalProjects = snapshot.totalProjects
                totalPlans = snapshot.totalPlans
                totalAgentRuns = snapshot.totalAgentRuns
                totalResourceCollections = snapshot.totalResourceCollections
                totalPlanRuns = snapshot.totalPlanRuns
                mcpInstanceCount = snapshot.mcpInstanceCount
                agentConversations = snapshot.agentConversations
                planRuns = snapshot.planRuns
                recentPlans = snapshot.recentPlans
                recentWorkspaces = snapshot.recentWorkspaces
                lastUsedWorkspacePath = snapshot.lastUsedWorkspacePath
                recentFilter = snapshot.recentFilter
                isLoaded = true
            }
        }
    }

    /** Selects and persists the Recent filter tab. */
    fun selectRecentFilter(filter: RecentFilter) {
        if (filter == recentFilter) return
        recentFilter = filter
        scope.launch(ioContext) { saveRecentFilter(filter.name) }
    }

    private fun load(): Snapshot {
        val workspaces = workspaceRepository.findAll()
        val workspacesById = workspaces.associateBy { it.id }
        val folderExists = mutableMapOf<String, Boolean>()
        fun exists(path: String) = folderExists.getOrPut(path) { File(path).isDirectory }

        val plansById = planDefRepository.getAll().associateBy { it.id }
        val limit = DiscoverActivity.RECENT_LIMIT

        return Snapshot(
            totalChats = chatSessionRepository.countAll(),
            totalProjects = projectRepository.countAll(),
            totalPlans = planDefRepository.count(),
            totalAgentRuns = agentRunHistoryRepository.countAll(),
            totalResourceCollections = resourceCollectionRepository.countAll(),
            totalPlanRuns = planExecutionRepository.count(),
            mcpInstanceCount = runCatching(countMcpInstances).getOrDefault(0),
            agentConversations = agentRunHistoryRepository.findRecentConversations(limit).mapNotNull { turn ->
                workspacesById[turn.workspaceId]?.let { workspace ->
                    DiscoverItem.AgentConversation(turn, workspace.name, workspace.path, exists(workspace.path))
                }
            },
            // Runs of deleted plans are skipped, so read extra rows to still fill the list.
            planRuns = planExecutionRepository.findRecent(limit * 2)
                .mapNotNull { execution -> plansById[execution.planId]?.let { DiscoverItem.PlanRun(it, execution) } }
                .take(limit),
            recentPlans = planExecutionRepository.findRecentPlanIds(MENU_LIMIT * 2).mapNotNull(plansById::get).take(MENU_LIMIT),
            recentWorkspaces = workspaces.filter { exists(it.path) }.take(MENU_LIMIT),
            lastUsedWorkspacePath = workspaceRepository.findMostRecentlyUsed()?.run { path.takeIf(::exists) },
            recentFilter = RecentFilter.fromName(loadRecentFilter()),
        )
    }

    private data class Snapshot(
        val totalChats: Int,
        val totalProjects: Int,
        val totalPlans: Int,
        val totalAgentRuns: Int,
        val totalResourceCollections: Int,
        val totalPlanRuns: Int,
        val mcpInstanceCount: Int,
        val agentConversations: List<DiscoverItem.AgentConversation>,
        val planRuns: List<DiscoverItem.PlanRun>,
        val recentPlans: List<PlanDef>,
        val recentWorkspaces: List<Workspace>,
        val lastUsedWorkspacePath: String?,
        val recentFilter: RecentFilter,
    )

    companion object {
        /** Number of entries in the "New agent task" and "Run a plan" menus. */
        const val MENU_LIMIT = 5
    }
}
