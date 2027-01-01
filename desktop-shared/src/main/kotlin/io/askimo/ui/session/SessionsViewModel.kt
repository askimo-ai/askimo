/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.db.Pageable
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.BookmarkToggledEvent
import io.askimo.core.event.internal.ProjectsRefreshEvent
import io.askimo.core.event.internal.SessionCreatedEvent
import io.askimo.core.event.internal.SessionTitleUpdatedEvent
import io.askimo.core.event.internal.SessionsRefreshEvent
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.shell.PinnedSidebarState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/**
 * ViewModel for managing sessions view state and operations.
 */
class SessionsViewModel(
    private val scope: CoroutineScope,
    private val sessionService: ChatSessionService,
    private val sessionManager: SessionManager,
    private val onCreateNewSession: () -> String,
    onRenameComplete: () -> Unit = {}, // Callback when rename completes
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PinnedSidebarState {
    private val log = logger<SessionsViewModel>()

    companion object {
        const val MAX_SIDEBAR_SESSIONS = 50

        const val MAX_FILENAME_LENGTH = 255
    }

    var pagedSessions by mutableStateOf<Pageable<ChatSession>?>(null)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var recentSessions by mutableStateOf<List<ChatSession>>(emptyList())
        private set

    private val labels = SessionLabelsState(
        scope = scope,
        sessionService = sessionService,
        ioDispatcher = ioDispatcher,
        recentSessionIds = { recentSessions.map { it.id } },
        onError = { errorMessage = it },
    )

    private val export = SessionExportState(
        scope = scope,
        sessionService = sessionService,
        ioDispatcher = ioDispatcher,
        onError = { errorMessage = it },
    )

    private val rename = SessionRenameState(
        scope = scope,
        sessionService = sessionService,
        ioDispatcher = ioDispatcher,
        onRenamed = { refresh() },
        onRenameComplete = onRenameComplete,
        onError = { errorMessage = it },
    )

    /** Current sort option for [recentSessions] in the sidebar, persisted across restarts. */
    var sortOption by mutableStateOf(SessionSortOption.fromPrefValue(ApplicationPreferences.getSidebarSessionsSortOption()))
        private set

    /** [recentSessions] reordered per [sortOption] for display in the sidebar. */
    val sortedRecentSessions: List<ChatSession>
        get() = recentSessions.sortedByOption(sortOption)

    /** Change the sidebar's sessions sort option and persist the choice. */
    fun selectSortOption(option: SessionSortOption) {
        if (sortOption == option) return
        sortOption = option
        ApplicationPreferences.setSidebarSessionsSortOption(option.prefValue)
    }

    /** Current group option for [recentSessions] in the sidebar, persisted across restarts. */
    var groupOption by mutableStateOf(SessionGroupOption.fromPrefValue(ApplicationPreferences.getSidebarSessionsGroupOption()))
        private set

    /** Change the sidebar's sessions group option and persist the choice. */
    fun selectGroupOption(option: SessionGroupOption) {
        if (groupOption == option) return
        groupOption = option
        ApplicationPreferences.setSidebarSessionsGroupOption(option.prefValue)
    }

    /** Transient (non-persisted) inline search query for filtering the sidebar's sessions list. */
    var sidebarSearchQuery by mutableStateOf("")

    /** [sortedRecentSessions] filtered per [sidebarSearchQuery] for display in the sidebar. */
    val filteredSortedRecentSessions: List<ChatSession>
        get() = sortedRecentSessions.filteredByQuery(sidebarSearchQuery)

    /** Whether the sidebar's bulk-selection mode is active. */
    var isSelectionMode by mutableStateOf(false)
        private set

    /** IDs of sessions currently selected while [isSelectionMode] is active. */
    var selectedSessionIds by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Toggles bulk-selection mode. Turning it off always clears any current selection. */
    fun toggleSelectionMode() {
        isSelectionMode = !isSelectionMode
        if (!isSelectionMode) {
            selectedSessionIds = emptySet()
        }
    }

    /** Toggles whether [sessionId] is selected. */
    fun toggleSessionSelected(sessionId: String) {
        selectedSessionIds = if (selectedSessionIds.contains(sessionId)) {
            selectedSessionIds - sessionId
        } else {
            selectedSessionIds + sessionId
        }
    }

    /** Selects every session in [visibleIds] (the currently visible/filtered sessions only). */
    fun selectAllVisible(visibleIds: List<String>) {
        selectedSessionIds = visibleIds.toSet()
    }

    /** Clears the current selection without leaving selection mode. */
    fun clearSelection() {
        selectedSessionIds = emptySet()
    }

    /** Deletes every currently selected session, then refreshes the list and exits selection mode. */
    fun bulkDeleteSelected() {
        val ids = selectedSessionIds
        if (ids.isEmpty()) return
        scope.launch {
            try {
                withContext(ioDispatcher) {
                    sessionService.deleteSessions(ids.toList())
                }
                isSelectionMode = false
                selectedSessionIds = emptySet()
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "deleting selected sessions",
                    LocalizationManager.getString("sessions.error.deleting"),
                )
            }
        }
    }

    /**
     * Moves every currently selected session to [projectId] (or removes them from their project
     * when null), then refreshes the list and exits selection mode.
     */
    fun bulkMoveSelectedToProject(projectId: String?) {
        val ids = selectedSessionIds
        if (ids.isEmpty()) return
        scope.launch {
            try {
                withContext(ioDispatcher) {
                    sessionService.updateSessionProjectForIds(ids.toList(), projectId)
                }
                EventBus.post(
                    ProjectsRefreshEvent(reason = "${ids.size} session(s) moved to project ${projectId ?: "none"}"),
                )
                EventBus.post(
                    SessionsRefreshEvent(reason = "${ids.size} session(s) moved to project ${projectId ?: "none"}"),
                )
                isSelectionMode = false
                selectedSessionIds = emptySet()
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "moving selected sessions",
                    LocalizationManager.getString("sessions.error.deleting"),
                )
            }
        }
    }

    /**
     * All starred sessions, loaded independently via [ChatSessionService.getStarredSessions].
     * This covers sessions of any age, not just the recent-sessions window.
     * Implements [PinnedSidebarState].
     */
    override var starredSessions by mutableStateOf<List<ChatSession>>(emptyList())
        private set

    var totalSessionCount by mutableStateOf(0)
        private set

    /** sessionId → number of bookmarked messages. Only populated for sessions that have ≥1 bookmark. */
    var bookmarkCountsBySession by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** All labels the user has defined, ordered by name — loaded alongside [recentSessions]. */
    val allLabels: List<Label> get() = labels.allLabels

    /** sessionId → assigned labels, bulk-loaded for the sessions currently visible in the sidebar. */
    val labelsBySessionId: Map<String, List<Label>> get() = labels.labelsBySessionId

    /**
     * labelId → total number of sessions carrying that label (across *all* sessions, not just
     * those currently loaded in the sidebar) — used by [manageLabelsDialog] to warn before
     * deleting a label that's still in use.
     */
    val labelUsageCounts: Map<String, Int> get() = labels.labelUsageCounts

    /** Label ids currently selected in the sidebar's filter-by-label chip row ("any of" semantics). */
    val selectedLabelFilterIds: Set<String> get() = labels.selectedLabelFilterIds

    /** [filteredSortedRecentSessions] further filtered by [selectedLabelFilterIds], for sidebar display. */
    val sidebarVisibleSessions: List<ChatSession>
        get() = filteredSortedRecentSessions.filteredByLabels(selectedLabelFilterIds, labelsBySessionId)

    /** Toggles whether [labelId] is part of the active sidebar label filter. */
    fun toggleLabelFilter(labelId: String) {
        labels.toggleLabelFilter(labelId)
    }

    /** Clears the active label filter. */
    fun clearLabelFilter() {
        labels.clearLabelFilter()
    }

    /** Whether the "Manage labels" dialog is currently shown. */
    val isManageLabelsDialogVisible: Boolean get() = labels.isManageLabelsDialogVisible

    fun openManageLabelsDialog() {
        labels.openManageLabelsDialog()
    }

    fun closeManageLabelsDialog() {
        labels.closeManageLabelsDialog()
    }

    /** Creates a new label, then refreshes [allLabels]. */
    fun createLabel(name: String, color: String) {
        labels.createLabel(name, color)
    }

    /** Renames/recolors an existing label, then refreshes [allLabels] and [labelsBySessionId]. */
    fun updateLabel(label: Label) {
        labels.updateLabel(label)
    }

    /** Deletes a label definition (cascades its assignment off every session), then refreshes state. */
    fun deleteLabel(labelId: String) {
        labels.deleteLabel(labelId)
    }

    /** Toggles whether [labelId] is assigned to [sessionId], applied optimistically then persisted. */
    fun toggleSessionLabel(sessionId: String, labelId: String) {
        labels.toggleSessionLabel(sessionId, labelId)
    }

    var searchQuery by mutableStateOf("")
        private set

    private var searchDebounceJob: Job? = null

    // Export dialog state
    val isExportDialogVisible: Boolean get() = export.isExportDialogVisible

    val exportSessionId: String? get() = export.exportSessionId

    val exportSessionTitle: String get() = export.exportSessionTitle

    val exportDefaultFilename: String get() = export.exportDefaultFilename

    val exportFormat: ExportFormat get() = export.exportFormat

    val successMessage: String? get() = export.successMessage

    // File overwrite confirmation state
    val isOverwriteConfirmationVisible: Boolean get() = export.isOverwriteConfirmationVisible

    val pendingExportPath: String? get() = export.pendingExportPath

    // Rename dialog state
    val isRenameDialogVisible: Boolean get() = rename.isRenameDialogVisible

    val renameSessionId: String? get() = rename.renameSessionId

    val renameCurrentTitle: String get() = rename.renameCurrentTitle

    private var sessionsPerPage = 10

    fun setPageSize(size: Int) {
        sessionsPerPage = size
        loadSessions(1)
    }

    init {
        loadSessions(1)
        loadRecentSessions()
        loadStarredSessions()
        subscribeToSessionEvents()
    }

    /**
     * Subscribe to internal events to keep session list updated.
     */
    private fun subscribeToSessionEvents() {
        // Listen for new session creation
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<SessionCreatedEvent>()
                .collect { event ->
                    if (event.projectId == null) {
                        log.debug("New session created: ${event.sessionId}, refreshing sidebar")
                        loadRecentSessions()
                    }
                }
        }

        // Listen for session title updates - update in-place instead of full reload
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<SessionTitleUpdatedEvent>()
                .collect { event ->
                    log.debug("Session ${event.sessionId} title updated to: ${event.newTitle}, updating in-place")
                    val updated = recentSessions.map { session ->
                        if (session.id == event.sessionId) session.copy(title = event.newTitle) else session
                    }
                    if (updated != recentSessions) {
                        recentSessions = updated
                    }
                    // Also update paged list if visible
                    pagedSessions?.let { paged ->
                        val updatedItems = paged.items.map { session ->
                            if (session.id == event.sessionId) session.copy(title = event.newTitle) else session
                        }
                        if (updatedItems != paged.items) {
                            pagedSessions = paged.copy(items = updatedItems)
                        }
                    }
                }
        }

        // Listen for generic session refresh requests
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<SessionsRefreshEvent>()
                .collect { event ->
                    log.debug("Sessions refresh requested: ${event.reason ?: "no reason specified"}")
                    loadRecentSessions()
                    loadStarredSessions()
                }
        }

        // Listen for bookmark toggles — update the sidebar badge count in-place,
        // no DB round-trip needed.
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<BookmarkToggledEvent>()
                .collect { event ->
                    val current = bookmarkCountsBySession[event.sessionId] ?: 0
                    val updated = (current + event.delta).coerceAtLeast(0)
                    bookmarkCountsBySession = if (updated == 0) {
                        bookmarkCountsBySession - event.sessionId
                    } else {
                        bookmarkCountsBySession + (event.sessionId to updated)
                    }
                    log.debug(
                        "Bookmark badge updated for session {}: {} → {}",
                        event.sessionId,
                        current,
                        updated,
                    )
                }
        }
    }

    /**
     * Load recent sessions for the sidebar.
     * Only loads sessions without a project (projectId is null).
     * Sessions with projects are shown in ProjectView.
     */
    fun loadRecentSessions() {
        scope.launch {
            try {
                val (sessions, total, bookmarkCounts) = withContext(ioDispatcher) {
                    val sessions = sessionService.getSessionsWithoutProject(MAX_SIDEBAR_SESSIONS)
                    val total = sessionService.countSessionsWithoutProject()
                    val bookmarkCounts = sessionService.getBookmarkCountsBySession()
                    Triple(sessions, total, bookmarkCounts)
                }
                recentSessions = sessions
                totalSessionCount = total
                bookmarkCountsBySession = bookmarkCounts
                labels.loadLabels(sessions.map { it.id })

                log.debug("Loaded ${sessions.size} sessions without projects (showing ${sessions.size} in sidebar, total: $total)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load recent sessions: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }

    /**
     * Load ALL starred sessions for the pinned sidebar section.
     */
    fun loadStarredSessions() {
        scope.launch {
            try {
                val sessions = withContext(ioDispatcher) {
                    sessionService.getStarredSessions()
                }
                starredSessions = sessions
                labels.loadLabels(sessions.map { it.id })
                log.debug("Loaded ${sessions.size} starred sessions for pinned section")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to load starred sessions: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }

    /**
     * Load sessions for a specific page, respecting any active [searchQuery].
     */
    fun loadSessions(page: Int = 1) {
        isLoading = true
        errorMessage = null

        scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    if (searchQuery.isBlank()) {
                        sessionService.getSessionsPagedWithoutProject(page, sessionsPerPage)
                    } else {
                        sessionService.searchSessionsWithoutProject(searchQuery, page, sessionsPerPage)
                    }
                }
                pagedSessions = result
                labels.loadLabels(result.items.map { it.id })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "loading sessions",
                    LocalizationManager.getString("sessions.error.loading"),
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
            delay(300.milliseconds)
            loadSessions(1)
        }
    }

    /**
     * Clear the search query and reload.
     */
    fun clearSearch() {
        searchQuery = ""
        searchDebounceJob?.cancel()
        loadSessions(1)
    }

    /**
     * Reload the current page.
     */
    fun refresh() {
        loadSessions(pagedSessions?.currentPage ?: 1)
        loadRecentSessions()
        loadStarredSessions()
    }

    /**
     * Go to the next page.
     */
    fun nextPage() {
        pagedSessions?.let { page ->
            if (page.hasNextPage) {
                loadSessions(page.currentPage + 1)
            }
        }
    }

    /**
     * Go to the previous page.
     */
    fun previousPage() {
        pagedSessions?.let { page ->
            if (page.hasPreviousPage) {
                loadSessions(page.currentPage - 1)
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
     * Delete a session with full cleanup including session manager state and automatic session switching.
     *
     * This method:
     * 1. Closes the session in SessionManager (stops any active streaming)
     * 2. Deletes the session from the database
     * 3. If the deleted session was active, switches to another session or creates a new one
     * 4. Refreshes the session list
     */
    fun deleteSessionWithCleanup(sessionId: String) {
        scope.launch {
            try {
                // 1. Clean up ViewModel and stop any active streaming
                sessionManager.closeSession(sessionId)

                // 2. Delete from database
                val wasDeleted = withContext(ioDispatcher) {
                    sessionService.deleteSession(sessionId)
                }

                if (wasDeleted) {
                    // 3. If deleted active session, switch to another or create new
                    if (sessionManager.activeSessionId == null) {
                        // Refresh to get updated list first
                        val updatedSessions = withContext(ioDispatcher) {
                            sessionService.getSessions(MAX_SIDEBAR_SESSIONS)
                        }

                        if (updatedSessions.isNotEmpty()) {
                            // Switch to first remaining session
                            sessionManager.switchToSession(updatedSessions.first().id)
                        } else {
                            // Create new empty session
                            val newSessionId = onCreateNewSession.invoke()
                            sessionManager.switchToSession(newSessionId)
                        }
                    }

                    // 4. Refresh the session list
                    refresh()
                } else {
                    errorMessage = LocalizationManager.getString("sessions.error.not.found")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "deleting session",
                    LocalizationManager.getString("sessions.error.deleting"),
                )
            }
        }
    }

    /**
     * Simple delete a session and refresh the list (without session manager cleanup).
     * Used when session manager is not available or cleanup is not needed.
     */
    fun deleteSession(sessionId: String) {
        scope.launch {
            try {
                val wasDeleted = withContext(ioDispatcher) {
                    sessionService.deleteSession(sessionId)
                }
                if (wasDeleted) {
                    refresh()
                } else {
                    errorMessage = LocalizationManager.getString("sessions.error.not.found")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "deleting session",
                    LocalizationManager.getString("sessions.error.deleting"),
                )
            }
        }
    }

    /**
     * Update the starred status of a session and refresh the list.
     */
    fun updateSessionStarred(sessionId: String, isStarred: Boolean) {
        scope.launch {
            try {
                val wasUpdated = withContext(ioDispatcher) {
                    sessionService.updateSessionStarred(sessionId, isStarred)
                }
                if (wasUpdated) {
                    refresh()
                } else {
                    errorMessage = LocalizationManager.getString("sessions.error.not.found")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = ExceptionHandler.handle(
                    e,
                    "updating session",
                    LocalizationManager.getString("sessions.error.updating"),
                )
            }
        }
    }

    /** Show the rename dialog for a session. */
    fun showRenameDialog(sessionId: String) {
        rename.showRenameDialog(sessionId)
    }

    /** Dismiss the rename dialog. */
    fun dismissRenameDialog() {
        rename.dismissRenameDialog()
    }

    /** Execute the actual rename after user confirms new title. */
    fun executeRename(newTitle: String) {
        rename.executeRename(newTitle)
    }

    /**
     * Export a session in the selected format.
     * Shows a styled export dialog to choose format and location.
     */
    fun exportSession(sessionId: String) {
        export.exportSession(sessionId)
    }

    /** Update the export format and refresh the default filename. */
    fun updateExportFormat(format: ExportFormat) {
        export.updateExportFormat(format)
    }

    /** Dismiss the export dialog. */
    fun dismissExportDialog() {
        export.dismissExportDialog()
    }

    /** Execute the actual export after user confirms file location. */
    fun executeExport(fullPath: String) {
        export.executeExport(fullPath)
    }

    /** Confirm overwrite and proceed with export. */
    fun confirmOverwrite() {
        export.confirmOverwrite()
    }

    /** Cancel overwrite confirmation. */
    fun cancelOverwrite() {
        export.cancelOverwrite()
    }

    /** Dismiss the success message. */
    fun dismissSuccessMessage() {
        export.dismissSuccessMessage()
    }
}
