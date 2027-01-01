/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.ToolApprovalRequest
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.TurnTimelineGroup
import io.askimo.core.chat.mapper.ChatMessageMapper.toDTO
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.chat.service.ResumeSessionPaginatedResult
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.BookmarkToggledEvent
import io.askimo.core.event.internal.DiagramFixedEvent
import io.askimo.core.event.internal.ProjectRefreshEvent
import io.askimo.core.event.internal.SessionTitleUpdatedEvent
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.logging.logger
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.ui.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Instant

/**
 * Pluggable hook invoked when an AI message's content is edited in place, so a platform-specific
 * cache keyed by message id can be invalidated. No-op by default.
 *
 * Exists solely to decouple [ChatViewModel] (shared-jvm, used by both desktop and Android) from
 * desktop-only voice playback (`VoicePlaybackController`, `desktop-shared` — uses `AudioPlayer`/
 * `javax.sound.sampled`, never ported to Android). Desktop wires this to
 * `VoicePlaybackController::invalidate` at startup (see `DesktopModule.kt`); Android has no
 * voice-playback feature in its MVP scope, so it leaves this as the default no-op.
 */
object ChatMessageContentHooks {
    var onContentInvalidated: (String) -> Unit = {}
}

/**
 * ViewModel for chat state and interactions: messages, sending to the AI, loading/error
 * states, and resuming previous sessions.
 */
class ChatViewModel(
    private val sessionManager: SessionManager,
    scope: CoroutineScope,
    private val chatSessionService: ChatSessionService,
    private val chatDirectiveService: ChatDirectiveService,
) : ChatActions {
    private val log = logger<ChatViewModel>()

    // Scope owned by this ViewModel, parented off the shared app-lifetime `scope` (never
    // cancelled itself). All work here launches on viewModelScope so cleanup() can cancel
    // everything in one shot when SessionManager evicts this instance.
    private val viewModelJob = SupervisorJob(scope.coroutineContext[Job])
    private val viewModelScope = CoroutineScope(scope.coroutineContext + viewModelJob)

    private val ui = ChatUiState(chatDirectiveService.resolveDefaultDirectiveId(projectId = null))
    private val thinking = ThinkingIndicator(viewModelScope)
    private val memoryStatus = ChatMemoryStatus(viewModelScope, chatSessionService)
    private val settings = SessionSettingsPersister(viewModelScope, chatSessionService)
    private val history = ChatHistoryNavigator(ui, viewModelScope, chatSessionService)
    private val search = ChatSearchController(ui, viewModelScope, chatSessionService, history::jumpToMessage)
    private val turns = ChatTurnRunner(ui, thinking, sessionManager, chatSessionService, viewModelScope, ::refreshSessionTitle)

    val messages: List<ChatMessageDTO> get() = ui.messages
    val isLoading: Boolean get() = ui.isLoading
    val errorMessage: String? get() = ui.errorMessage
    val currentResponse: String get() = ui.currentResponse
    val isThinking: Boolean get() = thinking.isThinking
    val thinkingElapsedSeconds: Int get() = thinking.elapsedSeconds
    val thinkingFrameIndex: Int get() = thinking.frameIndex
    val isLoadingPrevious: Boolean get() = ui.isLoadingPrevious
    val hasMoreMessages: Boolean get() = ui.hasMoreMessages

    // Incremented on each prepend, letting the UI tell a prepend (keep viewport) apart
    // from an append (scroll to bottom).
    val prependGeneration: Int get() = ui.prependGeneration
    val isSearching: Boolean get() = search.isSearching
    val searchQuery: String get() = search.searchQuery
    val currentSearchResultIndex: Int get() = search.currentSearchResultIndex
    val searchResults: List<ChatMessageDTO> get() = search.searchResults
    val isSearchMode: Boolean get() = search.isSearchMode
    val selectedDirective: String? get() = ui.selectedDirective

    /** Persistent user-selected resource collections for this session (chip state). */
    val activeResourceCollectionIds: List<String> get() = ui.activeResourceCollectionIds

    /** Persistent set of MCP server IDs enabled in this session's tools popup. */
    val enabledMcpServerIds: Set<String> get() = ui.enabledMcpServerIds
    val sessionTitle: String? get() = ui.sessionTitle
    val project: Project? get() = ui.project
    val activeTimeline: List<TurnTimelineEntry> get() = ui.activeTimeline
    val pendingToolApproval: ToolApprovalRequest? get() = ui.pendingToolApproval

    // Per-message timelines (incl. thinking) for turns completed earlier in this session, keyed by message id.
    val completedTimelines: Map<String, List<TurnTimelineGroup>> get() = ui.completedTimelines
    val bookmarkedMessageIds: Set<String> get() = ui.bookmarkedMessageIds
    val pendingScrollToMessageId: String? get() = ui.pendingScrollToMessageId
    val memoryPressureLevel: MemoryPressureLevel get() = memoryStatus.pressureLevel
    val memoryUtilization: Float get() = memoryStatus.utilization
    val memoryUsedTokens: Int get() = memoryStatus.usedTokens
    val memoryBudgetTokens: Int get() = memoryStatus.budgetTokens
    val isCompressing: Boolean get() = memoryStatus.isCompressing
    val isContextSizeLearned: Boolean get() = memoryStatus.isContextSizeLearned

    // The user message currently being edited, or null. Session-scoped (one ChatViewModel per
    // session, cached in SessionManager)
    val editingMessage: ChatMessageDTO? get() = ui.editingMessage

    override fun startEditingMessage(message: ChatMessageDTO) {
        ui.editingMessage = message
    }

    override fun cancelEditingMessage() {
        ui.editingMessage = null
    }

    val state: ChatState
        get() = ChatState(
            messages = messages,
            hasMoreMessages = hasMoreMessages,
            isLoadingPrevious = isLoadingPrevious,
            prependGeneration = prependGeneration,
            isLoading = isLoading,
            isThinking = isThinking,
            thinkingElapsedSeconds = thinkingElapsedSeconds,
            spinnerFrame = getSpinnerFrame(),
            errorMessage = errorMessage,
            isSearchMode = isSearchMode,
            searchQuery = searchQuery,
            searchResults = searchResults,
            currentSearchResultIndex = currentSearchResultIndex,
            isSearching = isSearching,
            selectedDirective = selectedDirective,
            activeResourceCollectionIds = activeResourceCollectionIds,
            enabledMcpServerIds = enabledMcpServerIds,
            sessionTitle = sessionTitle.orEmpty(),
            project = project,
            activeTimeline = activeTimeline,
            pendingToolApproval = pendingToolApproval,
            completedTimelines = completedTimelines,
            bookmarkedMessageIds = bookmarkedMessageIds,
            pendingScrollToMessageId = pendingScrollToMessageId,
            memoryPressureLevel = memoryPressureLevel,
            memoryUtilization = memoryUtilization,
            memoryUsedTokens = memoryUsedTokens,
            memoryBudgetTokens = memoryBudgetTokens,
            isCompressing = isCompressing,
            isContextSizeLearned = isContextSizeLearned,
            editingMessage = editingMessage,
        )

    /**
     * Refresh the session title from the database.
     * Called after sending messages to update the auto-generated title.
     */
    fun refreshSessionTitle() {
        val sessionId = ui.currentSessionId.value ?: return
        viewModelScope.launch {
            try {
                val session = withContext(Dispatchers.IO) {
                    chatSessionService.getSessionById(sessionId)
                }
                ui.sessionTitle = session?.title
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to refresh session title", e)
            }
        }
    }

    init {
        observeProjectEvents()
        observeSessionTitleEvents()
        observeDiagramFixedEvents()
    }

    /**
     * Updates the header title as soon as async AI title generation (in createSession)
     * completes, without waiting for the chat response to finish.
     */
    private fun observeSessionTitleEvents() {
        viewModelScope.launch {
            EventBus.internalEvents
                .filterIsInstance<SessionTitleUpdatedEvent>()
                .collect { event ->
                    if (event.sessionId == ui.currentSessionId.value) {
                        log.debug("Session title updated to: ${event.newTitle}")
                        ui.sessionTitle = event.newTitle
                    }
                }
        }
    }

    /**
     * Persists AI-fixed diagrams (DiagramFixedEvent) to DB and in-memory state.
     */
    private fun observeDiagramFixedEvents() {
        viewModelScope.launch {
            EventBus.internalEvents
                .filterIsInstance<DiagramFixedEvent>()
                .collect { event -> persistFixedDiagram(event) }
        }
    }

    private fun persistFixedDiagram(event: DiagramFixedEvent) {
        val messageId = event.entityId
        val existing = ui.messages.find { it.id == messageId } ?: return
        val updatedContent = existing.content.replace(event.originalDiagram, event.fixedDiagram)
        if (updatedContent != existing.content) {
            log.debug("Persisting AI-fixed diagram for message {}", messageId)
            updateAIMessage(messageId, updatedContent)
        }
    }

    /**
     * Reloads the project when its reference materials change.
     */
    private fun observeProjectEvents() {
        viewModelScope.launch {
            EventBus.internalEvents
                .filterIsInstance<ProjectRefreshEvent>()
                .collect { event ->
                    // Only reload if it's for the current session's project
                    val currentProject = ui.project
                    if (currentProject != null && currentProject.id == event.projectId) {
                        log.debug("ProjectRefreshEvent received for project {}, reloading project data", event.projectId)
                        reloadProject(currentProject.id)
                    }
                }
        }
    }

    /**
     * Reload project data from database when reference materials change
     */
    private fun reloadProject(projectId: String) {
        viewModelScope.launch {
            try {
                val updatedProject = withContext(Dispatchers.IO) {
                    DatabaseManager.getInstance().getProjectRepository().getProject(projectId)
                }
                if (updatedProject != null) {
                    ui.project = updatedProject
                    log.debug("Project reloaded: {} with {} knowledge sources", updatedProject.name, updatedProject.knowledgeSources.size)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to reload project {}", projectId, e)
            }
        }
    }

    /**
     * Get the current spinner frame character for the thinking indicator.
     */
    fun getSpinnerFrame(): Char = thinking.spinnerFrame

    /**
     * Send or edit a chat message.
     * This method handles both normal message sending and edit mode.
     *
     * @param creationMode The creation mode (Chat, Image, etc.)
     * @param message The message text
     * @param attachments Optional list of file attachments
     * @param editingMessage The message being edited (null for normal send)
     * @param enabledServerIds IDs of the MCP servers enabled for this message
     * @return The session ID after sending (or null if no session)
     */
    override fun sendOrEditMessage(
        creationMode: CreationMode,
        message: String,
        attachments: List<FileAttachmentDTO>,
        editingMessage: ChatMessageDTO?,
        enabledServerIds: Set<String>,
    ): String? {
        val currentSessionId = ui.currentSessionId.value
        if (message.isBlank() || ui.isLoading) return currentSessionId

        val originalMessageId = editingMessage?.id
        if (originalMessageId != null) {
            viewModelScope.launch {
                editMessage(originalMessageId)
                sendMessage(projectId = ui.project?.id, creationMode, message, attachments, enabledServerIds)
            }
            ui.editingMessage = null
        } else {
            sendMessage(projectId = ui.project?.id, creationMode, message, attachments, enabledServerIds)
        }

        return currentSessionId
    }

    /**
     * Retry an AI message by regenerating the response.
     * Marks the AI message and all newer messages as outdated, then resends the previous user message.
     *
     * @param messageId The AI message ID to retry
     * @param enabledServerIds IDs of the MCP servers enabled for the resent message
     */
    override fun retryMessage(messageId: String, enabledServerIds: Set<String>) {
        turns.retry(messageId, enabledServerIds)
    }

    /**
     * Send a message to the AI.
     *
     * @param projectId ID of the project the session belongs to, or null for a standalone chat
     * @param mode The creation mode (Chat, Image, etc.)
     * @param message The user's message
     * @param attachments Optional list of file attachments
     * @param enabledServerIds IDs of the MCP servers enabled for this message
     */
    fun sendMessage(projectId: String?, mode: CreationMode, message: String, attachments: List<FileAttachmentDTO> = emptyList(), enabledServerIds: Set<String> = emptySet()) {
        turns.send(projectId, mode, message, attachments, enabledServerIds)
    }

    /**
     * Cancel the current AI response.
     * Stops the transport stream. SessionManager saves the partial answer after draining its queue.
     */
    override fun cancelResponse() {
        turns.cancel()
    }

    /**
     * Binds this ViewModel to a brand-new, already-persisted-but-empty session directly,
     * skipping the async DB reload [resumeSession] does.
     *
     * Used right before [sendMessage] for a session's very first message. Calling
     * [resumeSession] here would race an async DB read against sendMessage's synchronous
     * in-memory `messages` mutation, and could wipe out the just-appended user
     * message/response by overwriting `messages` with the still-empty DB state. Since
     * there's nothing to load yet, we just set the fields directly.
     *
     * @param sessionId ID of the new session to bind to.
     * @param title Title of the new session.
     * @param project Project the session belongs to, or null for a standalone chat.
     * @param defaultDirectiveId Directive id to pre-select, already resolved by the caller
     *   on `Dispatchers.IO` (resolving it here would run blocking DB transactions, unsafe
     *   inside a Compose `Snapshot.withMutableSnapshot` block).
     * @param initialActiveResourceCollectionIds Resource collection chip selection carried
     *   over from the composer that created this session, if any.
     * @param initialEnabledMcpServerIds MCP servers already enabled in the composer that
     *   created this session, if any.
     */
    fun bindNewSession(
        sessionId: String,
        title: String,
        project: Project?,
        defaultDirectiveId: String?,
        initialActiveResourceCollectionIds: List<String> = emptyList(),
        initialEnabledMcpServerIds: Set<String> = emptySet(),
    ) {
        ui.currentSessionId.value = sessionId
        ui.sessionTitle = title
        ui.project = project
        ui.messages = emptyList()
        ui.currentCursor = null
        ui.hasMoreMessages = false
        ui.bookmarkedMessageIds = emptySet()
        ui.selectedDirective = defaultDirectiveId
        ui.activeResourceCollectionIds = initialActiveResourceCollectionIds
        ui.enabledMcpServerIds = initialEnabledMcpServerIds
        ui.errorMessage = null
    }

    /**
     * Resume a chat session by ID and load the most recent messages.
     * If the session is actively streaming, continue displaying the stream.
     *
     * @param sessionId The ID of the session to resume
     * @return true if successful, false otherwise
     */
    fun resumeSession(sessionId: String): Boolean {
        ui.currentSessionId.value = sessionId
        ui.editingMessage = null

        viewModelScope.launch {
            try {
                turns.cancelSubscriptions()
                ui.isLoading = true
                ui.errorMessage = null
                search.clear()

                val result = withContext(Dispatchers.IO) {
                    chatSessionService.resumeSessionPaginated(sessionId, MESSAGE_PAGE_SIZE)
                }

                if (result.isSuccess) {
                    applyResumedSession(sessionId, result)
                } else {
                    ui.errorMessage = result.errorMessage
                    ui.isLoading = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ui.errorMessage = ExceptionHandler.handle(e, "resuming session", "Failed to load session. Please try again.")
                ui.isLoading = false
            }
        }
        return true
    }

    private suspend fun applyResumedSession(sessionId: String, result: ResumeSessionPaginatedResult) {
        ui.messages = result.messages
        ui.currentCursor = result.cursor
        ui.hasMoreMessages = result.hasMore

        // Check for an interrupted AI response, only once all messages are loaded: if the last
        // non-outdated message is from the user and nothing is streaming, add an interrupted message.
        if (!ui.hasMoreMessages && ui.messages.isNotEmpty()) {
            val lastNonOutdatedMessage = ui.messages.lastOrNull { !it.isOutdated }
            if (lastNonOutdatedMessage != null && lastNonOutdatedMessage.isUser && sessionManager.getActiveThread(sessionId) == null) {
                val interruptedMessage = withContext(Dispatchers.IO) {
                    chatSessionService.saveAiResponse(
                        sessionId = sessionId,
                        response = "Response was interrupted. Please retry.",
                        isFailed = true,
                    )
                }
                ui.messages = ui.messages + interruptedMessage.toDTO()
            }
        }

        ui.selectedDirective = result.directiveId
        ui.activeResourceCollectionIds = result.activeResourceCollectionIds
        ui.enabledMcpServerIds = result.enabledMcpServerIds.toSet()
        ui.sessionTitle = result.title
        ui.project = result.project

        // Load bookmark IDs for this session so the UI can mark pinned messages
        ui.bookmarkedMessageIds = withContext(Dispatchers.IO) {
            chatSessionService.getBookmarkedMessages(sessionId).mapNotNull { it.id }.toSet()
        }

        memoryStatus.subscribe(sessionId)
        thinking.stop()

        if (sessionManager.getActiveThread(sessionId) != null) {
            turns.subscribe(sessionId)
        } else {
            ui.isLoading = false
        }
    }

    /**
     * Load previous messages when scrolling to the top.
     * Only loads if there are more messages available.
     */
    override fun loadPrevious() {
        history.loadPrevious()
    }

    /**
     * Search for messages in the current session.
     *
     * @param query The search query
     */
    override fun searchMessages(query: String) {
        search.search(query)
    }

    /**
     * Enable search mode without performing a search.
     */
    fun enableSearchMode() {
        search.enableSearchMode()
    }

    /**
     * Clear the search and return to normal view.
     */
    override fun clearSearch() {
        search.clear()
    }

    /**
     * Navigate to the next search result.
     */
    override fun nextSearchResult() {
        search.next()
    }

    /**
     * Navigate to the previous search result.
     */
    override fun previousSearchResult() {
        search.previous()
    }

    /**
     * Jump to a specific message in the conversation by loading context around it.
     *
     * @param messageId The ID of the message to jump to
     * @param messageTimestamp The timestamp of the message
     */
    fun jumpToMessage(messageId: String, messageTimestamp: Instant) {
        history.jumpToMessage(messageId, messageTimestamp)
    }

    /**
     * Mark the original message and all subsequent messages as outdated.
     * This should be called BEFORE creating the new edited message.
     * Does NOT reload messages - caller should reload after creating new message.
     *
     * @param originalMessageId The ID of the original message being edited
     * @return true if successful, false otherwise
     */
    suspend fun markOriginalAndSubsequentAsOutdated(originalMessageId: String): Boolean {
        val sessionId = ui.currentSessionId.value ?: return false

        return try {
            withContext(Dispatchers.IO) {
                val subsequentCount = chatSessionService.markMessagesAsOutdatedAfter(sessionId, originalMessageId)
                log.debug("Marked original message '$originalMessageId' and $subsequentCount subsequent messages as outdated")
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ui.errorMessage = ExceptionHandler.handle(e, "editing message", "Failed to mark messages as outdated.")
            false
        }
    }

    /**
     * Edit a user message by marking the original and subsequent messages as outdated.
     * Note: This does NOT create the new message - caller must call sendMessage() separately
     * with the new content and attachments.
     *
     * @param messageId The ID of the original message to edit
     */
    suspend fun editMessage(messageId: String) {
        try {
            if (markOriginalAndSubsequentAsOutdated(messageId)) {
                val originalIndex = ui.messages.indexOfFirst { it.id == messageId }
                ui.messages = ChatStreamingMessages.markOutdatedFrom(ui.messages, originalIndex)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ui.errorMessage = ExceptionHandler.handle(e, "editing message", "Failed to edit message. Please try again.")
        }
    }

    /**
     * Clear all messages and start a new chat.
     * Note: A new session will be created automatically when the first message is sent.
     */
    fun clearChat() {
        // Cancel in-flight streaming so it doesn't bleed isLoading/isThinking into the new session.
        turns.stop()
        thinking.reset()

        ui.messages = emptyList()
        ui.errorMessage = null
        ui.currentResponse = ""
        ui.isLoading = false
        ui.currentCursor = null
        ui.hasMoreMessages = false
        ui.currentSessionId.value = null
        ui.sessionTitle = null
        ui.project = null

        // Clear chip selections scoped to the previous session — otherwise a resource
        // collection (or bookmark) picked in the old chat would silently carry over and
        // apply to the brand-new session's first message.
        ui.activeResourceCollectionIds = emptyList()
        ui.enabledMcpServerIds = emptySet()
        ui.bookmarkedMessageIds = emptySet()

        ui.activeTimeline = emptyList()
        ui.completedTimelines = emptyMap()
        search.clear()
        memoryStatus.reset()

        // "New Chat" doesn't change activeSessionId until the first message creates a real
        // session, so edit mode must be reset here directly rather than relying on sessionId change.
        ui.editingMessage = null

        // Reset directive to the global default (no project context here).
        ui.selectedDirective = chatDirectiveService.resolveDefaultDirectiveId(projectId = null)

        // Clear the manager's active session so the newly created session (once the first
        // message fires SessionCreatedEvent) is adopted as active — otherwise the sidebar
        // would keep highlighting the old chat.
        sessionManager.markNewChatPending()
    }

    /**
     * Set the directive for the current or next chat session.
     * @param directiveId The directive ID to set (null to clear directive)
     */
    override fun setDirective(directiveId: String?) {
        ui.selectedDirective = directiveId
        ui.currentSessionId.value?.let { settings.saveDirective(it, directiveId) }
    }

    /**
     * Enable or disable live web search in the RAG retrieval pipeline for the current session.
     *
     * @param enabled true to include web results in RAG context, false to exclude them.
     */
    override fun setWebSearchInRag(enabled: Boolean) {
        ui.currentSessionId.value?.let { settings.saveWebSearch(it, enabled) }
    }

    /**
     * Replaces the active Resource Collections chip selection; updates state optimistically
     * and persists in the background, so the next message rebuilds the RAG retriever.
     */
    override fun setActiveResourceCollections(collectionIds: List<String>) {
        ui.activeResourceCollectionIds = collectionIds
        ui.currentSessionId.value?.let { settings.saveActiveResourceCollections(it, collectionIds) }
    }

    /**
     * Replaces the enabled MCP servers for this session's tools popup; updates state
     * optimistically and persists in the background.
     */
    override fun setEnabledMcpServers(serverIds: Set<String>) {
        ui.enabledMcpServerIds = serverIds
        ui.currentSessionId.value?.let { settings.saveEnabledMcpServers(it, serverIds) }
    }

    /**
     * Update the content of an AI message and mark it as edited.
     * This allows users to edit AI responses after they are generated.
     *
     * @param messageId The ID of the message to update
     * @param newContent The new content for the message
     */
    override fun updateAIMessage(messageId: String, newContent: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    chatSessionService.updateMessageContent(messageId, newContent)
                }

                // Content changed — any cached TTS audio for the old content is now stale.
                ChatMessageContentHooks.onContentInvalidated(messageId)

                ui.messages = ui.messages.map { message ->
                    if (message.id == messageId) message.copy(content = newContent, isEdited = true) else message
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ui.errorMessage = ExceptionHandler.handle(e, "updating message", "Failed to update message. Please try again.")
            }
        }
    }

    /**
     * Clean up all resources when this ViewModel is removed from cache.
     * This is called by SessionManager when the ViewModel needs to be evicted.
     */
    fun cleanup() {
        turns.stop()

        // Cancel this ViewModel's own scope — stops every coroutine it launched (event bus
        // observers, in-flight DB calls) so it can't keep mutating state after eviction.
        // Full cancel is safe: a cleaned-up ViewModel is always discarded; SessionManager
        // creates a fresh instance if the session is revisited.
        viewModelJob.cancel()
        thinking.stop()

        // Clear state to free memory
        ui.messages = emptyList()
        ui.currentResponse = ""
        ui.isLoading = false
        ui.errorMessage = null
        search.clear()

        log.debug("Cleaned up ChatViewModel for session: ${ui.currentSessionId.value ?: "none"}")
    }

    /**
     * Toggle the bookmark state of a message.
     * Updates the DB on a background thread and reflects the change immediately in UI state
     * for instant feedback (optimistic update).
     *
     * On success, emits a [BookmarkToggledEvent] so that SessionsViewModel can update
     * the sidebar bookmark-count badge without a full reload.
     */
    override fun toggleBookmark(messageId: String) {
        val isAdding = messageId !in ui.bookmarkedMessageIds
        ui.bookmarkedMessageIds = if (isAdding) ui.bookmarkedMessageIds + messageId else ui.bookmarkedMessageIds - messageId

        viewModelScope.launch {
            try {
                val isNowBookmarked = withContext(Dispatchers.IO) {
                    chatSessionService.toggleBookmark(messageId)
                }
                // Notify the sidebar so the bookmark-count badge updates immediately
                ui.currentSessionId.value?.let { sessionId ->
                    EventBus.post(BookmarkToggledEvent(sessionId = sessionId, delta = if (isNowBookmarked) +1 else -1))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Roll back the optimistic update on failure
                ui.bookmarkedMessageIds = if (isAdding) ui.bookmarkedMessageIds - messageId else ui.bookmarkedMessageIds + messageId
                log.error("Failed to toggle bookmark for message {}", messageId, e)
            }
        }
    }

    /**
     * Delete the turn started by the user message [messageId] and hide it from the chat.
     *
     * Bookmarks on deleted messages are kept in the database but hidden, so the sidebar
     * bookmark-count badge is decremented via [BookmarkToggledEvent].
     */
    override fun deleteMessage(messageId: String) {
        val sessionId = ui.currentSessionId.value ?: return
        if (ui.isLoading) {
            ui.errorMessage = "Please wait for the current response to complete before deleting."
            return
        }

        viewModelScope.launch {
            try {
                val deletedIds = withContext(Dispatchers.IO) {
                    chatSessionService.deleteTurn(sessionId, messageId)
                }.toSet()
                if (deletedIds.isNotEmpty()) {
                    removeDeletedMessages(sessionId, deletedIds)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to delete message {}", messageId, e)
                ui.errorMessage = ExceptionHandler.handle(e, "deleting message", "Failed to delete message. Please try again.")
            }
        }
    }

    private fun removeDeletedMessages(sessionId: String, deletedIds: Set<String>) {
        // The live timeline belongs to the last AI message. If that message was deleted,
        // clear it so it isn't drawn on the previous AI message, which becomes the last one.
        if (ui.messages.lastOrNull { !it.isUser }?.id in deletedIds) {
            ui.activeTimeline = emptyList()
        }
        ui.messages = ui.messages.filterNot { it.id in deletedIds }
        if (ui.editingMessage?.id in deletedIds) {
            ui.editingMessage = null
        }

        val hiddenBookmarks = ui.bookmarkedMessageIds.count { it in deletedIds }
        if (hiddenBookmarks > 0) {
            ui.bookmarkedMessageIds = ui.bookmarkedMessageIds - deletedIds
            EventBus.post(BookmarkToggledEvent(sessionId = sessionId, delta = -hiddenBookmarks))
        }
    }

    /**
     * Consume the pending scroll target after ChatView has scrolled to it.
     */
    override fun clearPendingScroll() {
        ui.pendingScrollToMessageId = null
    }

    /**
     * Forks the current session from [messageId] into a new independent session
     * (pre-populated up to and including that message) and switches to it immediately.
     *
     * Runs on [Dispatchers.IO] and is fire-and-forget — no loading state, since forking
     * is fast and doesn't block the current conversation.
     */
    override fun forkFromMessage(messageId: String) {
        val sourceSessionId = ui.currentSessionId.value ?: return

        viewModelScope.launch {
            try {
                val forkedSession = withContext(Dispatchers.IO) {
                    chatSessionService.forkSession(sourceSessionId, messageId)
                }
                // switchToSession updates activeSessionId and resumes the new session's ViewModel.
                sessionManager.switchToSession(forkedSession.id)
                log.debug("Forked session {} → navigated to {}", sourceSessionId, forkedSession.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to fork session from message {}", messageId, e)
                ui.errorMessage = "Failed to fork conversation. Please try again."
            }
        }
    }

    /**
     * Trigger an aggressive (COMPACT-mode) summarization on the current session's memory.
     * [isCompressing] stays true for the whole background cycle.
     */
    override fun compressMemory() {
        ui.currentSessionId.value?.let { memoryStatus.compress(it) }
    }
}
