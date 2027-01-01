/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import dev.langchain4j.data.message.Content
import dev.langchain4j.rag.content.retriever.ContentRetriever
import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Label
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.SESSION_TITLE_MAX_LENGTH
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.mapper.ChatMessageMapper.toDTO
import io.askimo.core.chat.mapper.ChatMessageMapper.toDTOs
import io.askimo.core.chat.mapper.ChatMessageMapper.toDomain
import io.askimo.core.chat.repository.ChatMessageRepository
import io.askimo.core.chat.repository.ChatSessionRepository
import io.askimo.core.chat.repository.LabelRepository
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.chat.repository.SessionMemoryRepository
import io.askimo.core.chat.util.AttachmentStorageException
import io.askimo.core.chat.util.AttachmentStorageManager
import io.askimo.core.chat.util.FileSizeExceededException
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.context.MessageRole
import io.askimo.core.db.DatabaseManager
import io.askimo.core.db.Pageable
import io.askimo.core.db.PaginationDirection
import io.askimo.core.db.SortOrder
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.PushDataToServerEvent
import io.askimo.core.event.internal.SessionCreatedEvent
import io.askimo.core.event.internal.SessionDeletedEvent
import io.askimo.core.event.internal.SessionTitleUpdatedEvent
import io.askimo.core.logging.logger
import io.askimo.core.memory.TokenAwareSummarizingMemory
import io.askimo.core.providers.ChatClient
import io.askimo.core.providers.HasBaseUrl
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.runAsBackgroundProbe
import io.askimo.core.rag.container.IndexingContainer
import io.askimo.core.vision.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Data class to hold both ChatClient and its associated memory for a session.
 * This allows us to access and update memory directly when needed.
 */
data class SessionChatContext(
    val chatClient: ChatClient,
    val memory: TokenAwareSummarizingMemory,
)

/**
 * A single conversation's worth of bookmarked messages, used by the global Bookmarks view.
 */
data class BookmarkGroup(
    val session: ChatSession,
    val messages: List<ChatMessageDTO>,
)

/**
 * Result of resuming a chat session.
 */
data class ResumeSessionResult(
    val isSuccess: Boolean,
    val sessionId: String,
    val messages: List<ChatMessageDTO> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Result of resuming a chat session with pagination.
 */
data class ResumeSessionPaginatedResult(
    val isSuccess: Boolean,
    val sessionId: String,
    val title: String? = null,
    val directiveId: String?,
    val project: Project? = null,
    val messages: List<ChatMessageDTO> = emptyList(),
    val cursor: Instant? = null,
    val hasMore: Boolean = false,
    val errorMessage: String? = null,
    /** Persistent user-selected resource collections for this session (chip state). */
    val activeResourceCollectionIds: List<String> = emptyList(),
    /** Persistent set of MCP server IDs enabled in this session's tools popup. */
    val enabledMcpServerIds: List<String> = emptyList(),
)

/**
 * Service for managing chat sessions with common logic shared between CLI and desktop.
 *
 * This service coordinates between multiple repositories to provide high-level
 * operations for chat session management, following the proper layered architecture.
 *
 * @param sessionRepository The chat session repository
 * @param messageRepository The chat message repository
 * @param sessionMemoryRepository The session memory repository
 * @param projectRepository The project repository
 * @param resourceCollectionRepository The resource collection repository
 * @param labelRepository The session label repository
 * @param appContext The application context
 */
// Facade over the session/message/label/bookmark repositories used by CLI, desktop and
// askimo-app; most public methods are one-line delegates. Splitting it would churn ~25
// callers across repos for a count. Revisit if a caller group needs only one capability.
@Suppress("TooManyFunctions")
class ChatSessionService(
    private val sessionRepository: ChatSessionRepository = DatabaseManager.getInstance().getChatSessionRepository(),
    private val messageRepository: ChatMessageRepository = DatabaseManager.getInstance().getChatMessageRepository(),
    private val sessionMemoryRepository: SessionMemoryRepository = DatabaseManager.getInstance().getSessionMemoryRepository(),
    private val projectRepository: ProjectRepository = DatabaseManager.getInstance().getProjectRepository(),
    resourceCollectionRepository: ResourceCollectionRepository = DatabaseManager.getInstance().getResourceCollectionRepository(),
    private val labelRepository: LabelRepository = DatabaseManager.getInstance().getLabelRepository(),
    private val appContext: AppContext,
) {
    private val log = logger<ChatSessionService>()

    private val eventScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val contextManager = SessionContextManager(
        appContext = appContext,
        sessionRepository = sessionRepository,
        projectRepository = projectRepository,
        resourceCollectionRepository = resourceCollectionRepository,
        sessionMemoryRepository = sessionMemoryRepository,
        eventScope = eventScope,
    )

    /**
     * Enable/disable live web search in RAG for a session. Evicts the cached
     * [SessionChatContext] so the next send rebuilds the retriever; memory is preserved.
     *
     * @param sessionId The session to update.
     * @param enabled   true to include web results in RAG retrieval.
     */
    fun setWebSearchForSession(sessionId: String, enabled: Boolean) {
        contextManager.setWebSearch(sessionId, enabled)
    }

    /**
     * Get or create shared memory for a session, so regular and vision clients
     * share the same conversation history.
     */
    internal fun getOrCreateSharedMemory(sessionId: String): TokenAwareSummarizingMemory = contextManager.getOrCreateMemory(sessionId)

    /**
     * Get or create a chat context (client + memory) for a session. Regular and
     * vision clients share the same memory for conversation continuity.
     *
     * Public so callers needing both the client and its exact memory (e.g. to append a
     * synthetic tool-result on approval denial/timeout) read both from this one cache entry
     * instead of a separate [getMemoryForSession] lookup, which could still return a
     * different/evicted instance despite the matching cache size.
     */
    fun getOrCreateContextForSession(sessionId: String): SessionChatContext = contextManager.getOrCreateContext(sessionId)

    /**
     * Returns the id(s) of the session's active Resource Collection, but only when
     * that collection is server-managed (see
     * [IndexingContainer.ServerResourceCollectionContainer]). Empty when a project
     * is active (a project takes precedence over the chip-selected collection) or
     * when the active collection, if any, is a local on-device one.
     *
     * Used to populate [io.askimo.core.providers.ProxyChatContext.Context.collectionIds]
     * right before a proxied streaming send, since retrieval for a server-managed
     * collection is performed entirely on the remote side — no local
     * [dev.langchain4j.rag.content.retriever.ContentRetriever] is built for it.
     */
    fun getActiveServerManagedCollectionIds(sessionId: String): List<String> = contextManager.activeServerManagedCollectionIds(sessionId)

    /**
     * Get or create a ChatClient for a session (vision-capable if requested).
     * Regular and vision clients share the same conversation memory.
     */
    fun getOrCreateClientForSession(
        sessionId: String,
    ): ChatClient = getOrCreateContextForSession(sessionId).chatClient

    /**
     * Get all sessions sorted by most recently updated first.
     */
    fun getSessions(limit: Int): List<ChatSession> = sessionRepository.getSessions(limit)

    fun getSessionsWithoutProject(limit: Int, sortOrder: SortOrder = SortOrder.DESC): List<ChatSession> = sessionRepository.getSessionsWithoutProject(limit, sortOrder == SortOrder.DESC)

    /**
     * Count all sessions not belonging to any project.
     */
    fun countSessionsWithoutProject(): Int = sessionRepository.countSessionsWithoutProject()

    /**
     * Associates every session in [sessionIds] with [projectId] (or removes them from their
     * project when null) in a single bulk SQL update rather than one statement per session.
     *
     * @return the number of sessions actually updated.
     */
    fun updateSessionProjectForIds(sessionIds: List<String>, projectId: String?): Int = sessionRepository.updateSessionProjectForIds(sessionIds, projectId)

    /**
     * Search sessions by title (case-insensitive) that have no project, with pagination.
     */
    fun searchSessionsWithoutProject(
        titleQuery: String,
        page: Int = 1,
        pageSize: Int = 10,
        sortOrder: SortOrder = SortOrder.DESC,
    ): Pageable<ChatSession> = sessionRepository.searchSessionsWithoutProject(titleQuery, page, pageSize, sortOrder == SortOrder.DESC)

    /**
     * Get sessions with pagination support.
     * Only returns sessions without a project (projectId is null).
     * Sessions with projects are accessed through ProjectView.
     *
     * @param page The page number (1-indexed)
     * @param pageSize The number of sessions per page
     * @param sortOrder Sort direction by updated time; [SortOrder.DESC] (newest first) by default
     * @return PagedSessions containing the sessions for the requested page and pagination info
     */
    fun getSessionsPagedWithoutProject(page: Int, pageSize: Int, sortOrder: SortOrder = SortOrder.DESC): Pageable<ChatSession> = sessionRepository.getSessionsPaged(page, pageSize, projectFilter = false, sortOrderDesc = sortOrder == SortOrder.DESC)

    // --- Labels (user-defined, colored, many-to-many with sessions) ---

    /** Lists all labels the user has defined, ordered by name. */
    fun listLabels(): List<Label> = labelRepository.list()

    /** Lists the labels currently assigned to [sessionId], ordered by name. */
    fun labelsForSession(sessionId: String): List<Label> = labelRepository.labelsForSession(sessionId)

    /**
     * Bulk-loads labels for multiple sessions (e.g. the sidebar's visible session list) in a
     * single query, avoiding N+1 lookups.
     */
    fun labelsForSessions(sessionIds: List<String>): Map<String, List<Label>> = labelRepository.labelsForSessions(sessionIds)

    /** Creates a new label (name + color). */
    fun createLabel(name: String, color: String): Label = labelRepository.create(Label(name = name.trim(), color = color))

    /** Renames/recolors an existing label. @return true if updated, false if it doesn't exist. */
    fun updateLabel(label: Label): Boolean = labelRepository.update(label)

    /** Deletes a label; it is unassigned from every session it was attached to (cascade). */
    fun deleteLabel(labelId: String): Boolean = labelRepository.delete(labelId)

    /**
     * Replaces the full set of labels assigned to [sessionId] with [labelIds] — used by the
     * sidebar's "Labels" picker menu, which lets the user toggle multiple labels at once.
     */
    fun setSessionLabels(sessionId: String, labelIds: List<String>) {
        labelRepository.setLabelsForSession(sessionId, labelIds)
        EventBus.post(PushDataToServerEvent(reason = "session labels changed"))
    }

    /** Session ids currently carrying [labelId] — used by the "group by label"/filter-by-label views. */
    fun sessionIdsForLabel(labelId: String): List<String> = labelRepository.sessionIdsForLabel(labelId)

    /**
     * Returns the cached memory for [sessionId] if currently loaded, or null if never
     * accessed / evicted. Used by ChatViewModel to subscribe to pressureLevel and call forceCompact.
     */
    fun getMemoryForSession(sessionId: String): TokenAwareSummarizingMemory? = contextManager.getMemory(sessionId)

    /**
     * Returns the memory for [sessionId], creating and caching it synchronously if
     * absent. A fast local DB read — safe to call on any background thread right
     * after session resume.
     */
    fun getOrCreateMemoryForSession(sessionId: String): TokenAwareSummarizingMemory = getOrCreateSharedMemory(sessionId)

    fun getSessionById(sessionId: String): ChatSession? = sessionRepository.getSession(sessionId)

    /**
     * Create a new session.
     *
     * @param session The session to create
     * @return The created session with generated ID (if not provided)
     */
    fun createSession(session: ChatSession): ChatSession {
        val createdSession = sessionRepository.createSession(session)

        getOrCreateClientForSession(createdSession.id)

        eventScope.launch {
            EventBus.emit(
                SessionCreatedEvent(
                    sessionId = createdSession.id,
                    projectId = createdSession.projectId,
                ),
            )
        }

        // Asynchronously generate a better AI title from the first user message.
        // The trimmed title is already persisted — this is a best-effort improvement.
        if (session.title.isNotBlank()) {
            eventScope.launch {
                val generateTitle: suspend () -> Unit = {
                    try {
                        val prompt = """
                            Generate a short, concise title (150 words max, no quotes, no punctuation at end)
                            for a conversation that starts with this user message:
                            "${session.title}"
                            Respond with only the title, nothing else.
                        """.trimIndent()
                        val utilityChatClient = appContext.createUtilityClient()

                        // Normalize to a single line and cap length before persisting/broadcasting
                        // (mirrors TitleGenerator.fallbackTitle) since the model may not honor
                        // the "short, no punctuation" instruction.
                        val aiTitle = utilityChatClient.sendMessage(prompt)
                            .trim()
                            .replace("\n", " ")
                            .take(SESSION_TITLE_MAX_LENGTH)

                        if (aiTitle.isNotBlank()) {
                            sessionRepository.updateSessionTitle(createdSession.id, aiTitle)

                            EventBus.emit(
                                SessionTitleUpdatedEvent(
                                    sessionId = createdSession.id,
                                    newTitle = aiTitle,
                                ),
                            )

                            log.debug("AI title generated for session {}: {}", createdSession.id, aiTitle)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        log.debug("Failed to generate AI title for session {}: {}", createdSession.id, e.message)
                    }
                }

                // Defer title generation until the user's real first response lands, then
                // serialize it against other background requests (capability probes, etc.)
                // for the same provider endpoint — this keeps the first visible response
                // from racing or queuing behind background work on any provider, not just
                // local single-slot servers (see runAsBackgroundProbe).
                val gateKey = (appContext.getCurrentProviderSettings() as? HasBaseUrl)?.baseUrl
                    ?: appContext.getActiveProvider().providerKey()
                runAsBackgroundProbe(createdSession.id, gateKey, AppConfig.models.requestTimeoutInSeconds.seconds, generateTitle)
            }
        }

        return createdSession
    }

    /**
     * Fork a session from a specific AI message. Creates a new independent session
     * pre-populated with all active (non-outdated) messages from [sourceSessionId]
     * up to and including [upToMessageId]. Inherits directiveId and projectId from
     * the source; all messages get fresh IDs. The source session is left untouched.
     *
     * @param sourceSessionId The ID of the session to fork from.
     * @param upToMessageId   The ID of the AI message to fork from (inclusive).
     * @return The newly created (forked) [ChatSession].
     * @throws IllegalArgumentException if [sourceSessionId] does not exist or
     *   [upToMessageId] is not found among its active messages.
     */
    fun forkSession(sourceSessionId: String, upToMessageId: String): ChatSession {
        val sourceSession = sessionRepository.getSession(sourceSessionId)
            ?: throw IllegalArgumentException("Source session $sourceSessionId not found")

        // Active messages up to and including the target message (chronological order)
        val allMessages = messageRepository.getMessages(sourceSessionId)
        val activeMessages = allMessages.filter { !it.isOutdated }
        val targetIndex = activeMessages.indexOfFirst { it.id == upToMessageId }
        require(targetIndex >= 0) {
            "Message $upToMessageId not found in active messages of session $sourceSessionId"
        }
        val messagesToCopy = activeMessages.subList(0, targetIndex + 1)

        // Create the forked session (title is already descriptive, no AI title generation)
        val forkedSession = sessionRepository.createSession(
            ChatSession(
                id = "",
                title = "Fork of: ${sourceSession.title}",
                directiveId = sourceSession.directiveId,
                projectId = sourceSession.projectId,
            ),
        )

        // Bulk-insert copied messages under the new session ID with fresh UUIDs
        val copiedMessages = messagesToCopy.map { msg ->
            msg.copy(
                id = "", // auto-UUID in addMessages()
                sessionId = forkedSession.id,
                isOutdated = false,
                isBookmarked = false,
                editParentId = null,
            )
        }
        messageRepository.addMessages(copiedMessages)

        // Persist the forked session's shared memory (TokenAwareSummarizingMemory) so its
        // chat client continues with the copied conversation history instead of starting
        // empty — mirrors messagesToCopy to MemoryMessage the same way
        // markMessagesAsOutdatedAfter does, then lets loadFromFilteredMemory handle both
        // in-memory population and DB persistence (including re-triggering summarization
        // if the copied history already exceeds the token threshold). The source session's
        // existing structured summary is intentionally not carried over (matches
        // markMessagesAsOutdatedAfter's precedent) — it's re-derived from scratch as the
        // forked history grows.
        val forkedMemoryMessages = messagesToCopy.map { it.toMemoryMessage() }
        // Best-effort: TokenAwareSummarizingMemory's constructor needs an active AI provider
        // (createUtilityClient()) — same constraint getOrCreateClientForSession's background
        // warm-up below already tolerates. Without this guard, forking in an environment with
        // no provider configured yet (e.g. first-run wizard, tests) would abort the whole fork
        // instead of just skipping the memory pre-population (the chat client lazily rebuilds
        // memory from these same copied DB messages on first real use anyway, in most flows).
        try {
            getOrCreateSharedMemory(forkedSession.id).loadFromFilteredMemory(forkedMemoryMessages)
        } catch (e: Exception) {
            log.debug("Could not pre-populate memory for forked session ${forkedSession.id}: ${e.message ?: e.javaClass.simpleName}")
        }

        // Reflect the bulk write in the session's updatedAt
        sessionRepository.touchSession(forkedSession.id)

        // Warm up a chat client for the new session in the background (optional —
        // falls back to on-demand creation if it fails, e.g. no model in tests).
        eventScope.launch {
            try {
                getOrCreateClientForSession(forkedSession.id)
                log.debug("Pre-created chat client for forked session ${forkedSession.id} in background")
            } catch (e: Exception) {
                log.debug("Could not pre-create chat client for forked session ${forkedSession.id}: ${e.message ?: e.javaClass.simpleName}")
            }
        }

        eventScope.launch {
            EventBus.emit(
                SessionCreatedEvent(
                    sessionId = forkedSession.id,
                    projectId = forkedSession.projectId,
                ),
            )
        }

        log.info(
            "Forked session {} from session {} up to message {} ({} messages copied)",
            forkedSession.id,
            sourceSessionId,
            upToMessageId,
            copiedMessages.size,
        )

        return forkedSession
    }

    /**
     * Delete a session and all its related data (messages and summaries).
     * This method coordinates the deletion across multiple repositories.
     *
     * @param sessionId The ID of the session to delete
     * @return true if the session was deleted, false if it didn't exist
     */
    fun deleteSession(sessionId: String): Boolean {
        contextManager.evictSession(sessionId)

        messageRepository.deleteMessagesBySession(sessionId)
        sessionMemoryRepository.deleteBySessionId(sessionId)

        // Attachment files are cleaned up via reference counting in the repository layer
        // (deleteMessagesBySession calls deleteAttachmentsByMessageId for each message)

        val wasDeleted = sessionRepository.deleteSession(sessionId)
        if (wasDeleted) {
            EventBus.post(SessionDeletedEvent(sessionId = sessionId))
        }
        return wasDeleted
    }

    /**
     * Deletes every session in [sessionIds] (and their messages/memory) as a single DB
     * transaction, instead of committing once per session — much faster for large bulk
     * selections since SQLite would otherwise fsync on every individual delete.
     *
     * @return the number of sessions actually deleted.
     */
    fun deleteSessions(sessionIds: List<String>): Int {
        if (sessionIds.isEmpty()) return 0
        var deletedCount = 0
        DatabaseManager.getInstance().db.transaction {
            sessionIds.forEach { sessionId -> if (deleteSession(sessionId)) deletedCount++ }
        }
        return deletedCount
    }

    /**
     * Update the starred status of a session.
     *
     * @param sessionId The ID of the session to update
     * @param isStarred true to star the session, false to unstar
     * @return true if the session was updated, false if it didn't exist
     */
    fun updateSessionStarred(sessionId: String, isStarred: Boolean): Boolean = sessionRepository.updateSessionStarred(sessionId, isStarred)

    /**
     * Rename the title of a chat session.
     * Marks the session as user-renamed so automatic title refresh is suppressed going forward.
     *
     * @param sessionId The ID of the session to rename
     * @param newTitle The new title for the session
     * @return true if the session was renamed, false if it didn't exist or the title is invalid
     */
    fun renameTitle(sessionId: String, newTitle: String): Boolean {
        val wasRenamed = sessionRepository.updateSessionTitle(sessionId, newTitle)
        if (wasRenamed) {
            sessionRepository.markAsUserRenamed(sessionId)
        }
        return wasRenamed
    }

    /**
     * Update the directive for a chat session.
     *
     * @param sessionId The ID of the session to update
     * @param directiveId The directive ID to set (null to clear directive)
     * @return true if the session was updated, false if it didn't exist
     */
    fun updateSessionDirective(sessionId: String, directiveId: String?): Boolean = sessionRepository.updateSessionDirective(sessionId, directiveId)

    /**
     * Update the persistent set of active Resource Collections for a session
     * (chip state — see [ChatSession.activeResourceCollectionIds]).
     *
     * Note: this only persists the selection; it doesn't (yet) feed RAG retrieval —
     * that wiring is a separate, later phase.
     *
     * @param sessionId The ID of the session to update
     * @param collectionIds The full replacement list of active collection ids
     * @return true if the session was updated, false if it didn't exist
     */
    fun updateSessionActiveResourceCollections(sessionId: String, collectionIds: List<String>): Boolean {
        val wasUpdated = sessionRepository.updateSessionActiveResourceCollections(sessionId, collectionIds)
        if (wasUpdated) {
            // Invalidate the cached client/retriever so the next message rebuilds the
            // RAG pipeline against the newly selected collection (or none, if cleared).
            contextManager.invalidateContext(sessionId)
            log.debug("Active resource collections updated for session {}, context cache invalidated", sessionId)
        }
        return wasUpdated
    }

    /**
     * Update the persistent set of enabled MCP servers for a session (tools popup
     * selection — see [ChatSession.enabledMcpServerIds]).
     *
     * @param sessionId The ID of the session to update
     * @param serverIds The full replacement list of enabled MCP server ids
     * @return true if the session was updated, false if it didn't exist
     */
    fun updateSessionEnabledMcpServers(sessionId: String, serverIds: List<String>): Boolean = sessionRepository.updateSessionEnabledMcpServers(sessionId, serverIds)

    /**
     * Add a message to a session and update the session's timestamp.
     *
     * @param message The message to add
     * @param syncedAt When non-null, the message is pre-marked synced at insert time (single DB call).
     *   Pass [kotlin.time.Clock.System.now] when the message is already persisted server-side so the sync push skips it.
     * @return The created message with generated ID
     */
    fun addMessage(message: ChatMessage, syncedAt: Instant? = null): ChatMessage {
        val createdMessage = messageRepository.addMessage(message, syncedAt)
        sessionRepository.touchSession(message.sessionId)
        EventBus.post(PushDataToServerEvent(reason = "message written"))
        return createdMessage
    }

    fun saveAiResponse(
        sessionId: String,
        response: String,
        /**
         * Pre-generated ID for the assistant message. When supplied, used as-is so
         * client and server agree on the same identity. Left blank (default), a new
         * UUID is generated at insert time.
         */
        messageId: String = "",
        isFailed: Boolean = false,
        inputTokens: Int? = null,
        outputTokens: Int? = null,
        totalTokens: Int? = null,
        durationMs: Long? = null,
        // Ordered tool-call + response-text blocks for this turn (Tool + Token only) —
        // mirrors AgentRunRecord.contentBlocks; see SessionManager.StreamingThread.timeline.
        contentBlocks: List<TurnTimelineEntry> = emptyList(),
    ): ChatMessage {
        // When a stable messageId was supplied and the message isn't a failure, the
        // server already persisted it. Pre-mark synced at insert time so no separate
        // markSynced() UPDATE is needed.
        val isPreSynced = messageId.isNotBlank() && !isFailed &&
            appContext.getActiveProvider() == ModelProvider.ASKIMO_PRO
        return addMessage(
            ChatMessage(
                id = messageId,
                sessionId = sessionId,
                role = MessageRole.ASSISTANT,
                content = response,
                isFailed = isFailed,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                totalTokens = totalTokens,
                durationMs = durationMs,
                contentBlocks = contentBlocks,
            ),
            syncedAt = if (isPreSynced) Clock.System.now() else null,
        )
    }

    /**
     * Get all messages for a session.
     *
     * @param sessionId The session ID
     * @return List of messages in chronological order
     */
    fun getMessages(sessionId: String): List<ChatMessageDTO> = messageRepository.getMessages(sessionId).toDTOs()

    /**
     * Mark messages as outdated after a specific message and update memory.
     * Clears the session memory and reloads it with the most recent 50 active messages.
     *
     * @param sessionId The session ID
     * @param fromMessageId The message ID to start from (exclusive)
     * @return Number of messages marked as outdated
     */
    fun markMessagesAsOutdatedAfter(sessionId: String, fromMessageId: String): Int {
        val count = messageRepository.markMessagesAsOutdatedAfter(sessionId, fromMessageId)

        // Get shared memory if session is active
        val sharedMemory = contextManager.getMemory(sessionId)

        if (sharedMemory != null) {
            // Clear session memory and reload with the most recent 50 active messages
            sessionMemoryRepository.deleteBySessionId(sessionId)

            val remainingMessages = messageRepository.getRecentActiveMessages(sessionId, limit = 50).drop(1)

            val memoryMessages = remainingMessages.map { it.toMemoryMessage() }

            sharedMemory.loadFromFilteredMemory(memoryMessages)

            log.debug(
                "Cleared memory and reloaded {} active messages for session {} after marking {} messages as outdated",
                memoryMessages.size,
                sessionId,
                count,
            )
        }

        return count
    }

    /**
     * Soft-delete a conversation turn (a user message plus its response) and rebuild the
     * session memory without it.
     *
     * Unlike [markMessagesAsOutdatedAfter], the memory is rebuilt even when the session isn't
     * cached: the persisted session memory (including its summary) would otherwise still hold
     * the deleted turn and bring it back the next time the memory is loaded.
     *
     * @param sessionId The session ID
     * @param userMessageId The user message that starts the turn
     * @return IDs of the soft-deleted messages (empty if nothing was deleted)
     */
    fun deleteTurn(sessionId: String, userMessageId: String): List<String> {
        val deletedIds = messageRepository.softDeleteTurn(sessionId, userMessageId)
        if (deletedIds.isEmpty()) return deletedIds

        sessionMemoryRepository.deleteBySessionId(sessionId)

        val remainingMessages = messageRepository.getRecentActiveMessages(sessionId, limit = 50)
        val memoryMessages = remainingMessages.map { it.toMemoryMessage() }

        // Best-effort, same as forkSession: creating the memory needs an active AI provider.
        // The stale persisted memory is already gone, so the deleted turn can't come back.
        try {
            getOrCreateSharedMemory(sessionId).loadFromFilteredMemory(memoryMessages)
        } catch (e: Exception) {
            log.debug("Could not rebuild memory for session $sessionId after deleting a turn: ${e.message ?: e.javaClass.simpleName}")
        }

        log.debug(
            "Soft-deleted {} messages from session {} and reloaded {} active messages into memory",
            deletedIds.size,
            sessionId,
            memoryMessages.size,
        )

        return deletedIds
    }

    /**
     * Update the content of a message and mark it as edited.
     *
     * @param messageId The ID of the message to update
     * @param newContent The new content for the message
     * @return Number of messages updated (should be 1)
     */
    fun updateMessageContent(messageId: String, newContent: String): Int = messageRepository.updateMessageContent(messageId, newContent)

    /**
     * Resume a chat session by ID.
     *
     * @param sessionId The ID of the session to resume
     * @return ResumeSessionResult containing success status, messages, and any error
     */
    fun resumeSession(sessionId: String): ResumeSessionResult {
        val paginatedResult = resumeSessionPaginated(sessionId, limit = Int.MAX_VALUE)

        return ResumeSessionResult(
            isSuccess = paginatedResult.isSuccess,
            sessionId = paginatedResult.sessionId,
            messages = paginatedResult.messages,
            errorMessage = paginatedResult.errorMessage,
        )
    }

    /**
     * Resume a chat session by ID with paginated messages.
     *
     * @param sessionId The ID of the session to resume
     * @param limit The number of messages to load
     * @return ResumeSessionPaginatedResult containing success status, messages, cursor, and any error
     */
    fun resumeSessionPaginated(sessionId: String, limit: Int): ResumeSessionPaginatedResult {
        val existingSession = sessionRepository.getSession(sessionId)

        return if (existingSession != null) {
            // Load messages first for fast UI rendering
            val (messages, cursor) = messageRepository.getMessagesPaginated(
                sessionId = sessionId,
                limit = limit,
                cursor = null,
                direction = PaginationDirection.BACKWARD,
            )

            val project = existingSession.projectId?.let { projectId ->
                projectRepository.getProject(projectId)
            }

            // Eagerly create/cache memory so pressureLevel/utilization StateFlows are
            // live as soon as ChatViewModel subscribes. Fast local DB read, safe here.
            try {
                getOrCreateSharedMemory(sessionId)
            } catch (e: Exception) {
                log.debug("Could not eagerly create shared memory for session $sessionId: ${e.message ?: e.javaClass.simpleName}")
            }

            // Pre-create the full chat client (model + retriever) in the background —
            // heavier, must not block UI message rendering.
            eventScope.launch {
                try {
                    getOrCreateClientForSession(sessionId)
                    log.debug("Pre-created chat client for session $sessionId in background")
                } catch (e: Exception) {
                    log.debug("Could not pre-create chat client for session $sessionId: ${e.message ?: e.javaClass.simpleName}")
                }
            }

            ResumeSessionPaginatedResult(
                isSuccess = true,
                sessionId = sessionId,
                title = existingSession.title,
                directiveId = existingSession.directiveId,
                project = project,
                messages = messages.toDTOs(),
                cursor = cursor,
                hasMore = cursor != null,
                activeResourceCollectionIds = existingSession.activeResourceCollectionIds,
                enabledMcpServerIds = existingSession.enabledMcpServerIds,
            )
        } else {
            ResumeSessionPaginatedResult(
                isSuccess = true,
                sessionId = sessionId,
                title = null,
                directiveId = null,
                project = null,
                messages = emptyList(),
                cursor = null,
                hasMore = false,
            )
        }
    }

    /**
     * Load previous messages for a session using pagination.
     *
     * @param sessionId The ID of the session
     * @param cursor The cursor to start from (timestamp of the oldest currently loaded message)
     * @param limit The number of messages to load
     * @return Pair of messages list and next cursor
     */
    fun loadPreviousMessages(sessionId: String, cursor: Instant, limit: Int): Pair<List<ChatMessageDTO>, Instant?> {
        val (messages, nextCursor) = messageRepository.getMessagesPaginated(
            sessionId = sessionId,
            limit = limit,
            cursor = cursor,
            direction = PaginationDirection.BACKWARD,
        )
        return Pair(messages.toDTOs(), nextCursor)
    }

    /**
     * Search messages in a session by content.
     *
     * @param sessionId The ID of the session to search in
     * @param searchQuery The search query (case-insensitive)
     * @param limit Maximum number of results to return
     * @return List of messages matching the search query
     */
    fun searchMessages(sessionId: String, searchQuery: String, limit: Int = 100): List<ChatMessageDTO> = messageRepository.searchMessages(sessionId, searchQuery, limit).toDTOs()

    /**
     * Get paginated messages for a session.
     *
     * @param sessionId The session ID
     * @param limit Number of messages to retrieve
     * @param cursor The cursor for pagination
     * @param direction Direction of pagination (FORWARD or BACKWARD)
     * @return Pair of messages list and next cursor
     */
    fun getMessagesPaginated(
        sessionId: String,
        limit: Int = 20,
        cursor: Instant? = null,
        direction: PaginationDirection = PaginationDirection.FORWARD,
    ): Pair<List<ChatMessageDTO>, Instant?> {
        val (messages, nextCursor) = messageRepository.getMessagesPaginated(sessionId, limit, cursor, direction)
        return Pair(messages.toDTOs(), nextCursor)
    }

    /**
     * Get all starred sessions.
     */
    fun getStarredSessions(): List<ChatSession> = sessionRepository.getStarredSessions()

    /**
     * Prepares a user message with attachments and URL contents as a UserMessage for
     * multi-modal support (text, images, file attachments, extracted URL contents).
     *
     * The directive (system instructions + session-specific directive) is prepended to
     * the user message to act as system-level instructions. LangChain4j AI Services sets
     * system messages at build time, so directives are prepended here to allow per-session
     * customization:
     * ```
     * [System Directive]
     * ---
     * [Session-Specific Directive]
     * ---
     * [User Message with Attachments and URL Contents]
     * ```
     * Attachments are inlined using file:// format; URLs detected with explicit intent
     * have their content extracted and appended.
     *
     * @return UserMessage ready to send to the AI (supports text + images)
     */
    fun prepareContextAndGetPromptForChat(
        sessionId: String,
        userMessage: ChatMessageDTO,
        willSaveUserMessage: Boolean,
    ): List<Content> {
        if (willSaveUserMessage) {
            // Save all attachments to persistent storage. If any attachment fails to save,
            // throw an exception to prevent persisting an orphaned message metadata.
            val attachmentsWithStorage = try {
                AttachmentStorageManager.saveAttachments(userMessage.attachments)
            } catch (e: FileSizeExceededException) {
                log.error("Attachment file too large: ${e.message ?: e.javaClass.simpleName}")
                throw e // Re-throw to prevent message persist
            } catch (e: AttachmentStorageException) {
                log.error("Attachment storage failed: ${e.message ?: e.javaClass.simpleName}")
                throw e // Re-throw to prevent message persist
            }

            // Pre-mark synced at insert time when the active provider persists messages
            // server-side — single DB call, no separate UPDATE needed.
            val preSyncedAt = if (appContext.getActiveProvider() == ModelProvider.ASKIMO_PRO) {
                Clock.System.now()
            } else {
                null
            }
            messageRepository.addMessage(
                ChatMessage(
                    id = requireNotNull(userMessage.id) { "A user message must have an id to be persisted" },
                    sessionId = sessionId,
                    role = MessageRole.USER,
                    content = userMessage.content,
                    attachments = attachmentsWithStorage.toDomain(),
                ),
                syncedAt = preSyncedAt,
            )
        }

        sessionRepository.touchSession(sessionId)

        // Generate a title only if the session doesn't have one yet
        val session = sessionRepository.getSession(sessionId)
        if (session?.title.isNullOrBlank()) {
            val generatedTitle = sessionRepository.generateAndUpdateTitle(sessionId, userMessage.content)

            eventScope.launch {
                EventBus.emit(
                    SessionTitleUpdatedEvent(
                        sessionId = sessionId,
                        newTitle = generatedTitle,
                    ),
                )
            }
        }

        // Enrich with attachments/URL contents, then convert (handles text-only and
        // multi-modal images).
        val enrichedContent = AttachmentPromptFormatter.format(userMessage)
        val enrichedMessage = userMessage.copy(content = enrichedContent)
        return enrichedMessage.toUserMessage()
    }

    /**
     * Toggle bookmark state for a message.
     * @return true if the message is now bookmarked, false if un-bookmarked.
     */
    fun toggleBookmark(messageId: String): Boolean = messageRepository.toggleBookmark(messageId)

    /**
     * Return all bookmarked messages for a given session, ordered by creation time.
     */
    fun getBookmarkedMessages(sessionId: String): List<ChatMessageDTO> = messageRepository.getBookmarkedMessages(sessionId).toDTOs()

    /**
     * Return all bookmarked messages across all sessions, ordered newest-first.
     * Used by the global Bookmarks view.
     */
    fun getAllBookmarkedMessages(): List<ChatMessageDTO> = messageRepository.getAllBookmarkedMessages().toDTOs()

    /**
     * Return a map of sessionId → bookmark count for sessions with at least one bookmark.
     * Used by the sidebar to show 🔖 N badges without per-row queries.
     */
    fun getBookmarkCountsBySession(): Map<String, Int> = messageRepository.getBookmarkCountsBySession()

    /**
     * Return all bookmarked messages across all sessions grouped by their conversation,
     * ordered by session's most recent activity descending.
     * Used by the global Bookmarks view.
     */
    fun getAllBookmarkGroups(): List<BookmarkGroup> {
        val rows = messageRepository.getAllBookmarkedWithSessions()
        if (rows.isEmpty()) return emptyList()

        // groupBy on a LinkedHashMap preserves DB result order, so sessions stay
        // sorted by updatedAt DESC and messages by createdAt ASC, per the ORDER BY.
        return rows
            .groupBy({ it.second }, { it.first })
            .map { (session, messages) -> BookmarkGroup(session, messages.map { it.toDTO() }) }
    }
}
