/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.Content
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.memory.ChatMemory
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.request.ChatRequest
import dev.langchain4j.model.chat.request.ResponseFormat
import dev.langchain4j.model.chat.request.ResponseFormatType
import dev.langchain4j.model.chat.request.json.JsonArraySchema
import dev.langchain4j.model.chat.request.json.JsonObjectSchema
import dev.langchain4j.model.chat.request.json.JsonSchema
import dev.langchain4j.model.chat.request.json.JsonStringSchema
import dev.langchain4j.model.chat.response.ChatResponse
import dev.langchain4j.model.chat.response.StreamingHandle
import dev.langchain4j.model.output.TokenUsage
import dev.langchain4j.service.tool.ToolExecution
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.context.ChatContext
import io.askimo.core.exception.AskimoException
import io.askimo.core.exception.AttachmentException
import io.askimo.core.exception.AuthenticationException
import io.askimo.core.exception.ContextLengthException
import io.askimo.core.exception.EmbeddingModelNotConfiguredException
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.exception.ExceptionMapper
import io.askimo.core.exception.InsufficientCreditsException
import io.askimo.core.exception.InvalidRequestException
import io.askimo.core.exception.LocalServerException
import io.askimo.core.exception.MalformedToolCallException
import io.askimo.core.exception.MaxToolCallingRoundTripsExceededException
import io.askimo.core.exception.ModelNotFoundChatException
import io.askimo.core.exception.MultimodalNotSupportedException
import io.askimo.core.exception.NetworkException
import io.askimo.core.exception.ProviderNotConfiguredException
import io.askimo.core.exception.RateLimitException
import io.askimo.core.exception.RemoteServerException
import io.askimo.core.exception.RetryPolicy
import io.askimo.core.exception.SystemException
import io.askimo.core.exception.TimeoutException
import io.askimo.core.exception.ToolExecutionException
import io.askimo.core.exception.UnsupportedSamplingException
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.intent.DetectAiResponseIntentCommand
import io.askimo.core.intent.FollowUpSuggestion
import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolRegistry
import io.askimo.core.intent.defaultApprovalPolicy
import io.askimo.core.intent.requiresApproval
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.logging.logger
import io.askimo.core.memory.SessionConversationSummary
import io.askimo.core.memory.UserMemorySummary
import io.askimo.core.util.JsonUtils.json
import io.askimo.core.util.RetryPresets
import io.askimo.core.util.RetryUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private val log = currentFileLogger()

/**
 * Checks whether any message in this exception's cause chain contains [needle]
 * (case-insensitive). Unlike a single `e.message` / `e.cause?.message` check, this
 * walks arbitrarily deep — needed because HTTP clients commonly wrap the originating
 * exception several levels deep (e.g. CompletionException -> RuntimeException -> IOException).
 */
private fun Throwable.causeChainContains(needle: String): Boolean {
    var current: Throwable? = this
    val seen = mutableSetOf<Throwable>()
    while (current != null && seen.add(current)) {
        if (current.message?.contains(needle, ignoreCase = true) == true) return true
        current = current.cause
    }
    return false
}

/**
 * Result of classifying a streaming error.
 * @see classifyStreamingError
 */
internal sealed interface StreamingErrorResult {
    /**
     * Retry silently — no message shown to the user.
     *
     * @property exception The classified error, so the call site can apply the correct
     * side effect (shrink context cache, disable sampling, etc.) without re-deriving
     * the classification itself via a second round of string-matching.
     */
    data class Retryable(val exception: AskimoException) : StreamingErrorResult

    /** Stop retrying — show [message] in the chat and mark the response as failed. */
    data class Terminal(val message: String) : StreamingErrorResult
}

/**
 * Notifies tool completion on the approval-timeout/denial paths, awaiting it when possible
 * before the caller propagates its exception.
 *
 * Prefers [onToolFinishedAwaitable] when non-null, awaiting its [CompletableFuture] (bounded by
 * [timeoutMs]) so e.g. `SessionManager.markToolDone` applies before a later `catch` block reads
 * stale (still-RUNNING) state. Falls back to firing [onToolFinished] without waiting — preserving
 * its original behavior for callers that don't supply the awaitable variant.
 *
 * @param onToolFinished Legacy, non-awaitable callback — invoked without waiting if [onToolFinishedAwaitable] is null.
 * @param onToolFinishedAwaitable Optional awaitable variant — when present, takes precedence and is awaited.
 * @param id [ToolExecutionRequest.id] of the invocation this update belongs to
 * @param toolName Name of the tool
 * @param arguments Tool arguments
 * @param result Tool result
 * @param hasFailed Whether the tool failed
 * @param timeoutMs Timeout for waiting on the completion future
 */
private fun notifyToolFinishedAndAwaitIfPossible(
    onToolFinished: (String, String, String?, String?, Boolean) -> Unit,
    onToolFinishedAwaitable: ((String, String, String?, String?, Boolean) -> CompletableFuture<Unit>?)?,
    id: String,
    toolName: String,
    arguments: String?,
    result: String?,
    hasFailed: Boolean,
    timeoutMs: Long,
) {
    try {
        if (onToolFinishedAwaitable != null) {
            onToolFinishedAwaitable.invoke(id, toolName, arguments, result, hasFailed)?.get(timeoutMs, TimeUnit.MILLISECONDS)
        } else {
            onToolFinished.invoke(id, toolName, arguments, result, hasFailed)
        }
    } catch (e: Exception) {
        log.warn("Tool completion callback failed or timed out for $toolName", e)
    }
}

/**
 * Ends a tool call whose approval was denied or timed out, together with every sibling from the same model turn that
 * hasn't finished yet, then throws [ToolExecutionException] for [current].
 *
 * Each of these requests gets a synthetic [ToolExecutionResultMessage] in [chatMemory] (when present) — otherwise its
 * already-persisted `tool_use` has no matching `tool_result`, which Anthropic's API rejects on the next turn — and a
 * failed completion notification. [pendingToolRequests] is cleared.
 *
 * @param current The request whose approval was denied or timed out.
 * @param pendingToolRequests The turn's requests that haven't finished yet, by id.
 * @param message The result given to every terminated request, and the exception's details.
 * @param chatMemory The session memory that receives the synthetic results, if any.
 * @param onTimedOut Non-null only for a timeout: neither `approve` nor `deny` ran, so the caller's pending-approval UI
 *   state must be cleared here. It's called before the completions are awaited, which can block for up to [timeoutMs].
 * @param onToolFinished Notified for each terminated request when [onToolFinishedAwaitable] is null.
 * @param onToolFinishedAwaitable Notified and awaited for each terminated request.
 * @param timeoutMs How long to await each completion.
 */
private fun finishUnapprovedToolRequests(
    current: ToolExecutionRequest,
    pendingToolRequests: MutableMap<String, ToolExecutionRequest>,
    message: String,
    chatMemory: ChatMemory?,
    onTimedOut: (() -> Unit)?,
    onToolFinished: ((String, String, String?, String?, Boolean) -> Unit)?,
    onToolFinishedAwaitable: ((String, String, String?, String?, Boolean) -> CompletableFuture<Unit>?)?,
    timeoutMs: Long,
): Nothing {
    // The current request is included in case chatMemory is null and the pending set was never seeded.
    val terminatedRequests = (pendingToolRequests.values + current).distinctBy { it.id() }
    terminatedRequests.forEach { req -> chatMemory?.add(ToolExecutionResultMessage.from(req, message)) }
    pendingToolRequests.clear()
    if (onTimedOut != null) {
        try {
            onTimedOut()
        } catch (e: Exception) {
            streamingLog.warn("onToolApprovalTimedOut callback threw", e)
        }
    }
    terminatedRequests.forEach { req ->
        notifyToolFinishedAndAwaitIfPossible(
            onToolFinished ?: { _, _, _, _, _ -> },
            onToolFinishedAwaitable,
            req.id(),
            req.name(),
            req.arguments(),
            message,
            true,
            timeoutMs,
        )
    }
    throw ToolExecutionException(toolName = current.name(), errorDetails = message)
}

/**
 * Pure classification function: maps a streaming [Throwable] to a [StreamingErrorResult].
 *
 * No side-effects (no logging, no cache mutations) — those stay at the call site so this
 * stays fully unit-testable. Delegates to [ExceptionMapper] for classification and retry
 * policy, except two cases needing context the mapper doesn't have:
 * - [InsufficientContextException]'s message is already fully rendered.
 * - The empty-HTTP-response case needs `provider`/`model` to build its hint.
 */
internal fun classifyStreamingError(
    e: Throwable,
    provider: ModelProvider,
    model: String,
    providerDisplayName: String? = null,
): StreamingErrorResult {
    // InsufficientContextException's message contains "context" + "too long", which would
    // otherwise be misclassified as a retryable ContextLengthException by ExceptionMapper —
    // so it must be checked first, and always terminal (retries are already exhausted by
    // the time this is thrown).
    if (e is InsufficientContextException) {
        return StreamingErrorResult.Terminal(e.message ?: "Insufficient context window")
    }

    // Needs provider/model to render its hint — not derivable from the exception alone.
    // Walks the full cause chain since HTTP clients often wrap the originating IOException
    // several levels deep (e.g. CompletionException -> RuntimeException -> IOException).
    if (e.causeChainContains("header parser received no bytes")) {
        val providerHint = LocalizationManager.getString("error.empty_http_response.hint.generic")
        return StreamingErrorResult.Terminal(
            LocalizationManager.getString(
                "error.empty_http_response",
                "${provider.providerKey()}:$model",
                providerHint,
            ),
        )
    }

    val askimoException = ExceptionMapper.map(e, provider, providerDisplayName)

    // Only IMMEDIATE has an actual retry mechanism wired up at this call site (the
    // context-retry loop in `sendStreamingMessageWithCallback`, bounded at 20 attempts).
    // BACKOFF-classified errors (rate limits, transient 5xx, network blips) have no
    // backoff loop implemented here yet, so — for now — they're rendered as Terminal
    // just like NONE, rather than silently swallowed with no actual retry happening.
    return when (askimoException.retryPolicy) {
        RetryPolicy.IMMEDIATE -> StreamingErrorResult.Retryable(askimoException)
        RetryPolicy.BACKOFF, RetryPolicy.NONE -> StreamingErrorResult.Terminal(ExceptionHandler.handle(askimoException))
    }
}

/**
 * Provides a synchronous interface to chat with a language model.
 *
 * This extension function wraps the asynchronous streaming API of [ChatClient]
 * into a blocking call that returns the complete response as a string.
 *
 * Features:
 * - Automatic retry on transient errors
 * - Context length error detection and automatic context size reduction
 * - Memory clearing on context errors to reduce conversation history
 * - User-friendly error messages for configuration issues
 * - Two-stage intent detection:
 *   - Stage 1 (Pre-request): Detect user intent to attach relevant tools
 *   - Stage 2 (Post-response): Detect follow-up opportunities from AI response
 *
 * @param projectId Optional project id stored in [ChatContext] on the calling thread so tool
 * resolution (`ToolProviderImpl.provideTools()`) is scoped to that project.
 * @param userContents the contents sent by user
 * @param enabledServerIds IDs of the MCP servers enabled for this session, stored in [ChatContext]
 * for tool resolution.
 * @param onToken Optional callback function that is invoked for each token received from the model
 * @param onFollowUpSuggestion Optional callback for follow-up suggestions based on AI response
 * @param onTokenUsage Optional callback invoked when the response completes, with the input, output
 * and total token counts and the stream duration in milliseconds.
 * @param onToolStarted Called before each tool executes, with its invocation id, tool name and arguments.
 * `id` is [ToolExecutionRequest.id] — the model's unique id for this specific invocation, not
 * just `toolName`. Needed because the model can call the same tool twice with identical
 * arguments in one parallel batch, which `toolName`+arguments alone can't disambiguate.
 * @param onToolFinished Called after each tool executes, with its invocation id, tool name, arguments,
 * result and whether it failed.
 * @param onThinkingToken Optional callback invoked for each reasoning/thinking token streamed by the model.
 * @param resolvedTools Resolved [ToolConfig] list for the current session.
 * Used to look up each tool's [io.askimo.core.intent.ToolApprovalPolicy] before execution.
 * When empty, no approval checks are performed and all tools run automatically.
 * @param onToolApprovalRequired Called in `beforeToolExecution` when the resolved approval policy for a tool is
 * [ToolApprovalPolicy.REQUIRE_APPROVAL] (either explicitly set or implied by the tool's
 * [io.askimo.core.intent.ToolCategory.defaultApprovalPolicy]).
 * The callback **must** eventually invoke either `approve` or `deny` — failing to do so
 * will stall the streaming thread until [toolApprovalTimeoutMs] elapses.
 * Invoke `approve` to let the tool proceed; invoke `deny` to cancel the tool call (surfaces as a
 * [ToolExecutionException]).
 * @param onToolApprovalTimedOut Called when the approval wait in [onToolApprovalRequired] times out (neither `approve`
 * nor `deny` was invoked). Lets the caller clear pending-approval UI state that its own
 * `approve`/`deny` closures never got to run — e.g. `SessionManager.StreamingThread.clearApproval()`
 * — otherwise an approval banner stays visible forever.
 * @param toolApprovalTimeoutMs How long to wait for [onToolApprovalRequired] to invoke `approve`/`deny` before treating
 * the request as timed out. Defaults to [io.askimo.core.config.ModelsConfig.toolApprovalTimeoutMs];
 * overridable here mainly so tests can inject a much smaller value instead of waiting out
 * the real (120s) default.
 * @param chatMemory Session [ChatMemory]. On tool-approval denial/timeout, used to append a synthetic
 * [ToolExecutionResultMessage] before throwing — otherwise the already-persisted `tool_use`
 * is left without a matching `tool_result`, which Anthropic's API rejects on the next turn.
 * @param onToolFinishedAwaitable Awaitable variant of [onToolFinished], used instead of it on the
 * approval-timeout/denial paths: its [CompletableFuture] is awaited (bounded by [toolApprovalTimeoutMs])
 * before throwing, so callers like `SessionManager` can finish state updates (e.g. `markToolDone`)
 * before the tool is read as still RUNNING elsewhere.
 * @param isCancelled Checked during the blocking wait and callbacks so Stop cancels the HTTP stream.
 * @return The complete response from the language model as a string
 */
fun ChatClient.sendStreamingMessageWithCallback(
    projectId: String? = null,
    userContents: List<Content>,
    enabledServerIds: Set<String> = emptySet(),
    onToken: (String) -> Unit = {},
    onFollowUpSuggestion: ((FollowUpSuggestion) -> Unit)? = null,
    onTokenUsage: ((inputTokens: Int, outputTokens: Int, totalTokens: Int, durationMs: Long) -> Unit)? = null,
    onToolStarted: ((id: String, toolName: String, arguments: String?) -> Unit)? = null,
    onToolFinished: ((id: String, toolName: String, arguments: String?, result: String?, hasFailed: Boolean) -> Unit)? = null,
    onThinkingToken: ((String) -> Unit)? = null,
    resolvedTools: List<ToolConfig> = emptyList(),
    onToolApprovalRequired: ((toolName: String, arguments: String?, approve: () -> Unit, deny: () -> Unit) -> Unit)? = null,
    onToolApprovalTimedOut: (() -> Unit)? = null,
    toolApprovalTimeoutMs: Long = AppConfig.models.toolApprovalTimeoutMs,
    chatMemory: ChatMemory? = null,
    onToolFinishedAwaitable: ((id: String, toolName: String, arguments: String?, result: String?, hasFailed: Boolean) -> CompletableFuture<Unit>?)? = null,
    isCancelled: () -> Boolean = { false },
): String {
    try {
        // Set both projectId and enabledServers in ThreadLocal on this thread —
        // the same thread LangChain4j uses to call ToolProviderImpl.provideTools().
        ChatContext.setProjectId(projectId)
        ChatContext.setEnabledServers(enabledServerIds)

        val appContext = AppContext.getInstance()
        val request = StreamingRequest(
            userContents = userContents,
            provider = appContext.getActiveProvider(),
            model = appContext.params.model,
            // User-visible instance name (e.g. "NVIDIA NIM", "OpenRouter") — more specific than
            // the generic ModelProvider.OPENAI_COMPATIBLE label for error messages.
            providerDisplayName = appContext.getActiveInstance()?.displayName,
            onToken = onToken,
            onFollowUpSuggestion = onFollowUpSuggestion,
            onTokenUsage = onTokenUsage,
            onToolStarted = onToolStarted,
            onToolFinished = onToolFinished,
            onThinkingToken = onThinkingToken,
            resolvedTools = resolvedTools,
            onToolApprovalRequired = onToolApprovalRequired,
            onToolApprovalTimedOut = onToolApprovalTimedOut,
            toolApprovalTimeoutMs = toolApprovalTimeoutMs,
            chatMemory = chatMemory,
            onToolFinishedAwaitable = onToolFinishedAwaitable,
            isCancelled = isCancelled,
        )
        return sendWithContextRetries(request)
    } finally {
        // Always clear ThreadLocal to prevent memory leaks
        ChatContext.clear()
    }
}

/** Immediate retries (e.g. with a reduced context) after the first attempt, separate from transient-error retries. */
private const val MAX_CONTEXT_RETRIES = 20

private val streamingLog = logger<ChatClient>()

/** Everything one [sendStreamingMessageWithCallback] call needs for each of its attempts. */
private class StreamingRequest(
    val userContents: List<Content>,
    val provider: ModelProvider,
    val model: String,
    val providerDisplayName: String?,
    val onToken: (String) -> Unit,
    val onFollowUpSuggestion: ((FollowUpSuggestion) -> Unit)?,
    val onTokenUsage: ((Int, Int, Int, Long) -> Unit)?,
    val onToolStarted: ((String, String, String?) -> Unit)?,
    val onToolFinished: ((String, String, String?, String?, Boolean) -> Unit)?,
    val onThinkingToken: ((String) -> Unit)?,
    val resolvedTools: List<ToolConfig>,
    val onToolApprovalRequired: ((String, String?, () -> Unit, () -> Unit) -> Unit)?,
    val onToolApprovalTimedOut: (() -> Unit)?,
    val toolApprovalTimeoutMs: Long,
    val chatMemory: ChatMemory?,
    val onToolFinishedAwaitable: ((String, String, String?, String?, Boolean) -> CompletableFuture<Unit>?)?,
    val isCancelled: () -> Boolean,
)

/**
 * Runs attempts until one succeeds: transient errors are retried by [RetryUtils], and errors that
 * [ExceptionMapper] marks [RetryPolicy.IMMEDIATE] (e.g. a context that's too long) up to [MAX_CONTEXT_RETRIES] times.
 */
private fun ChatClient.sendWithContextRetries(request: StreamingRequest): String {
    var contextRetryCount = 0
    while (contextRetryCount <= MAX_CONTEXT_RETRIES) {
        try {
            if (contextRetryCount > 0) {
                streamingLog.debug("Retrying request with reduced context (attempt ${contextRetryCount + 1}/${MAX_CONTEXT_RETRIES + 1})")
            }
            val attemptNumber = contextRetryCount
            return RetryUtils.retry(RetryPresets.STREAMING_ERRORS) {
                StreamingAttempt(request, attemptNumber).run(this)
            }
        } catch (e: ConfigurationErrorException) {
            // ConfigurationErrorException is always terminal — never retry regardless of message content
            throw e
        } catch (e: Exception) {
            // Same classification the streaming path uses (ExceptionMapper is the single
            // source of truth for retry policy) — covers the case where an error is thrown
            // synchronously (not via onError) or wrapped as IllegalStateException by the attempt.
            if (ExceptionMapper.map(e).retryPolicy != RetryPolicy.IMMEDIATE || contextRetryCount >= MAX_CONTEXT_RETRIES) {
                throw e
            }
            // Retry immediately with reduced context size (no backoff).
            // ChatRequestTransformers.enforceTokenBudget() will automatically truncate
            // messages to fit the new smaller budget on the next attempt.
            contextRetryCount++
        }
    }

    // Should never reach here, but for completeness
    error("Failed to send message after ${MAX_CONTEXT_RETRIES + 1} context retries")
}

/**
 * One streaming request: it owns a fresh response buffer, completion latch, cancellation handle and set of pending
 * tool requests. [run] blocks until the stream completes, fails or is stopped.
 *
 * @param request The call's inputs and callbacks.
 * @param contextRetryCount How many immediate retries came before this attempt; decides whether a retryable error
 *   still has budget left.
 */
private class StreamingAttempt(
    private val request: StreamingRequest,
    private val contextRetryCount: Int,
) {
    private val cancellation = StreamingCancellation(request.isCancelled)
    private val sb = StringBuilder()
    private val done = CountDownLatch(1)
    private var hasErrorOccurred = false

    // Non-null when the error is terminal: holds the rendered message already
    // sent to the UI via onToken. Causes ConfigurationErrorException after done.await().
    private var terminalErrorMessage: String? = null
    private var capturedError: Throwable? = null
    private var streamStartTime = 0L

    // Tool-call ids requested by the current AiMessage that don't have a
    // ToolExecutionResultMessage yet. `onCompleteResponse` is the *terminal*
    // AiServices callback — LangChain4j only invokes it once, with the final
    // answer, *after* all tool rounds (beforeToolExecution → tool run →
    // onToolExecuted) have already completed. So it fires too late to seed this
    // map before an approval check. Instead it's lazily populated inside
    // `beforeToolExecution` (see seedPendingToolRequests) from the latest tool-calling AiMessage
    // already persisted to the chat memory — LangChain4j appends that AiMessage
    // before invoking beforeToolExecution for its requests. Drained in
    // onToolExecuted. If an approval denial/timeout aborts the loop, whatever
    // remains here still needs a synthetic result — otherwise sibling tool_use
    // ids from the same parallel-tool-call turn are left dangling.
    private val pendingToolRequests = mutableMapOf<String, ToolExecutionRequest>()

    fun run(client: ChatClient): String {
        cancellation.check()
        streamStartTime = System.currentTimeMillis()
        client.sendMessageStreaming(request.userContents)
            .onPartialResponseWithContext { partial, context -> onPartialResponse(partial.text(), context.streamingHandle()) }
            .onPartialThinkingWithContext { thinking, context -> onPartialThinking(thinking.text(), context.streamingHandle()) }
            .onPartialToolCallWithContext { _, context -> cancellation.register(context.streamingHandle()) }
            .onCompleteResponse(::onCompleteResponse)
            .beforeToolExecution { before -> beforeToolExecution(before.request()) }
            .onToolExecuted(::onToolExecuted)
            .onError(::onError)
            .start()

        cancellation.await(done)
        return finish()
    }

    private fun onPartialResponse(chunk: String, handle: StreamingHandle) {
        if (!cancellation.register(handle)) return
        sb.append(chunk)
        emitToken(chunk)
    }

    private fun onPartialThinking(text: String?, handle: StreamingHandle) {
        if (!cancellation.register(handle) || text.isNullOrEmpty()) return
        invokeSafely("onThinkingToken callback threw") { request.onThinkingToken?.invoke(text) }
    }

    private fun onCompleteResponse(response: ChatResponse) {
        // Fire per-message token usage callback before counting down
        response.tokenUsage()?.let(::reportTokenUsage)
        val aiMessage = response.aiMessage()
        if (GeneratedImageHelper.hasGeneratedImages(aiMessage)) {
            val images = GeneratedImageHelper.getGeneratedImages(aiMessage).filterNotNull()
            finalGeneratedImages(request.provider, images).forEach { image ->
                val mimeType = image.mimeType() ?: "image/png"
                val markdownImage = "\n![Generated Image](data:$mimeType;base64,${image.base64Data()})\n"
                sb.append(markdownImage)
                emitToken(markdownImage)
            }
        }
        done.countDown()
    }

    private fun reportTokenUsage(tokenUsage: TokenUsage) {
        val onTokenUsage = request.onTokenUsage ?: return
        val duration = System.currentTimeMillis() - streamStartTime
        invokeSafely("onTokenUsage callback threw") {
            onTokenUsage(
                tokenUsage.inputTokenCount() ?: 0,
                tokenUsage.outputTokenCount() ?: 0,
                tokenUsage.totalTokenCount() ?: 0,
                duration,
            )
        }
    }

    private fun beforeToolExecution(toolRequest: ToolExecutionRequest) {
        val toolName = toolRequest.name()
        invokeSafely("onToolStarted callback threw for $toolName") {
            request.onToolStarted?.invoke(toolRequest.id(), toolName, toolRequest.arguments())
        }
        seedPendingToolRequests()
        requireApproval(toolRequest)
    }

    /**
     * Lazily seeds [pendingToolRequests] from the latest tool-calling AiMessage already persisted to the chat
     * memory — LangChain4j appends that AiMessage before invoking beforeToolExecution for any of its requests, so
     * it's guaranteed to be present by the time we get here (unlike onCompleteResponse, which fires only after all
     * tool rounds finish). Only runs once per turn: subsequent beforeToolExecution calls for sibling requests in the
     * same parallel-tool-call batch find the map already populated.
     */
    private fun seedPendingToolRequests() {
        if (pendingToolRequests.isNotEmpty()) return
        request.chatMemory
            ?.messages()
            ?.asReversed()
            ?.filterIsInstance<AiMessage>()
            ?.firstOrNull { it.hasToolExecutionRequests() }
            ?.toolExecutionRequests()
            ?.forEach { req -> pendingToolRequests[req.id()] = req }
    }

    /** Returns when [toolRequest] may run; otherwise ends it and its pending siblings and throws. */
    private fun requireApproval(toolRequest: ToolExecutionRequest) {
        val onToolApprovalRequired = request.onToolApprovalRequired ?: return
        val toolName = toolRequest.name()
        val toolConfig = request.resolvedTools.find { it.specification.name() == toolName }
        if (toolConfig?.requiresApproval() != true) return

        when (awaitApproval(onToolApprovalRequired, toolName, toolRequest.arguments())) {
            ApprovalOutcome.APPROVED -> Unit
            ApprovalOutcome.TIMED_OUT -> finishUnapproved(toolRequest, "chat.tool.approval.timed_out", request.onToolApprovalTimedOut ?: {})
            ApprovalOutcome.DENIED -> finishUnapproved(toolRequest, "chat.tool.approval.denied", onTimedOut = null)
        }
    }

    private fun awaitApproval(
        onToolApprovalRequired: (String, String?, () -> Unit, () -> Unit) -> Unit,
        toolName: String,
        arguments: String?,
    ): ApprovalOutcome {
        val latch = CountDownLatch(1)
        var wasApproved = false
        try {
            onToolApprovalRequired(
                toolName,
                arguments,
                {
                    wasApproved = true
                    latch.countDown()
                },
                { latch.countDown() },
            )
        } catch (e: Exception) {
            // Treat a throwing callback as an implicit deny (fail-safe)
            // rather than hanging for the full approval timeout.
            streamingLog.warn("onToolApprovalRequired callback threw for $toolName — treating as denied", e)
            latch.countDown()
        }
        return when {
            !latch.await(request.toolApprovalTimeoutMs, TimeUnit.MILLISECONDS) -> ApprovalOutcome.TIMED_OUT
            wasApproved -> ApprovalOutcome.APPROVED
            else -> ApprovalOutcome.DENIED
        }
    }

    private fun finishUnapproved(toolRequest: ToolExecutionRequest, messageKey: String, onTimedOut: (() -> Unit)?): Nothing = finishUnapprovedToolRequests(
        current = toolRequest,
        pendingToolRequests = pendingToolRequests,
        message = LocalizationManager.getString(messageKey, toolRequest.name()),
        chatMemory = request.chatMemory,
        onTimedOut = onTimedOut,
        onToolFinished = request.onToolFinished,
        onToolFinishedAwaitable = request.onToolFinishedAwaitable,
        timeoutMs = request.toolApprovalTimeoutMs,
    )

    private fun onToolExecuted(tool: ToolExecution) {
        val toolRequest = tool.request()
        pendingToolRequests.remove(toolRequest.id())
        invokeSafely("onToolFinished callback threw for ${toolRequest.name()}") {
            request.onToolFinished?.invoke(toolRequest.id(), toolRequest.name(), toolRequest.arguments(), tool.result(), tool.hasFailed())
        }
    }

    private fun onError(e: Throwable) {
        if (request.isCancelled()) {
            done.countDown()
            return
        }
        hasErrorOccurred = true
        capturedError = e

        val result = classifyStreamingError(e, request.provider, request.model, request.providerDisplayName)
        // Only apply the retry side effect (and actually retry) if there's
        // budget left — otherwise mutating the cache / disabling sampling
        // buys nothing since the outer catch won't loop again anyway, and
        // the user would be left without any terminal message on this attempt.
        if (result is StreamingErrorResult.Retryable && contextRetryCount < MAX_CONTEXT_RETRIES) {
            // Apply the side effect specific to this retryable classification,
            // then countDown so the outer catch can loop.
            prepareRetry(result.exception, e)
        } else {
            // Either genuinely Terminal, or Retryable but out of retry budget —
            // render a proper terminal message either way so the caller/user
            // sees feedback instead of a silent countDown followed by a bare
            // IllegalStateException further down.
            val message = terminalMessage(result)
            terminalErrorMessage = message
            sb.append(message)
            emitToken(message)
        }
        done.countDown()
    }

    private fun prepareRetry(exception: AskimoException, e: Throwable) {
        val provider = request.provider
        val model = request.model
        when (exception) {
            is ContextLengthException -> {
                val modelKey = ModelCapabilitiesCache.modelKey(provider, model)
                val currentSize = ModelCapabilitiesCache.get(modelKey).contextSize
                val newSize = ModelCapabilitiesCache.reduceContextSize(modelKey, currentSize)
                streamingLog.warn("Context length exceeded for $modelKey (attempt $contextRetryCount/${MAX_CONTEXT_RETRIES + 1}). Reducing context size: $currentSize → $newSize tokens. Retrying immediately...")
            }

            is UnsupportedSamplingException -> {
                streamingLog.warn("Unsupported sampling parameters detected. Falling back to non-sampling settings.")
                ModelCapabilitiesCache.setSamplingSupport(provider, model, false)
            }

            is MalformedToolCallException ->
                streamingLog.warn("Model streamed a malformed tool call (${e.message ?: e.javaClass.simpleName}) — retrying immediately without penalty.")

            is NetworkException,
            is AuthenticationException,
            is RateLimitException,
            is TimeoutException,
            is InvalidRequestException,
            is MultimodalNotSupportedException,
            is ToolExecutionException,
            is InsufficientCreditsException,
            is LocalServerException,
            is AttachmentException,
            is RemoteServerException,
            is ModelNotFoundChatException,
            is MaxToolCallingRoundTripsExceededException,
            is ProviderNotConfiguredException,
            is EmbeddingModelNotConfiguredException,
            is SystemException,
            ->
                streamingLog.warn("Retrying after ${exception.javaClass.simpleName}: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun terminalMessage(result: StreamingErrorResult): String = when (result) {
        is StreamingErrorResult.Terminal -> result.message

        is StreamingErrorResult.Retryable -> {
            streamingLog.warn("Retry budget exhausted for ${result.exception.javaClass.simpleName} (attempt $contextRetryCount/${MAX_CONTEXT_RETRIES + 1}) — treating as terminal.")
            ExceptionHandler.handle(result.exception)
        }
    }

    /** Turns the outcome into the return value or an exception, after the stream has ended. */
    private fun finish(): String {
        val result = sb.toString()

        if (terminalErrorMessage != null) {
            throw ConfigurationErrorException(result, cause = capturedError)
        }

        if (hasErrorOccurred) {
            val errorDetails = capturedError?.message ?: "Unknown streaming error"
            throw IllegalStateException("Streaming error occurred: $errorDetails", capturedError)
        }

        // === STAGE 2: Post-response - Detect follow-up opportunities ===
        request.onFollowUpSuggestion?.let { suggestFollowUp(result, it) }
        return result
    }

    private fun suggestFollowUp(result: String, onFollowUpSuggestion: (FollowUpSuggestion) -> Unit) {
        val followUpSuggestion = DetectAiResponseIntentCommand.execute(
            result,
            availableTools = ToolRegistry.getFollowUpOnly(),
        ) ?: return

        streamingLog.debug("Detected follow-up opportunity (Stage 2): ${followUpSuggestion.question}")
        try {
            onFollowUpSuggestion(followUpSuggestion)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            streamingLog.warn("onFollowUpSuggestion callback threw", e)
        }
    }

    private fun emitToken(token: String) = invokeSafely("onToken callback threw") { request.onToken(token) }
}

private enum class ApprovalOutcome { APPROVED, DENIED, TIMED_OUT }

/** Runs a caller's callback; an exception from it is logged as [warning] instead of failing the stream. */
private inline fun invokeSafely(warning: String, callback: () -> Unit) {
    try {
        callback()
    } catch (e: Exception) {
        streamingLog.warn(warning, e)
    }
}

/**
 * Newer Gemini image models emit a draft/"thought" image part immediately before the final rendered image for each
 * requested image, so the AiMessage's image list alternates [draft, final, draft, final, ...]. Keep only the final
 * image of each pair (1-based even / 0-based odd index) and drop the drafts. When the count is odd (e.g. a single
 * image with no preceding draft), the pairing assumption doesn't hold, so keep everything rather than risk dropping
 * the only image. This quirk is Gemini-specific, so only apply the filtering for that provider.
 */
internal fun <T> finalGeneratedImages(provider: ModelProvider, images: List<T>): List<T> = if (provider == ModelProvider.GEMINI && images.isNotEmpty() && images.size % 2 == 0) {
    images.filterIndexed { index, _ -> index % 2 == 1 }
} else {
    images
}

/**
 * Parse a structured JSON response from the model into a typed object.
 *
 * Handles common formatting issues:
 * - Markdown code blocks (``` or ```json)
 * - Excess whitespace and newlines
 * - Arrays that should be strings (joins with comma-space)
 * - Strings that should be arrays (splits by comma)
 *
 * @param T The type to decode the cleaned-up JSON into
 * @param rawResponse The raw JSON string from the model
 * @param arrayKeys Keys whose values must be JSON arrays (converts comma-string → array)
 * @param stringKeys Keys whose values must be strings (converts array → comma-string)
 * @return Parsed object of type T
 * @throws Exception if JSON parsing fails after cleanup
 */
private inline fun <reified T> parseStructuredOutput(
    rawResponse: String,
    arrayKeys: Set<String> = emptySet(),
    stringKeys: Set<String> = emptySet(),
): T {
    val jsonText = normalizeJsonFieldTypes(extractJsonObject(rawResponse), arrayKeys, stringKeys)
    return json.decodeFromString<T>(jsonText)
}

/**
 * Parse a conversation summary from a raw model response, accepting `keyFacts` either as the
 * schema-enforced list of `{ "name": ..., "value": ... }` pairs or as a plain
 * `{ "key": "value" }` object (what prompt-only responses typically produce).
 */
private fun parseSummaryResponse(rawResponse: String): SessionConversationSummary = parseStructuredOutput<SessionConversationSummary>(
    collapseKeyFactPairs(extractJsonObject(rawResponse)),
    arrayKeys = setOf("mainTopics"),
    stringKeys = setOf("recentContext"),
)

/** Rewrite a `keyFacts` array of name/value pairs into the flat object shape. */
private fun collapseKeyFactPairs(jsonText: String): String = runCatching {
    val root = lenientJson.parseToJsonElement(jsonText) as? JsonObject ?: return jsonText
    val pairs = root["keyFacts"] as? JsonArray ?: return jsonText

    val facts = pairs.mapNotNull(::keyFactPair)

    JsonObject(root + ("keyFacts" to JsonObject(facts.toMap()))).toString()
}.getOrDefault(jsonText)

/** A `{ "name": ..., "value": ... }` key-fact entry as a name/value pair, or null if it has no usable name. */
private fun keyFactPair(entry: JsonElement): Pair<String, JsonElement>? {
    val obj = entry as? JsonObject ?: return null
    val name = (obj["name"] as? JsonPrimitive)?.run { content.takeIf { it.isNotBlank() } } ?: return null
    return name to (obj["value"] ?: JsonPrimitive(""))
}

/**
 * Generates a structured summary of a conversation using LangChain4j's native
 * [ResponseFormat] + JSON-schema enforcement so the model is forced to return
 * well-formed JSON without relying on prompt-only instructions.
 *
 * After summarization, the caller derives a title candidate from [SessionConversationSummary.recentContext]
 * and [SessionConversationSummary.mainTopics] — no extra AI call needed.
 *
 * Falls back to prompt-only parsing if schema enforcement fails (e.g. older local models).
 *
 * @param conversationText The conversation text to summarize
 * @return A [SessionConversationSummary] containing key facts, main topics, and recent context
 */
fun ChatModel.getSummary(conversationText: String): SessionConversationSummary {
    val log = logger<ChatModel>()

    // Build JSON-schema that enforces the exact shape of SessionConversationSummary
    val responseFormat = ResponseFormat.builder()
        .type(ResponseFormatType.JSON)
        .jsonSchema(
            JsonSchema.builder()
                .name("SessionConversationSummary")
                .rootElement(
                    JsonObjectSchema.builder()
                        .addProperty(
                            "keyFacts",
                            JsonArraySchema.builder()
                                .description("Key facts extracted from the conversation, as name/value pairs")
                                .items(
                                    JsonObjectSchema.builder()
                                        .addStringProperty("name", "Short snake_case key identifying the fact")
                                        .addStringProperty("value", "Value of the fact")
                                        .required("name", "value")
                                        .build(),
                                )
                                .build(),
                        )
                        .addProperty(
                            "mainTopics",
                            JsonArraySchema.builder()
                                .description("List of main topics discussed")
                                .items(JsonStringSchema.builder().build())
                                .build(),
                        )
                        .addStringProperty("recentContext", "1-3 sentence summary of the latest state and immediate goal")
                        .required("keyFacts", "mainTopics", "recentContext")
                        .build(),
                )
                .build(),
        )
        .build()

    val chatRequest = ChatRequest.builder()
        .messages(UserMessage.from(buildSummaryPrompt(conversationText, keyFactsAsPairs = true)))
        .responseFormat(responseFormat)
        .build()

    return try {
        val rawJson = this.chat(chatRequest).aiMessage().text().orEmpty()
        val summary = parseSummaryResponse(rawJson)
        if (!summary.isUsable()) error("model returned an empty or truncated summary")
        summary
    } catch (e: Exception) {
        log.warn("Native-schema summary unusable ({}), retrying with prompt-only fallback", e.summarizeForLog())
        // Fallback: send without ResponseFormat, parse manually
        try {
            val rawResponse = this.chat(ChatRequest.builder().messages(UserMessage.from(buildSummaryPrompt(conversationText))).build()).aiMessage().text() ?: "{}"
            parseSummaryResponse(rawResponse)
        } catch (fallback: Exception) {
            log.error("Summary fallback also failed. Returning minimal context summary.", fallback)
            SessionConversationSummary(
                keyFacts = emptyMap(),
                mainTopics = emptyList(),
                recentContext = conversationText.takeLast(500),
            )
        }
    }
}

/** A summary is only worth keeping if the model produced at least one populated field. */
private fun SessionConversationSummary.isUsable(): Boolean = keyFacts.isNotEmpty() || mainTopics.isNotEmpty() || recentContext.isNotBlank()

/**
 * Compact single-line error description for logging.
 * Parser errors embed the whole offending payload, which can be thousands of characters.
 */
private fun Throwable.summarizeForLog(): String = (message ?: this::class.simpleName.orEmpty())
    .lineSequence()
    .firstOrNull()
    ?.take(200)
    .orEmpty()

/**
 * Build the system prompt for conversation summarization.
 * Emphasizes quality, specificity, and actionable facts.
 *
 * @param conversationText The conversation transcript to summarize, embedded in the prompt.
 * @param keyFactsAsPairs when true, describes `keyFacts` as a list of name/value objects to
 *   match the native JSON schema; otherwise as a plain object for the prompt-only fallback.
 */
private fun buildSummaryPrompt(
    conversationText: String,
    keyFactsAsPairs: Boolean = false,
): String {
    val keyFactsShape = if (keyFactsAsPairs) {
        """"keyFacts": [ { "name": "key_name", "value": "value" }, ... ],"""
    } else {
        """"keyFacts": { "key_name": "value", ... },"""
    }

    return """
    Analyze this conversation and extract a structured summary.

    FOCUS ON:
    • Meaningful, actionable facts (ignore greetings, confirmations, filler)
    • Specific topics with technical details (don't use generic labels)
    • User's goals, preferences, and constraints
    • Current state and next steps

    CONVERSATION:
    $conversationText

    RESPOND WITH VALID JSON ONLY (no markdown or explanation):
    {
      $keyFactsShape
      "mainTopics": [ "topic1", "topic2", ... ],
      "recentContext": "1-3 sentence summary of latest state and immediate goal"
    }
    """.trimIndent()
}

/**
 * Extract stable, long-term facts about the user from a conversation.
 *
 * Unlike [getSummary] which captures what was discussed, this focuses exclusively on
 * persistent facts about the person: their role, tech stack, preferences, constraints,
 * and working context. Trivial or session-specific information is ignored.
 *
 * Returns an empty map if nothing worth remembering is found — callers should skip
 * the merge in that case to avoid polluting the user memory store.
 *
 * @param conversationText The conversation text to analyse.
 * @return Map of fact-key to fact-value, or empty map if nothing stable was found.
 */
fun ChatClient.getUserMemoryFacts(conversationText: String): Map<String, String> {
    val log = logger<ChatClient>()

    val prompt = buildUserMemoryPrompt(conversationText)

    return try {
        val rawResponse = this.sendMessage(prompt)
        // Wrap flat {"key":"value"} into {"facts": {...}} expected by UserMemorySummary
        val wrapped = """{"facts": ${extractJsonObject(rawResponse)}}"""
        val sanitized = normalizeJsonFieldTypes(wrapped, emptySet(), emptySet())
        json.decodeFromString<UserMemorySummary>(sanitized).facts
    } catch (e: Exception) {
        log.debug("getUserMemoryFacts: could not parse response, returning empty — {}", e.summarizeForLog())
        emptyMap()
    }
}

/**
 * Build the system prompt for extracting user memory facts.
 * Uses intention-qualified key names to avoid ambiguous extractions (e.g. bare "location").
 */
private fun buildUserMemoryPrompt(conversationText: String) = """
    Extract stable, long-term personalization facts about the USER that will help provide relevant,
    contextual, and personalized responses across all future conversations.

    Include EVERYTHING that defines who they are and how they live:

    LIFESTYLE & LIVING:
    • Where the USER *lives* (only if they explicitly say so — "I live in...", "I'm based in...")
    • Timezone, work schedule, lifestyle patterns
    • Family situation, household composition
    • Health, fitness, dietary preferences

    PROFESSIONAL & EXPERTISE:
    • Role, title, industry, company type
    • Skills, expertise areas, tech stack
    • Work style, work-life balance preferences
    • Career goals, ambitions

    PERSONAL INTERESTS & PASSIONS:
    • Hobbies and activities they enjoy (e.g. "I love aquariums", "I enjoy gaming")
    • Interests inferred from topics they *personally care about*
    • Learning goals, sports, entertainment preferences

    PREFERENCES & PERSONALITY:
    • Communication style: formal/casual, detailed/concise, humor preference
    • Decision-making and values: what matters to them
    • Pet peeves or strong preferences

    TECHNICAL & PRACTICAL:
    • Operating system, devices, tools they use daily
    • Programming languages, frameworks, tools

    KEY NAMING RULES — USE INTENTION-QUALIFIED KEYS:
    • ALWAYS qualify ambiguous keys with their meaning. Never use bare "location".
    • "home_location" → where the user actually lives
    • "travel_interest" → places they want to visit or are curious about
    • "hobby" → activities they actively do
    Bad:  { "location": "Los Angeles" }          ← meaningless, unclear intent
    Good: { "travel_interest": "Los Angeles" }    ← user wants to visit
    Good: { "home_location": "Ho Chi Minh City" } ← user lives here

    CRITICAL RULES:
    • Distinguish "user IS [something]" vs "user is ASKING ABOUT [something]"
    • A city/place mentioned in a question is NOT the user's location unless explicitly stated
    • Only store facts that reflect the user's own identity, preferences, or life — not topics discussed

    IGNORE:
    • Temporary context (current task, one-off questions)
    • Topics discussed that don't reflect the user's identity
    • Greetings, pleasantries, confirmations
    • Weak or uncertain claims

    CONVERSATION:
    $conversationText

    RESPOND WITH VALID JSON ONLY (no markdown, no explanation):
    { "hobby": "travel", "family_status": "has young children", "travel_interest": "US national parks", ... }

    Return empty {} if no stable personalizable facts found.
""".trimIndent()

/**
 * Extract the best-effort JSON object from a raw model response.
 *
 * Handles, in order of preference: a clean response, a response wrapped in markdown/prose,
 * and a response truncated mid-object (e.g. the model hit its token limit).
 */
internal fun extractJsonObject(rawResponse: String): String {
    val stripped = rawResponse
        .trim()
        .removePrefix("```json")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()
    val cleaned = cleanJsonResponse(stripped)

    return sequenceOf(stripped, cleaned, repairTruncatedJson(stripped), repairTruncatedJson(cleaned))
        .firstOrNull { it.isNotBlank() && it.isParsableJson() }
        ?: cleaned
}

private fun String.isParsableJson(): Boolean = runCatching { lenientJson.parseToJsonElement(this) }.isSuccess

private val lenientJson = Json { ignoreUnknownKeys = true }

/**
 * Repair JSON truncated mid-structure by cutting back to the last complete value and
 * closing any containers that are still open.
 *
 * Returns [jsonText] unchanged when it is already valid or cannot be repaired.
 */
internal fun repairTruncatedJson(jsonText: String): String {
    val text = jsonText.trimEnd()
    if (!text.startsWith("{") && !text.startsWith("[")) return jsonText
    if (text.isParsableJson()) return text

    val repaired = TruncatedJsonScanner(text).repairedText()
    return if (repaired.isParsableJson()) repaired else jsonText
}

private class TruncatedJsonScanner(private val text: String) {
    private class Frame(val close: Char, val isObject: Boolean) {
        var isAwaitingValue = false
    }

    private val stack = ArrayDeque<Frame>()
    private var safeCut = 0
    private var safeClosers = ""
    private var isInString = false
    private var isEscaped = false
    private var isInLiteral = false

    private fun closers() = stack.reversed().joinToString("") { it.close.toString() }

    // A value is "complete" only when it is not a pending object key waiting for its value.
    private fun markComplete(end: Int) {
        val top = stack.lastOrNull()
        val isComplete = if (top != null && top.isObject) {
            top.isAwaitingValue.also { top.isAwaitingValue = false }
        } else {
            true
        }
        if (isComplete) {
            safeCut = end
            safeClosers = closers()
        }
    }

    fun repairedText(): String {
        for (i in text.indices) {
            if (isInString) {
                scanString(text[i], i)
            } else {
                scanStructure(text[i], i)
            }
        }
        return text.substring(0, safeCut) + safeClosers
    }

    private fun scanString(c: Char, i: Int) {
        when {
            isEscaped -> isEscaped = false

            c == '\\' -> isEscaped = true

            c == '"' -> {
                isInString = false
                markComplete(i + 1)
            }
        }
    }

    private fun scanStructure(c: Char, i: Int) {
        if (isInLiteral && (c.isWhitespace() || c == ',' || c == '}' || c == ']')) {
            isInLiteral = false
            markComplete(i)
        }

        when (c) {
            '"' -> isInString = true

            '{', '[' -> {
                stack.addLast(Frame(if (c == '{') '}' else ']', c == '{'))
                safeCut = i + 1
                safeClosers = closers()
            }

            '}', ']' -> {
                if (stack.isNotEmpty()) stack.removeLast()
                markComplete(i + 1)
            }

            ':' -> stack.lastOrNull()?.isAwaitingValue = true

            ',' -> Unit

            else -> if (!c.isWhitespace()) isInLiteral = true
        }
    }
}

internal fun cleanJsonResponse(jsonText: String): String {
    // First, try to find the actual JSON object
    val jsonStart = jsonText.indexOf('{')
    val jsonEnd = jsonText.lastIndexOf('}')

    if (jsonStart == -1 || jsonEnd == -1 || jsonStart >= jsonEnd) {
        return jsonText // Return as-is if no valid JSON structure found
    }

    val jsonOnly = jsonText.substring(jsonStart, jsonEnd + 1)

    // Remove newlines and excessive whitespace while preserving JSON structure
    return jsonOnly
        .replace("\n", " ") // Remove all newlines
        .replace("\r", " ") // Remove carriage returns
        .replace("\\s+".toRegex(), " ") // Collapse multiple spaces
        .trim()
}

/**
 * Normalize JSON field types to match the expected schema:
 * - [arrayKeys]: fields that must be JSON arrays.
 *   If the model returns a string, it is split by comma into an array.
 * - [stringKeys]: fields that must be strings.
 *   If the model returns an array, it is joined with ", ".
 * - All other array values (including inside nested objects such as keyFacts) are converted
 *   to comma-strings — safe default for Map<String,String> schemas.
 */
internal fun normalizeJsonFieldTypes(
    jsonText: String,
    arrayKeys: Set<String>,
    stringKeys: Set<String>,
): String {
    val log = logger<ChatClient>()
    return try {
        val jsonParser = Json { ignoreUnknownKeys = true }
        val root = jsonParser.parseToJsonElement(jsonText)
        if (root !is JsonObject) return jsonText

        fun normalizeValue(key: String, value: JsonElement): JsonElement = when {
            key in arrayKeys -> when (value) {
                is JsonArray -> value

                is JsonPrimitive -> {
                    val parts = value.content.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    JsonArray(parts.map { JsonPrimitive(it) })
                }

                is JsonObject -> value
            }

            key in stringKeys || value is JsonArray -> when (value) {
                is JsonArray -> JsonPrimitive(
                    value.jsonArray.mapNotNull { (it as? JsonPrimitive)?.content }.joinToString(", "),
                )

                is JsonObject, is JsonPrimitive -> value
            }

            // Recurse into nested objects so e.g. keyFacts values are also normalized
            value is JsonObject -> JsonObject(value.entries.associate { (k, v) -> k to normalizeValue(k, v) })

            else -> value
        }

        val fixed = root.entries.associate { (key, value) -> key to normalizeValue(key, value) }
        JsonObject(fixed).toString()
    } catch (e: Exception) {
        log.debug("normalizeJsonFieldTypes: failed to normalize, returning original — {}", e.message)
        jsonText
    }
}
