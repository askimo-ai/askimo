/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.repository.AgentRunHistoryRepository
import io.askimo.core.agent.service.WorkspaceService
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.AgentRunCompletedEvent
import io.askimo.core.event.internal.AgentRunTitleUpdatedEvent
import io.askimo.ui.common.workspace.ActiveWorkspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.io.File

/**
 * ViewModel backing `agentsView` — owns current workspace, run-history list, and pending
 * history record for preload. Mirrors [io.askimo.ui.chat.ChatViewModel] for agent runs.
 */
internal class AgentsViewModel(
    private val scope: CoroutineScope,
    private val activeWorkspace: ActiveWorkspace,
    start: AgentHostStart = AgentHostStart.LastUsed,
    private val workspaceService: WorkspaceService = GlobalContext.get().get(),
    private val historyRepo: AgentRunHistoryRepository = DatabaseManager.getInstance().getAgentRunHistoryRepository(),
) {
    // User-chosen workspace (persisted across sessions). Resolved off the UI thread since
    // workspaceService.resolveCurrent() does several blocking DB transactions.
    // Runs/history must never be saved before this resolves — the agent_run_history table
    // enforces a NOT NULL foreign key on workspace_id, so a real, persisted Workspace row
    // must exist first.
    var workspace by mutableStateOf<Workspace?>(null)
        private set

    /** True until the start workspace is known; afterwards a null [workspace] means "no workspace open". */
    var isResolving by mutableStateOf(start == AgentHostStart.LastUsed)
        private set

    // One row per conversation — the latest turn represents the whole thread in the list;
    // selecting it reconstructs the full multi-turn conversation (see AgentRunViewModel.preload).
    var runHistory by mutableStateOf(emptyList<AgentRunRecord>())
        private set

    var pendingHistoryRecord by mutableStateOf<AgentRunRecord?>(null)
        private set

    // Bumped every time a run completes — used by the workspace-files panel to know when
    // to refresh its listing (files may have changed) and auto-switch/expand to that tab.
    var historyRefreshKey by mutableStateOf(0)
        private set

    init {
        when (start) {
            AgentHostStart.LastUsed -> resolveWorkspace()
            AgentHostStart.Empty -> activeWorkspace.update(null)
            is AgentHostStart.Open -> showWorkspace(start.workspace, isSwitch = false)
        }
        observeTitleEvents()
        observeRunCompletionEvents()
    }

    private fun resolveWorkspace() {
        scope.launch {
            val resolved = withContext(Dispatchers.IO) { workspaceService.resolveCurrent() }
            isResolving = false
            showWorkspace(resolved, isSwitch = false)
        }
    }

    private fun showWorkspace(selected: Workspace, isSwitch: Boolean) {
        workspace = selected
        activeWorkspace.update(selected)
        if (isSwitch) historyRefreshKey++
        refreshHistory()
    }

    /** Live-patches a conversation's title the moment the async AI-generated title lands. */
    private fun observeTitleEvents() {
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<AgentRunTitleUpdatedEvent>()
                .collect { event ->
                    runHistory = runHistory.map { record ->
                        if (record.conversationId == event.conversationId) {
                            record.copy(title = event.newTitle)
                        } else {
                            record
                        }
                    }
                }
        }
    }

    /**
     * Refresh history when a run completes in the current workspace.
     * Prevents stale issues when ViewModel survives navigation.
     */
    private fun observeRunCompletionEvents() {
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<AgentRunCompletedEvent>()
                .collect { event ->
                    val currentWorkspace = workspace
                    if (currentWorkspace != null && event.workspaceId == currentWorkspace.id) {
                        historyRefreshKey++
                        refreshHistory()
                    }
                }
        }
    }

    fun refreshHistory() {
        val ws = workspace ?: return
        scope.launch {
            val all = withContext(Dispatchers.IO) { historyRepo.findByWorkspaceId(ws.id) }
            runHistory = all
                .groupBy { it.conversationId }
                .map { (_, turns) -> turns.maxBy { it.createdAt } }
                .sortedWith(compareByDescending<AgentRunRecord> { it.isPinned }.thenByDescending { it.createdAt })
        }
    }

    fun selectWorkspace(dir: File) {
        // Old ViewModel stays cached so in-flight runs complete. Manager evicts inactive
        // ViewModels when capacity is reached.
        isResolving = false
        showWorkspace(workspaceService.select(dir), isSwitch = true)
    }

    /** Leaves the host with no workspace (the empty state); runs keep going in the background. */
    fun clearWorkspace() {
        isResolving = false
        workspace = null
        runHistory = emptyList()
        activeWorkspace.update(null)
    }

    fun selectHistoryRecord(record: AgentRunRecord) {
        pendingHistoryRecord = record
    }

    /** Loads the latest turn of [conversationId] and selects it, as if picked from history. */
    fun openConversation(conversationId: String) {
        scope.launch {
            val latest = withContext(Dispatchers.IO) { historyRepo.findByConversationId(conversationId).maxByOrNull { it.createdAt } }
            latest?.let(::selectHistoryRecord)
        }
    }

    fun consumePendingHistoryRecord() {
        pendingHistoryRecord = null
    }

    fun togglePinHistoryRecord(record: AgentRunRecord) {
        val isPinned = !record.isPinned
        runHistory = runHistory
            .map { if (it.conversationId == record.conversationId) it.copy(isPinned = isPinned) else it }
            .sortedWith(compareByDescending<AgentRunRecord> { it.isPinned }.thenByDescending { it.createdAt })
        scope.launch {
            withContext(Dispatchers.IO) { historyRepo.setPinnedForConversation(record.conversationId, isPinned) }
            refreshHistory()
        }
    }

    fun deleteHistoryRecord(record: AgentRunRecord) {
        scope.launch {
            withContext(Dispatchers.IO) { historyRepo.deleteByConversationId(record.conversationId) }
            historyRefreshKey++
            refreshHistory()
        }
    }
}
