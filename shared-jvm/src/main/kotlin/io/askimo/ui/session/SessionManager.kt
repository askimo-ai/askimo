/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import dev.langchain4j.data.message.Content
import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.chat.domain.ChatSession
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.FileAttachmentDTO
import io.askimo.core.chat.dto.ToolApprovalRequest
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.collapsedEffectiveTools
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.SessionCreatedEvent
import io.askimo.core.exception.ContextLengthException
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.intent.ToolConfig
import io.askimo.core.logging.logger
import io.askimo.core.mcp.McpInstanceService
import io.askimo.core.providers.ConfigurationErrorException
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProxyChatContext
import io.askimo.core.providers.isContextLengthError
import io.askimo.core.providers.sendStreamingMessageWithCallback
import io.askimo.core.vision.ImageProcessor
import io.askimo.ui.chat.ChatViewModel
import io.askimo.ui.chat.CreationMode
import io.askimo.ui.common.OrderedEventQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock

/**
 * Manages ChatViewModel instances and streaming infrastructure together:
 * 1. ChatViewModel lifecycle (caching up to `maxCachedViewModels`)
 * 2. Streaming thread management (one thread per active session)
 * 3. Session state coordination
 *
 * Each session has its own isolated ChatViewModel and at most one active streaming thread.
 * Inactive ViewModels are cleaned up automatically once the cache limit is reached.
 *
 * A ViewModel is "safe to remove" when it's not the active session and has no active stream.
 */
class SessionManager(
    private val chatSessionService: ChatSessionService,
    private val scope: CoroutineScope,
    private val chatDirectiveService: ChatDirectiveService,
    private val mcpInstanceService: McpInstanceService? = null,
) {
    private val log = logger<SessionManager>()

    companion object {
        private const val MAX_CONCURRENT_STREAMS = 20 // Match maxCachedViewModels
    }

    // Cache of ChatViewModel instances by session ID
    private val chatViewModels = mutableMapOf<String, ChatViewModel>()

    // Track sessions that have been created in database (to avoid redundant checks)
    private val createdSessions = mutableSetOf<String>()

    // Streaming infrastructure: sessionId -> StreamingThread
    private val activeThreads = ConcurrentHashMap<String, StreamingThread>()

    // Coroutine scope for managing streaming jobs
    private val streamingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Match the streaming capacity with ViewModel capacity
    private val maxCachedViewModels = MAX_CONCURRENT_STREAMS

    var activeSessionId by mutableStateOf<String?>(null)
        private set

    /**
     * True when the user started a "New Chat" while a session was active. The active
     * ViewModel is cleared (currentSessionId = null) but activeSessionId still points at
     * the old session so chatViewModel stays non-null and the input field stays visible.
     * When the first message fires a SessionCreatedEvent, this flag causes the new session
     * to be adopted as active, updating the sidebar selection.
     */
    private var isPendingNewChat = false

    init {
        Runtime.getRuntime().addShutdownHook(
            Thread {
                shutdown()
            },
        )
        subscribeToSessionEvents()
    }

    /**
     * Subscribe to internal events to keep activeSessionId in sync.
     */
    private fun subscribeToSessionEvents() {
        scope.launch {
            EventBus.internalEvents
                .filterIsInstance<SessionCreatedEvent>()
                .collect { event ->
                    if ((activeSessionId == null || isPendingNewChat) && event.projectId == null) {
                        log.debug("New session created: ${event.sessionId}, setting as active")
                        setActiveSession(event.sessionId)
                    }
                }
        }
    }

    /**
     * A single streaming thread for one question-answer pair; closes automatically on
     * completion or failure.
     *
     * [timeline] is the single source of truth for everything the model's stream reported —
     * text tokens, tool calls (running → done), and thinking chunks — in true chronological
     * order (mirrors [io.askimo.core.chat.dto.TurnTimelineEntry]'s use in agentic runs). This
     * lets the UI render true interleaving (text → tool call → more text) instead of
     * bucketing into fixed thinking/tools/text sections.
     */
    data class StreamingThread(
        val threadId: String,
        val sessionId: String,
        var job: Job,
        private val mutableTimeline: MutableStateFlow<List<TurnTimelineEntry>>,
        private val mutableIsComplete: MutableStateFlow<Boolean>,
        private val mutableHasFailed: MutableStateFlow<Boolean>,
        private val mutableSavedMessage: MutableStateFlow<ChatMessage?> = MutableStateFlow(null),
        private val mutablePendingApproval: MutableStateFlow<ToolApprovalRequest?> = MutableStateFlow(null),
        // Wall-clock time the thread started "thinking" (before the first chunk arrives).
        // Lets a re-subscribing ViewModel (after switching away and back) compute the
        // correct elapsed time instead of resetting the on-screen timer to 0.
        val startTimeMillis: Long = System.currentTimeMillis(),
    ) {
        val timeline: StateFlow<List<TurnTimelineEntry>> = mutableTimeline.asStateFlow()
        val isComplete: StateFlow<Boolean> = mutableIsComplete.asStateFlow()
        val savedMessage: StateFlow<ChatMessage?> = mutableSavedMessage.asStateFlow()
        val pendingApproval: StateFlow<ToolApprovalRequest?> = mutablePendingApproval.asStateFlow()

        /** Sets the pending approval request, surfacing Approve/Deny buttons in the UI. */
        fun requestApproval(request: ToolApprovalRequest) {
            mutablePendingApproval.value = request
        }

        /** Clears the pending approval request after the user has responded. */
        fun clearApproval() {
            mutablePendingApproval.value = null
        }

        private val mutex = Mutex()

        // Serializes onToken/onThinkingToken/onToolStarted/onToolFinished so they apply in
        // true arrival order — see OrderedEventQueue's KDoc for the out-of-order-text bug this
        // prevents. `mutex` above still guards each individual read-modify-write, but ordering
        // itself is guaranteed by this single-consumer queue, not by the mutex.
        private val eventQueue = OrderedEventQueue()

        /** Enqueues [action] to run on the single timeline-processing coroutine, preserving the caller's call order. Call synchronously from the callback that observed the event. */
        fun enqueue(action: suspend () -> Unit) {
            eventQueue.enqueue(action)
        }

        /** Starts the single consumer draining this thread's event queue in FIFO order. */
        fun startEventProcessing(scope: CoroutineScope): Job = eventQueue.startProcessing(scope)

        /** Signals no more events will be enqueued; callers must still join [startEventProcessing]'s Job to await full drain. */
        fun closeEventQueue() {
            eventQueue.close()
        }

        /** Appends a response-text chunk as a Token entry, at its true chronological position. */
        suspend fun appendChunk(chunk: String) {
            mutex.withLock {
                mutableTimeline.value += TurnTimelineEntry.Token(chunk)
            }
        }

        suspend fun appendThinkingChunk(chunk: String) {
            mutex.withLock {
                mutableTimeline.value += TurnTimelineEntry.Thinking(chunk)
            }
        }

        suspend fun markComplete() {
            mutex.withLock {
                mutableIsComplete.value = true
            }
        }

        suspend fun markFailed() {
            mutex.withLock {
                mutableHasFailed.value = true
            }
        }

        suspend fun setSavedMessage(message: ChatMessage) {
            mutex.withLock {
                mutableSavedMessage.value = message
            }
        }

        /** Appends a RUNNING tool entry at its true chronological position. Deduplicates: no-op if already tracked as RUNNING under [id]. */
        suspend fun markToolRunning(id: String, toolName: String, arguments: String?) {
            mutex.withLock {
                val isAlreadyRunning = mutableTimeline.value.any { entry ->
                    entry is TurnTimelineEntry.Tool &&
                        entry.toolCall.requestId == id &&
                        entry.toolCall.status == ToolCallStatus.RUNNING
                }
                if (!isAlreadyRunning) {
                    mutableTimeline.value += TurnTimelineEntry.Tool(
                        // Full, untruncated arguments — only the persisted copy is capped
                        // (see truncatedForStorage()).
                        ToolCallInfo(toolName = toolName, status = ToolCallStatus.RUNNING, arguments = arguments, requestId = id),
                    )
                }
            }
        }

        /** Flips the matching RUNNING tool entry to DONE in-place, preserving its original chronological position. */
        suspend fun markToolDone(id: String, toolName: String, arguments: String?, result: String?, hasFailed: Boolean) {
            mutex.withLock {
                val list = mutableTimeline.value
                // Matched on the request id — the model's unique id for this specific
                // invocation — rather than (toolName, arguments), which collides when the
                // model calls the same tool twice with identical arguments in one parallel batch.
                val idx = list.indexOfLast { entry ->
                    entry is TurnTimelineEntry.Tool &&
                        entry.toolCall.requestId == id &&
                        entry.toolCall.status == ToolCallStatus.RUNNING
                }
                // Preserve the RUNNING entry's original start time (instead of "now") so a
                // future "took Ns" label stays possible even after the live timer stops.
                val startedAtMillis = (list.getOrNull(idx) as? TurnTimelineEntry.Tool)?.run { toolCall.startedAtMillis }
                    ?: System.currentTimeMillis()
                val updated = TurnTimelineEntry.Tool(
                    // Full, untruncated arguments/result — see markToolRunning() above.
                    ToolCallInfo(
                        toolName = toolName,
                        status = ToolCallStatus.DONE,
                        arguments = arguments,
                        result = result,
                        hasFailed = hasFailed,
                        startedAtMillis = startedAtMillis,
                        requestId = id,
                    ),
                )
                mutableTimeline.value = if (idx >= 0) {
                    list.toMutableList().also { it[idx] = updated }
                } else {
                    list + updated
                }
            }
        }

        fun getCurrentContent(): String = mutableTimeline.value.filterIsInstance<TurnTimelineEntry.Token>().joinToString("") { it.text }
    }

    /**
     * Send a message and start streaming the AI response.
     * @return threadId if streaming started successfully, null if session already has active stream or max streams reached
     */
    fun sendMessage(
        projectId: String?,
        mode: CreationMode,
        sessionId: String,
        userMessage: ChatMessageDTO,
        willSaveUserMessage: Boolean,
        enabledServerIds: Set<String> = emptySet(),
        directiveId: String? = null,
        activeResourceCollectionIds: List<String> = emptyList(),
    ): String? {
        // Create session lazily on first message (only once per session)
        if (!createdSessions.contains(sessionId)) {
            runBlocking {
                withContext(Dispatchers.IO) {
                    chatSessionService.createSession(
                        ChatSession(
                            id = sessionId,
                            title = userMessage.content,
                            createdAt = Clock.System.now(),
                            updatedAt = Clock.System.now(),
                        ),
                    )
                    createdSessions.add(sessionId)
                    log.debug("Created new session: $sessionId")

                    // Persist the selected directive (if any) to the newly created session
                    if (directiveId != null) {
                        chatSessionService.updateSessionDirective(sessionId, directiveId)
                        log.debug("Applied directive $directiveId to new session $sessionId")
                    }

                    // Persist the chip-selected resource collections, if any. Display/
                    // persistence only — not yet consumed by RAG.
                    if (activeResourceCollectionIds.isNotEmpty()) {
                        chatSessionService.updateSessionActiveResourceCollections(sessionId, activeResourceCollectionIds)
                        log.debug("Applied active resource collections {} to new session {}", activeResourceCollectionIds, sessionId)
                    }

                    // Persist the tools-popup-enabled MCP servers carried over from the
                    // composer that created this session, if any.
                    if (enabledServerIds.isNotEmpty()) {
                        chatSessionService.updateSessionEnabledMcpServers(sessionId, enabledServerIds.toList())
                        log.debug("Applied enabled MCP servers {} to new session {}", enabledServerIds, sessionId)
                    }
                }
            }
        }

        // Soft cap — approximate, not atomic with the reservation below.
        if (activeThreads.size >= MAX_CONCURRENT_STREAMS) {
            log.warn("Max concurrent streams ($MAX_CONCURRENT_STREAMS) reached")
            return null
        }

        val threadId = "${sessionId}_${System.currentTimeMillis()}"
        val thread = StreamingThread(
            threadId = threadId,
            sessionId = sessionId,
            job = Job(), // placeholder, replaced below before reservation
            mutableTimeline = MutableStateFlow(emptyList()),
            mutableIsComplete = MutableStateFlow(false),
            mutableHasFailed = MutableStateFlow(false),
        )

        // Assigned after reservation succeeds — the LAZY coroutine below only reads this once started.
        lateinit var promptWithContext: List<Content>

        // LAZY: gives a real, stable, cancellable Job before the coroutine body runs — without
        // passing an external Job into launch()'s context, which breaks structured concurrency.
        thread.job = streamingScope.launch(start = CoroutineStart.LAZY) {
            // Single consumer applying timeline-mutating events in enqueue order (see
            // OrderedEventQueue's KDoc). Must be closed + joined before any thread.timeline
            // read below so persistence never misses or misorders an in-flight update.
            val eventProcessingJob = thread.startEventProcessing(streamingScope)
            var assistantMessageId = ""
            // Set once the success or failure path below has taken over persisting the response;
            // still false in `finally` means the stream was cancelled mid-flight.
            var isSettled = false
            try {
                if (mode is CreationMode.Chat) {
                    var capturedInputTokens: Int? = null
                    var capturedOutputTokens: Int? = null
                    var capturedTotalTokens: Int? = null
                    var capturedDurationMs: Long? = null

                    // Fetch resolved tools for the approval guardrail, only when MCP
                    // servers are enabled and the service is available.
                    val resolvedTools: List<ToolConfig> = if (enabledServerIds.isNotEmpty() && mcpInstanceService != null) {
                        mcpInstanceService.getGlobalTools().getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }

                    // Pre-generate the assistant message ID and set the ProxyChatContext
                    // ThreadLocal so the correlating HTTP client can inject tracking headers
                    // into the outgoing proxy request. Safe here because
                    // sendStreamingMessageWithCallback blocks this thread until the stream
                    // completes.
                    val isMessageCorrelationNeeded = AppContext.getInstance().getActiveProvider() == ModelProvider.ASKIMO_PRO
                    assistantMessageId = if (isMessageCorrelationNeeded) UUID.randomUUID().toString() else ""
                    if (isMessageCorrelationNeeded) {
                        ProxyChatContext.set(
                            ProxyChatContext.Context(
                                sessionId = sessionId,
                                userMessageId = requireNotNull(userMessage.id) { "A user message must have an id to be correlated" },
                                assistantMessageId = assistantMessageId,
                                collectionIds = chatSessionService.getActiveServerManagedCollectionIds(sessionId),
                            ),
                        )
                    }

                    val fullResponse = try {
                        val sessionContext = chatSessionService.getOrCreateContextForSession(sessionId)
                        sessionContext.chatClient
                            .sendStreamingMessageWithCallback(
                                isCancelled = { !thread.job.isActive },
                                projectId = projectId,
                                userContents = promptWithContext,
                                enabledServerIds = enabledServerIds,
                                onToken = { token ->
                                    thread.enqueue { thread.appendChunk(token) }
                                },
                                onFollowUpSuggestion = { suggestion ->
                                    log.debug("Follow-up suggestion for session $sessionId: ${suggestion.question}")
                                },
                                onTokenUsage = { input, output, total, durationMs ->
                                    capturedInputTokens = input
                                    capturedOutputTokens = output
                                    capturedTotalTokens = total
                                    capturedDurationMs = durationMs
                                    log.debug("Token usage for session $sessionId: input=$input, output=$output, total=$total, duration=${durationMs}ms")
                                },
                                onToolStarted = { id, toolName, arguments ->
                                    thread.enqueue { thread.markToolRunning(id, toolName, arguments) }
                                },
                                onToolFinished = { id, toolName, arguments, result, hasFailed ->
                                    thread.enqueue { thread.markToolDone(id, toolName, arguments, result, hasFailed) }
                                },
                                onThinkingToken = { token ->
                                    thread.enqueue { thread.appendThinkingChunk(token) }
                                },
                                resolvedTools = resolvedTools,
                                onToolApprovalRequired = { toolName, arguments, approve, deny ->
                                    thread.enqueue {
                                        val argBlock = if (!arguments.isNullOrBlank()) {
                                            ":\n```json\n$arguments\n```"
                                        } else {
                                            "."
                                        }
                                        thread.appendChunk(
                                            LocalizationManager.getString("chat.tool.approval.required", toolName, argBlock),
                                        )
                                        thread.requestApproval(
                                            ToolApprovalRequest(
                                                toolName = toolName,
                                                arguments = arguments,
                                                approve = {
                                                    thread.enqueue { thread.clearApproval() }
                                                    approve()
                                                },
                                                deny = {
                                                    thread.enqueue { thread.clearApproval() }
                                                    deny()
                                                },
                                            ),
                                        )
                                    }
                                },
                                onToolApprovalTimedOut = {
                                    thread.enqueue { thread.clearApproval() }
                                },
                                // Awaitable companion to onToolFinished: used only on approval
                                // timeout/denial so markToolDone() applies before the exception
                                // propagates — otherwise the tool could be persisted as RUNNING.
                                onToolFinishedAwaitable = { id, toolName, arguments, result, hasFailed ->
                                    CompletableFuture<Unit>().apply {
                                        thread.enqueue {
                                            try {
                                                thread.markToolDone(id, toolName, arguments, result, hasFailed)
                                            } finally {
                                                complete(Unit)
                                            }
                                        }
                                    }
                                },
                                chatMemory = sessionContext.memory,
                            )
                    } finally {
                        // Always clear the ThreadLocal — prevents leaking context into
                        // subsequent pooled-thread requests.
                        if (isMessageCorrelationNeeded) ProxyChatContext.clear()
                    }

                    // Close the queue then join its consumer — guarantees every in-flight
                    // timeline update has actually applied before reading it below (not just
                    // that it was enqueued).
                    thread.closeEventQueue()
                    eventProcessingJob.join()

                    val savedMessage = chatSessionService.saveAiResponse(
                        sessionId = sessionId,
                        response = fullResponse,
                        // Pre-generated ID so the server and local DB agree on the same
                        // message identity, letting saveAiResponse mark it synced.
                        messageId = assistantMessageId,
                        inputTokens = capturedInputTokens,
                        outputTokens = capturedOutputTokens,
                        totalTokens = capturedTotalTokens,
                        durationMs = capturedDurationMs,
                        contentBlocks = thread.timeline.value.collapsedEffectiveTools()
                            .filter { it is TurnTimelineEntry.Tool || it is TurnTimelineEntry.Token },
                    )
                    thread.setSavedMessage(savedMessage)
                    log.debug("Streaming thread $threadId completed successfully. Saved response to session $sessionId.")
                } else {
                    // Handle other creation modes (e.g. image generation)
                    val imageModel = AppContext.getInstance().createImageModel()
                    val generateImage = imageModel.generate(userMessage.content).content()

                    // MIME type from the AI response, for logging only
                    val aiMimeType = generateImage.mimeType()

                    // Convert to markdown with base64 for preview — we always use image/png
                    // since all images are converted to PNG.
                    val imageMarkdown = if (generateImage.url().path.isNotEmpty()) {
                        val base64Data = generateImage.base64Data()
                        val sourceUrl = generateImage.url().toString()
                        val sourceLink = "[Source]($sourceUrl)"

                        if (!base64Data.isNullOrEmpty()) {
                            "![Generated Image](data:image/png;base64,$base64Data)\n\n$sourceLink"
                        } else {
                            val downloadedBase64 = withContext(Dispatchers.IO) {
                                ImageProcessor.downloadAndProcessImageAsBase64(sourceUrl, aiMimeType)
                            }
                            if (downloadedBase64 != null) {
                                "![Generated Image](data:image/png;base64,$downloadedBase64)\n\n$sourceLink"
                            } else {
                                // Fallback to URL if download fails
                                "![Generated Image]($sourceUrl)"
                            }
                        }
                    } else {
                        val base64Data = generateImage.base64Data()
                        if (!base64Data.isNullOrEmpty()) {
                            "![Generated Image](data:image/png;base64,$base64Data)"
                        } else {
                            "Error: No image data available"
                        }
                    }

                    val savedMessage = chatSessionService.saveAiResponse(sessionId, imageMarkdown)
                    thread.setSavedMessage(savedMessage)
                }
                thread.markComplete()
                isSettled = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConfigurationErrorException) {
                isSettled = true
                settleFailedStream(thread, eventProcessingJob, e) { e.displayMessage }
            } catch (e: Exception) {
                isSettled = true
                settleFailedStream(thread, eventProcessingJob, e) { partialResponse ->
                    val throwable = if (e.isContextLengthError()) ContextLengthException(cause = e) else e
                    ExceptionHandler.handleWithPartialContent(
                        throwable = throwable,
                        partialContent = partialResponse,
                        contextId = sessionId,
                    )
                }
            } finally {
                // Safety net: idempotent (close/join on an already-closed queue/completed job
                // are no-ops), so this drains any branch above that doesn't explicitly do so
                // (e.g. image generation) without double-draining paths that already did for
                // read-ordering. NonCancellable: `thread.job` may already be cancelling (see
                // the cancel() call sites), where a plain suspend call would throw instead of
                // awaiting the drain.
                withContext(NonCancellable) {
                    thread.closeEventQueue()
                    eventProcessingJob.join()

                    // Cancelled mid-stream: persist whatever streamed so far (not reported as a
                    // failure) and mark complete so ChatViewModel's completion monitoring fires.
                    if (!isSettled) {
                        val partialResponse = thread.getCurrentContent()
                        if (partialResponse.isNotEmpty()) {
                            val savedMessage = chatSessionService.saveAiResponse(
                                sessionId = sessionId,
                                response = partialResponse,
                                messageId = assistantMessageId,
                                contentBlocks = thread.timeline.value.collapsedEffectiveTools()
                                    .filter { it is TurnTimelineEntry.Tool || it is TurnTimelineEntry.Token },
                            )
                            thread.setSavedMessage(savedMessage)
                        }
                        thread.markComplete()
                    }
                }

                // Do NOT remove from activeThreads here — ChatViewModel.subscribeToThread()
                // reads this thread to get savedMessage and replace the temp UI message with
                // the persisted one (real ID, isFailed flag). If a fast failure removed the
                // thread first, the temp message would be stuck with id=null and retry would
                // silently do nothing. The thread is removed by ChatViewModel once its
                // completion handler fires.
                log.debug("Thread $threadId completed. Active streams: ${activeThreads.size}")
            }
        }

        // Atomically reserve this session's slot: reject if a stream is already active,
        // otherwise overwrite a stale/completed entry with `thread`. Keeps the check-then-insert
        // from being a TOCTOU race where two concurrent sendMessage() calls both succeed.
        var isReserved = true
        activeThreads.compute(sessionId) { _, existing ->
            if (existing != null && !existing.isComplete.value) {
                isReserved = false
                existing
            } else {
                thread
            }
        }
        if (!isReserved) {
            log.warn("Session $sessionId already has an active stream")
            thread.job.cancel()
            return null
        }
        log.debug("Streaming thread $threadId for session $sessionId reserved. Active streams: ${activeThreads.size}")

        // Release the reservation if setup fails, so a retry isn't blocked by a dead thread.
        try {
            promptWithContext = chatSessionService.prepareContextAndGetPromptForChat(sessionId, userMessage, willSaveUserMessage)
        } catch (e: Exception) {
            activeThreads.remove(sessionId, thread)
            thread.job.cancel()
            throw e
        }
        log.debug("Saved prompt for session $sessionId, starting streaming")

        // Starts the coroutine only now — cancelling it earlier (e.g. via a racing stopStream())
        // would have made this a no-op instead.
        thread.job.start()

        return threadId
    }

    /**
     * Settles a stream that failed with [error]: drains in-flight timeline updates, persists the
     * failure message built by [failedResponseFor] from the content streamed so far, and marks
     * [thread] complete.
     */
    private suspend fun settleFailedStream(
        thread: StreamingThread,
        eventProcessingJob: Job,
        error: Exception,
        failedResponseFor: (partialResponse: String) -> String,
    ) {
        val sessionId = thread.sessionId
        log.error("Error while sending message to chat session $sessionId", error)
        thread.markFailed()

        // Same reason as the success path — updates may still be in flight.
        thread.closeEventQueue()
        eventProcessingJob.join()

        val partialResponse = thread.getCurrentContent()
        val failedResponse = failedResponseFor(partialResponse)

        val savedMessage = chatSessionService.saveAiResponse(
            sessionId,
            failedResponse,
            isFailed = true,
            contentBlocks = thread.timeline.value.collapsedEffectiveTools()
                .filter { it is TurnTimelineEntry.Tool || it is TurnTimelineEntry.Token },
        )
        thread.setSavedMessage(savedMessage)

        if (failedResponse != partialResponse && failedResponse.length > partialResponse.length) {
            val remainingContent = failedResponse.substring(partialResponse.length)
            if (remainingContent.isNotEmpty()) {
                thread.appendChunk(remainingContent)
            }
        }

        // Mark as complete so ChatViewModel's completion monitoring triggers and
        // replaces the temporary message with the saved one from the database.
        thread.markComplete()
    }

    /**
     * Get an active streaming thread for a session.
     */
    fun getActiveThread(sessionId: String): StreamingThread? = activeThreads[sessionId]

    fun removeThread(sessionId: String) {
        activeThreads.remove(sessionId)
        log.debug("Thread removed for session $sessionId. Active streams: ${activeThreads.size}")
    }

    /**
     * Stop an active stream for a session.
     */
    fun stopStream(sessionId: String) {
        val thread = activeThreads[sessionId]
        if (thread != null) {
            log.info("Stopping stream for session $sessionId (thread ${thread.threadId})")
            thread.job.cancel()
            activeThreads.remove(sessionId)
        } else {
            log.warn("No active stream found for session $sessionId")
        }
    }

    /**
     * Get or create a ChatViewModel for a session.
     * Automatically cleans up inactive ViewModels when the cache limit is reached.
     *
     * @param sessionId The session ID
     * @return The ChatViewModel for this session
     */
    fun getOrCreateChatViewModel(sessionId: String): ChatViewModel {
        chatViewModels[sessionId]?.let { return it }

        // Check if we need to clean up before creating new one
        if (chatViewModels.size >= maxCachedViewModels) {
            cleanupInactiveViewModels()
        }

        val viewModel = ChatViewModel(
            sessionManager = this,
            scope = scope,
            chatSessionService = chatSessionService,
            chatDirectiveService = chatDirectiveService,
        )

        chatViewModels[sessionId] = viewModel
        log.debug("Created new ChatViewModel for session: $sessionId (total cached: ${chatViewModels.size})")
        return viewModel
    }

    /**
     * Switch to an existing session.
     * No cancellation needed - each ViewModel manages its own state independently.
     *
     * @param sessionId The session ID to switch to (must already exist in database)
     */
    fun switchToSession(sessionId: String) {
        activeSessionId = sessionId
        createdSessions.add(sessionId)
        val viewModel = getOrCreateChatViewModel(sessionId)
        viewModel.resumeSession(sessionId)
    }

    /**
     * Create and switch to a new session.
     * The session will be created in database lazily when the first message is sent.
     *
     * @param sessionId The new session ID to create
     */
    fun createNewSession(sessionId: String) {
        activeSessionId = sessionId
        // Don't create in DB yet - will be created lazily on first message
        val viewModel = getOrCreateChatViewModel(sessionId)
        viewModel.bindNewSession(
            sessionId = sessionId,
            title = "",
            project = null,
            defaultDirectiveId = null,
        )
    }

    /**
     * Clear the active session (for "New Chat" state).
     * Sets activeSessionId to null to indicate no active session.
     */
    fun clearActiveSession() {
        activeSessionId = null
    }

    /**
     * Set the active session ID without triggering any side effects.
     * Used when a new session is created by sending a message in "New Chat" state.
     */
    fun setActiveSession(sessionId: String) {
        val wasPendingNewChat = isPendingNewChat
        isPendingNewChat = false

        // When transitioning from a "pending new chat" state, the ViewModel that sent the
        // first message is still stored under the *old* activeSessionId key. Move it to the
        // new sessionId so getOrCreateChatViewModel(sessionId) returns the already-streaming
        // instance instead of creating a fresh empty one (which would show an empty
        // conversation while the response streams in the background).
        val currentActiveId = activeSessionId
        if (wasPendingNewChat && currentActiveId != null && currentActiveId != sessionId) {
            chatViewModels.remove(currentActiveId)?.let { existingViewModel ->
                chatViewModels[sessionId] = existingViewModel
            }
        }

        activeSessionId = sessionId
        createdSessions.add(sessionId)
    }

    /**
     * Create a new session associated with a project and send the first message.
     * This is used when starting a chat from ProjectView.
     *
     * @param project The project the session belongs to (already loaded by the caller;
     *   passed directly instead of being reloaded from the DB to avoid a race — see
     *   [ChatViewModel.bindNewSession])
     * @param projectId The project ID to associate with the session
     * @param mode The creation mode (Chat, Image, etc.) used to send the first message
     * @param message The first message to send
     * @param attachments The file attachments to include with the message
     * @param enabledServerIds MCP server IDs enabled for the new session
     * @param directiveId Directive to apply to the session; when null, the project's default directive is resolved
     * @param useWebSearch Whether to enable web search for the session before sending the first message
     * @param activeResourceCollectionIds Resource collections initially active for the new session
     * @param onComplete Callback when the session is ready (for navigation)
     */
    fun createProjectSessionAndSendMessage(
        project: Project?,
        projectId: String?,
        mode: CreationMode,
        message: String,
        attachments: List<FileAttachmentDTO> = emptyList(),
        enabledServerIds: Set<String> = emptySet(),
        directiveId: String? = null,
        useWebSearch: Boolean = false,
        activeResourceCollectionIds: List<String> = emptyList(),
        onComplete: () -> Unit,
    ) {
        scope.launch {
            try {
                val resolvedDirectiveId = directiveId ?: withContext(Dispatchers.IO) {
                    chatDirectiveService.resolveDefaultDirectiveId(project)
                }

                // Create a new session for the project. This is blocking DB I/O — run it
                // explicitly off the UI thread regardless of `scope`'s dispatcher.
                val newSession = withContext(Dispatchers.IO) {
                    chatSessionService.createSession(
                        ChatSession(
                            id = "",
                            title = message,
                            directiveId = resolvedDirectiveId,
                            projectId = projectId,
                            activeResourceCollectionIds = activeResourceCollectionIds,
                            enabledMcpServerIds = enabledServerIds.toList(),
                        ),
                    )
                }

                val viewModel = getOrCreateChatViewModel(newSession.id)
                createdSessions.add(newSession.id)
                Snapshot.withMutableSnapshot {
                    // bindNewSession (not switchToSession/resumeSession) avoids an async DB
                    // reload racing sendMessage()'s in-memory mutation below.
                    activeSessionId = newSession.id
                    viewModel.bindNewSession(
                        sessionId = newSession.id,
                        title = message,
                        project = project,
                        defaultDirectiveId = resolvedDirectiveId,
                        initialActiveResourceCollectionIds = activeResourceCollectionIds,
                        initialEnabledMcpServerIds = enabledServerIds,
                    )
                }
                onComplete()

                // Apply web search flag before sendMessage so the retriever is built correctly
                if (useWebSearch) {
                    withContext(Dispatchers.IO) {
                        chatSessionService.setWebSearchForSession(newSession.id, true)
                    }
                }

                viewModel.sendMessage(projectId, mode, message, attachments, enabledServerIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Failed to create project session and send message", e)
            }
        }
    }

    /**
     * Clean up inactive ViewModels that are safe to remove.
     * Priority order:
     * 1. Remove inactive ViewModels (not active, not streaming)
     * 2. If all are active or streaming, remove the oldest non-active ViewModel
     */
    private fun cleanupInactiveViewModels() {
        val inactiveViewModels = chatViewModels.filter { (sessionId, _) ->
            sessionId != activeSessionId && !activeThreads.containsKey(sessionId)
        }

        if (inactiveViewModels.isEmpty()) {
            // All ViewModels are either active or streaming
            // Remove the oldest one (first in map, excluding active session)
            val oldestSession = chatViewModels.keys
                .firstOrNull { it != activeSessionId }

            if (oldestSession != null) {
                chatViewModels[oldestSession]?.cleanup()
                chatViewModels.remove(oldestSession)
                log.warn("Removed oldest ViewModel (at capacity): $oldestSession")
            }
        } else {
            // Remove one inactive ViewModel (first one found)
            val (sessionId, viewModel) = inactiveViewModels.entries.first()
            viewModel.cleanup()
            chatViewModels.remove(sessionId)
            log.debug("Removed inactive ViewModel: $sessionId (total cached: ${chatViewModels.size})")
        }
    }

    /**
     * Shutdown hook to cancel all active threads when the application closes.
     */
    private fun shutdown() {
        log.info("Shutting down SessionManager. Cancelling ${activeThreads.size} active streams.")
        activeThreads.values.forEach { it.job.cancel() }
        activeThreads.clear()
        chatViewModels.values.forEach { it.cleanup() }
        chatViewModels.clear()
    }

    /**
     * Explicitly close a session and clean up its ViewModel.
     * This should be called when the user deletes a session.
     *
     * @param sessionId The session ID to close
     */
    fun closeSession(sessionId: String) {
        // 1. Stop any active streaming thread first
        stopStream(sessionId)

        // 2. Clean up the ViewModel
        chatViewModels[sessionId]?.cleanup()
        chatViewModels.remove(sessionId)

        // 3. Remove from created sessions tracking
        createdSessions.remove(sessionId)

        log.info("Closed session: $sessionId (total cached: ${chatViewModels.size})")

        // 4. If closing the active session, clear the active session ID
        if (activeSessionId == sessionId) {
            activeSessionId = null
        }
    }

    /**
     * Mark that the user has initiated a "New Chat" while an existing session was active.
     * The next SessionCreatedEvent (triggered when the first message is sent) will update
     * activeSessionId to the new session so the sidebar highlights it correctly.
     */
    fun markNewChatPending() {
        isPendingNewChat = true
    }
}
