/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.grouped
import io.askimo.core.chat.mapper.ChatMessageMapper.toDTO
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.SendMessageErrorEvent
import io.askimo.core.event.internal.ChatCompletedEvent
import io.askimo.core.event.internal.ChatInProgressEvent
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.logging.logger
import io.askimo.core.providers.ChatCompletionSignal
import io.askimo.core.util.TextUtils
import io.askimo.ui.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.time.Clock

/**
 * Runs chat turns for [ChatViewModel]: sends or retries a user message through
 * [SessionManager], follows the resulting streaming thread into [state], and cancels it.
 * [onTurnCompleted] is called when a turn completes in the displayed session (refreshes the title).
 */
internal class ChatTurnRunner(
    private val state: ChatUiState,
    private val thinking: ThinkingIndicator,
    private val sessionManager: SessionManager,
    private val chatSessionService: ChatSessionService,
    private val scope: CoroutineScope,
    private val onTurnCompleted: () -> Unit,
) {
    private val log = logger<ChatTurnRunner>()

    // Where a retried response goes (null = append to end)
    private var retryInsertPosition: Int? = null

    private var currentJob: Job? = null

    // Active subscription jobs keyed by sessionId, for proper cleanup.
    private val activeSubscriptions = mutableMapOf<String, Job>()

    /** Sends a new user message ([projectId] is null for a standalone chat) and follows its response. */
    fun send(projectId: String?, mode: CreationMode, message: String, attachments: List<FileAttachmentDTO>, enabledServerIds: Set<String>) {
        if (message.isBlank() || state.isLoading) return

        // Clear tool chips/thinking content from the previous response.
        state.activeTimeline = emptyList()
        state.pendingToolApproval = null

        // Session ID must be set by this point (from resumeSession)
        val sessionId = state.currentSessionId.value ?: UUID.randomUUID().toString()

        // Show the raw message as the title immediately; refreshSessionTitle() overwrites it
        // with the AI-generated summary once ready (see ChatSessionService.createSession).
        if (state.messages.isEmpty() && state.sessionTitle.isNullOrBlank()) {
            state.sessionTitle = message
        }

        beginTurn(sessionId)

        val userMessage = ChatMessageDTO(
            content = message,
            isUser = true,
            id = UUID.randomUUID().toString(),
            timestamp = Clock.System.now(),
            attachments = attachments,
        )

        state.messages = state.messages + userMessage

        if (state.messages.size > MESSAGE_BUFFER_THRESHOLD) {
            state.messages = state.messages.takeLast(MESSAGE_PAGE_SIZE)
            state.currentCursor = state.messages.firstOrNull()?.timestamp
            state.hasMoreMessages = true
        }

        thinking.start()

        currentJob = scope.launch {
            try {
                trackDirectiveUse()
                val threadId = sessionManager.sendMessage(
                    projectId = projectId,
                    mode = mode,
                    sessionId = sessionId,
                    userMessage = userMessage,
                    willSaveUserMessage = true,
                    enabledServerIds = enabledServerIds,
                    directiveId = state.selectedDirective,
                    activeResourceCollectionIds = state.activeResourceCollectionIds,
                )

                if (threadId == null) {
                    state.errorMessage = "Please wait for the current response to complete before asking another question."
                    state.isLoading = false
                    signalCompleted(sessionId, hasFailed = true)
                    thinking.stop()
                } else {
                    if (state.currentSessionId.value == null) {
                        state.currentSessionId.value = sessionId
                    }
                    subscribe(sessionId)
                }
            } catch (e: Exception) {
                if (state.currentSessionId.value == sessionId) {
                    val renderedError = ExceptionHandler.handle(e, "sending message")
                    thinking.stop()
                    saveFailedPartialResponse(sessionId, renderedError)
                } else {
                    EventBus.emit(SendMessageErrorEvent(e))
                }
                state.isLoading = false
                signalCompleted(sessionId, hasFailed = true)
            }
        }
    }

    /**
     * Regenerates the AI message [messageId]: marks it and all newer messages as outdated, then
     * resends the user message before it. The new response is inserted right after the outdated one.
     */
    fun retry(messageId: String, enabledServerIds: Set<String>) {
        scope.launch {
            try {
                retryAiMessage(messageId, enabledServerIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to retry message", e)
                state.errorMessage = ExceptionHandler.handle(e, "retrying message", "Failed to retry message. Please try again.")
            }
        }
    }

    private suspend fun retryAiMessage(messageId: String, enabledServerIds: Set<String>) {
        val messages = state.messages
        val aiMessageIndex = messages.indexOfFirst { it.id == messageId }
        val userMessageIndex = messages.take(maxOf(aiMessageIndex, 0)).indexOfLast { it.isUser }
        val problem = when {
            aiMessageIndex == -1 -> "Cannot retry: message not found"
            messages[aiMessageIndex].isUser -> "Cannot retry: not an AI message"
            userMessageIndex == -1 -> "Cannot retry: no user message found"
            else -> null
        }
        if (problem != null) {
            log.error(problem)
            state.errorMessage = problem
            return
        }

        val userMessage = messages[userMessageIndex]
        val sessionId = state.currentSessionId.value ?: return

        withContext(Dispatchers.IO) {
            chatSessionService.markMessagesAsOutdatedAfter(sessionId, messageId)
        }
        state.messages = ChatStreamingMessages.markOutdatedFrom(state.messages, aiMessageIndex)
        retryInsertPosition = aiMessageIndex + 1

        beginTurn(sessionId)
        // Clear tool chips and thinking content from the previous response before retrying
        state.activeTimeline = emptyList()
        state.pendingToolApproval = null
        thinking.start()

        currentJob = scope.launch { resendRetriedUserMessage(sessionId, userMessage, enabledServerIds) }
    }

    private suspend fun resendRetriedUserMessage(sessionId: String, userMessage: ChatMessageDTO, enabledServerIds: Set<String>) {
        try {
            trackDirectiveUse()
            val threadId = sessionManager.sendMessage(
                projectId = state.project?.id,
                mode = CreationMode.Chat,
                sessionId = sessionId,
                userMessage = userMessage,
                willSaveUserMessage = false,
                enabledServerIds = enabledServerIds,
                directiveId = state.selectedDirective,
            )

            if (threadId == null) {
                state.errorMessage = "Please wait for the current response to complete before retrying."
                state.isLoading = false
                signalCompleted(sessionId, hasFailed = true)
                thinking.stop()
                return
            }

            subscribe(sessionId)
        } catch (e: Exception) {
            log.error("Failed to retry message", e)
            if (state.currentSessionId.value == sessionId) {
                val renderedError = ExceptionHandler.handle(e, "retrying message")
                state.isLoading = false
                signalCompleted(sessionId, hasFailed = true)
                thinking.stop()
                // The rendered error is shown inline as the failed message bubble (with a retry
                // icon in MessageComponents), so it's not also surfaced in the errorMessage banner.
                saveFailedPartialResponse(sessionId, renderedError)
            }
        }
    }

    /**
     * Cancels the current response. Stops the transport stream; SessionManager saves the partial
     * answer after draining its queue.
     */
    fun cancel() {
        currentJob?.cancel()
        currentJob = null
        val sessionId = state.currentSessionId.value
        state.isLoading = false
        thinking.stop()
        if (sessionId != null) {
            signalCompleted(sessionId, hasFailed = false)
            cancelSubscriptions()
            sessionManager.stopStream(sessionId)
        }
    }

    /** Stops the in-flight send and every thread subscription, without stopping the streams themselves. */
    fun stop() {
        currentJob?.cancel()
        currentJob = null
        cancelSubscriptions()
    }

    fun cancelSubscriptions() {
        activeSubscriptions.values.forEach { it.cancel() }
        activeSubscriptions.clear()
    }

    /**
     * Follows the active streaming thread of [sessionId] (if any): timeline, tool approval
     * requests and completion. Only chunks from this specific thread are applied.
     */
    fun subscribe(sessionId: String) {
        // Cancel any existing subscription for this sessionId to prevent duplicates
        activeSubscriptions.remove(sessionId)?.cancel()

        val activeThread = sessionManager.getActiveThread(sessionId) ?: return

        // Child scope so one cancel() tears down all collectors below. Parented off the
        // view model's job so cleanup() also cancels it as a safety net.
        val subscriptionJob = SupervisorJob(scope.coroutineContext[Job])
        val subscriptionScope = CoroutineScope(scope.coroutineContext + subscriptionJob)
        activeSubscriptions[sessionId] = subscriptionJob

        val hasEvents = activeThread.timeline.value.isNotEmpty()
        if (!hasEvents) {
            thinking.start(activeThread.startTimeMillis)
        } else {
            state.messages = ChatStreamingMessages.insert(state.messages, streamingMessage(activeThread.timeline.value), retryInsertPosition)
        }

        // Single collector for the unified, chronological timeline (tokens, tool calls,
        // thinking) — see SessionManager.StreamingThread.timeline.
        subscriptionScope.launch {
            var hasReceivedFirstEvent = hasEvents
            activeThread.timeline.collect { timeline ->
                if (state.currentSessionId.value == sessionId && timeline.isNotEmpty()) {
                    if (!hasReceivedFirstEvent) {
                        hasReceivedFirstEvent = true
                        thinking.stop()
                    }

                    state.activeTimeline = timeline
                    // Ensure a placeholder bubble exists so tool/thinking chips show before the first token.
                    ensurePlaceholderAiMessage()

                    val aiMessage = streamingMessage(timeline)
                    state.currentResponse = aiMessage.content
                    state.messages = ChatStreamingMessages.upsert(state.messages, aiMessage, retryInsertPosition)
                }
            }
        }

        subscriptionScope.launch {
            activeThread.pendingApproval.collect { request ->
                if (state.currentSessionId.value == sessionId) {
                    state.pendingToolApproval = request
                }
            }
        }

        subscriptionScope.launch {
            activeThread.isComplete.filter { it }.collect { onThreadCompleted(sessionId, activeThread) }
        }
    }

    private fun onThreadCompleted(sessionId: String, thread: SessionManager.StreamingThread) {
        val isActiveSession = state.currentSessionId.value == sessionId
        if (isActiveSession) {
            state.isLoading = false
            thinking.stop()
        }

        // Must fire regardless of which session is currently displayed — background
        // completions (e.g. after navigating away before the response finishes) still need to
        // unblock listeners like ChatSessionService's title-generation gate (see
        // runAsBackgroundProbe / ChatCompletionSignal). currentResponse only reflects the
        // currently viewed session, so compute the preview from this thread's own timeline.
        val previewText = tokenText(thread.timeline.value)
        EventBus.post(ChatCompletedEvent(sessionId = sessionId, preview = TextUtils.stripMarkdownForPreview(previewText)))
        ChatCompletionSignal.complete(sessionId)

        // The SessionManager already saved the reply and kept it on the thread — no DB query needed.
        val savedMessage = thread.savedMessage.value
        if (savedMessage == null) {
            log.warn("Saved message not available in StreamingThread for session $sessionId")
        }
        if (isActiveSession) {
            if (savedMessage != null) {
                // Replace the temporary message with the saved one (has ID, isFailed, timestamp)
                state.messages = ChatStreamingMessages.replaceWithSaved(state.messages, savedMessage.toDTO(), retryInsertPosition)
                log.debug(
                    "Updated AI message from StreamingThread - isFailed: {}, id: {}, position: {}",
                    savedMessage.isFailed,
                    savedMessage.id,
                    retryInsertPosition ?: "end",
                )

                // Keep this turn's full timeline (incl. thinking) visible for the rest of the
                // session, keyed by its stable message id — in-memory only (DB persists only
                // Tool/Token blocks via ChatMessageDTO.contentBlocks).
                val finalTimeline = thread.timeline.value
                if (finalTimeline.isNotEmpty()) {
                    state.completedTimelines = state.completedTimelines + (savedMessage.id to finalTimeline.grouped())
                }
            }
            retryInsertPosition = null
            // activeTimeline stays set — chips remain visible until the next message is sent.
            onTurnCompleted()
        }

        // Remove the thread now that savedMessage has been read (it's kept alive past coroutine
        // completion specifically for this) — must happen regardless of which session is active,
        // or a background thread/subscription leaks.
        sessionManager.removeThread(sessionId)

        // Clean up all collectors (timeline, pendingApproval, isComplete) for this session.
        activeSubscriptions.remove(sessionId)?.cancel()
    }

    /** Ensures a placeholder AI bubble (id=null) exists; adding one stops the thinking indicator. */
    private fun ensurePlaceholderAiMessage() {
        if (ChatStreamingMessages.hasPlaceholder(state.messages)) return
        thinking.stop()
        state.messages = ChatStreamingMessages.insert(state.messages, streamingMessage(emptyList()), retryInsertPosition)
    }

    /**
     * Persists the partial streamed AI response as a failed message after an error, appending
     * the rendered error text so the saved message shows why it failed. Replaces the temporary
     * streaming message with the saved one, giving it a real id so retry becomes available.
     */
    private suspend fun saveFailedPartialResponse(sessionId: String, renderedError: String) {
        val partial = state.currentResponse
        val failedMessage = withContext(Dispatchers.IO) {
            chatSessionService.saveAiResponse(
                sessionId = sessionId,
                response = if (partial.isBlank()) renderedError else "$partial\n\n$renderedError",
                isFailed = true,
            )
        }
        state.messages = ChatStreamingMessages.replaceTemporary(state.messages, failedMessage.toDTO())
    }

    /** Resets per-turn state and announces that [sessionId] is busy. */
    private fun beginTurn(sessionId: String) {
        currentJob?.cancel()
        currentJob = null
        state.errorMessage = null
        state.isLoading = true
        EventBus.post(ChatInProgressEvent(sessionId = sessionId))
        state.currentResponse = ""
    }

    private fun signalCompleted(sessionId: String, hasFailed: Boolean) {
        EventBus.post(ChatCompletedEvent(sessionId = sessionId, hasFailed = hasFailed))
        ChatCompletionSignal.complete(sessionId)
    }

    private fun trackDirectiveUse() {
        if (state.selectedDirective != null) {
            Analytics.track(AnalyticsEvent.DIRECTIVE_USED)
        }
    }

    private fun tokenText(timeline: List<TurnTimelineEntry>): String = timeline.filterIsInstance<TurnTimelineEntry.Token>().joinToString("") { it.text }

    private fun streamingMessage(timeline: List<TurnTimelineEntry>) = ChatMessageDTO(
        content = tokenText(timeline),
        isUser = false,
        id = null,
        timestamp = null,
    )
}
