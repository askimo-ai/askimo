/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.exception

import dev.langchain4j.exception.InternalServerException
import dev.langchain4j.exception.ModelNotFoundException
import io.askimo.core.chat.util.AttachmentStorageException
import io.askimo.core.chat.util.FileSizeExceededException
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderRegistry
import io.askimo.core.providers.isContextLengthMessage
import io.askimo.core.util.formatFileSize
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import dev.langchain4j.exception.AuthenticationException as LcAuthenticationException

/**
 * Maps generic exceptions to Askimo-specific exceptions with user-friendly messages.
 * This centralizes exception classification logic to distinguish between user errors
 * and system errors.
 *
 * The mapper traverses the entire exception chain to find the root cause, ensuring
 * that wrapped exceptions (like RuntimeException wrapping ConnectException) are
 * properly classified based on their underlying cause.
 */
object ExceptionMapper {
    private val log = logger<ExceptionMapper>()

    /**
     * Map a throwable to an AskimoException by traversing the entire exception chain.
     * If any exception in the chain is already an AskimoException, returns it as-is.
     * Otherwise, analyzes all exceptions in the chain and maps to the appropriate type.
     *
     * @param throwable The exception to map
     * @param provider The active AI provider, if known — named in timeout/rate-limit/remote-
     * server messages (e.g. "Gemini (overloaded)"). Pass `null` if unknown; falls back to
     * generic phrasing.
     * @param providerDisplayName Optional override for the display name shown to the user,
     * taking priority over [provider]'s generic type label (see
     * [ProviderRegistry.resolveDisplayName]). Needed for [ModelProvider.OPENAI_COMPATIBLE]
     * instances, which would otherwise always report the generic "OpenAI Compatible" label
     * instead of the specific template/instance the user configured (e.g. "NVIDIA NIM").
     * Pass the active [io.askimo.core.providers.ProviderInstance.displayName] when available.
     * @return An AskimoException (either user or system error)
     */
    fun map(
        throwable: Throwable,
        provider: ModelProvider? = null,
        providerDisplayName: String? = null,
    ): AskimoException {
        // Build the complete exception chain
        val exceptionChain = buildExceptionChain(throwable)

        // Check if ANY exception in the chain is already an AskimoException
        exceptionChain.forEach { exception ->
            if (exception is AskimoException) {
                return exception
            }
        }

        val rootCause = exceptionChain.last()

        // Resolve once: null for an unknown/absent provider so exception classes can apply
        // their own generic fallback text (e.g. "the AI provider").
        val providerName = ProviderRegistry.resolveDisplayName(provider, providerDisplayName)

        // Try to match by exception type first (checking all in chain)
        exceptionChain.forEach { exception ->
            matchByType(exception, providerName)?.let { return it }
        }

        // Try to match by message pattern (checking all messages in chain)
        val allMessages = exceptionChain.mapNotNull { it.message }.toSet()
        return matchByMessage(allMessages, rootCause, providerName)
    }

    /**
     * Build the complete exception chain from a throwable.
     * Traverses through all causes until reaching the root cause.
     *
     * @param throwable The starting exception
     * @return List of exceptions from the top-level to root cause
     */
    private fun buildExceptionChain(throwable: Throwable): List<Throwable> {
        val chain = mutableListOf<Throwable>()
        var current: Throwable? = throwable
        val seen = mutableSetOf<Throwable>()

        while (current != null && current !in seen) {
            chain.add(current)
            seen.add(current)
            current = current.cause
        }

        return chain
    }

    /**
     * Returns the deepest non-blank message in [throwable]'s cause chain — the true root cause —
     * as opposed to `throwable.message`, which may only be a shallow wrapper (e.g.
     * `CompletionException("request failed")` wrapping a deeper `IOException` with the real
     * detail). Used by callers needing the exact text that drove classification (e.g.
     * analytics/telemetry), rather than `throwable.message` directly.
     *
     * Guaranteed to never return a blank string — see the fallback below.
     *
     * @param throwable The exception to inspect
     * @return The deepest non-blank message in the chain, or — if no exception anywhere in the
     * chain carries a usable message — every exception's `toString()` joined together.
     */
    fun rootCauseMessage(throwable: Throwable): String {
        val chain = buildExceptionChain(throwable)
        chain.asReversed().forEach { ex ->
            val message = ex.message
            if (!message.isNullOrBlank()) return message
        }
        // No message anywhere (e.g. langchain4j's AuthenticationException/HttpException, which
        // carry detail outside getMessage()). Fall back to each exception's toString() — the
        // same header printStackTrace() prints per frame — joined across the chain. Never
        // blank, and still shows which SDK call path failed (e.g. "AuthenticationException ->
        // HttpException").
        return chain.joinToString(" -> ") { it.toString() }
    }

    /**
     * Returns true when [message] contains patterns that indicate a local AI server crash
     * (Ollama, Docker AI, LocalAI, LMStudio process dying or failing to load a model).
     */
    private fun isLocalServerMessage(message: String): Boolean = message.contains("process has terminated", ignoreCase = true) ||
        message.contains("llama-server", ignoreCase = true) ||
        message.contains("llama_model_loader", ignoreCase = true) ||
        message.contains("error loading model", ignoreCase = true) ||
        (message.contains("api_error", ignoreCase = true) && message.contains("exit status", ignoreCase = true))

    /**
     * Captures a model name quoted with backticks, single, or double quotes right after the
     * word "model" — matches OpenAI-style messages like:
     *   "The model `davinci-002` does not exist or you do not have access to it."
     *   "The model 'gpt-5-turbo' does not exist"
     */
    private val MODEL_NAME_PATTERN = Regex("""model[\s:]*[`'"]([^`'"]+)[`'"]""", RegexOption.IGNORE_CASE)

    /** Best-effort extraction of the offending model name from a provider error message. */
    private fun extractModelName(message: String): String = MODEL_NAME_PATTERN.find(message)?.run { groupValues[1] }.orEmpty()

    /**
     * Try to match an exception by its concrete type.
     *
     * @param exception The exception to check
     * @param providerName Display name of the active provider (e.g. "Gemini"), or null if unknown
     * @return An AskimoException if matched, null otherwise
     */
    private fun matchByType(
        exception: Throwable,
        providerName: String?,
    ): AskimoException? = when (exception) {
        // Network exceptions — includes UnresolvedAddressException (thrown when a hostname
        // can't be resolved to a socket address, e.g. offline / bad DNS), which previously
        // had its own hand-rolled, non-localized message duplicated at the streaming call site.
        is ConnectException,
        is UnknownHostException,
        is NoRouteToHostException,
        is UnresolvedAddressException,
        -> NetworkException(cause = exception)

        // Timeout exceptions
        is SocketTimeoutException,
        is java.util.concurrent.TimeoutException,
        -> TimeoutException(
            timeoutSeconds = AppConfig.models.requestTimeoutInSeconds.toInt(),
            provider = providerName,
            cause = exception,
        )

        is ModelNotFoundException -> ModelNotFoundChatException(
            model = exception.message?.substringAfterLast(" ") ?: "unknown",
            provider = providerName,
            cause = exception,
        )

        // langchain4j's own typed auth error (confirmed in production/local logs — thrown with
        // a blank message by design; the real HTTP detail lives outside getMessage()). Without
        // this branch it fell through matchByMessage with an empty combinedMessage (every
        // message in the chain blank) straight into the generic SystemException/"system_error"
        // bucket, instead of the correct "auth_error" classification.
        is LcAuthenticationException -> AuthenticationException(cause = exception)

        // InternalServerException (HTTP 5xx) — sub-classify by message content:
        //   • local-server crash patterns (Ollama/LMStudio/etc.) → LocalServerException (non-retryable)
        //   • everything else (remote overload, 529, 503, etc.) → RemoteServerException (transient)
        is InternalServerException -> {
            val msg = exception.message.orEmpty()
            if (isLocalServerMessage(msg)) {
                LocalServerException(details = msg.take(300), cause = exception)
            } else {
                RemoteServerException(details = msg, provider = providerName, cause = exception)
            }
        }

        // An attachment file could not be saved (e.g. source file went missing before it
        // could be copied, or an I/O error occurred during copy). See AttachmentStorageManager.
        is AttachmentStorageException -> AttachmentException(
            details = exception.message.orEmpty(),
            cause = exception,
        )

        // Attachment exceeds the configured maximum file size. Preserve the formatted
        // size detail rather than falling back to the generic exception message.
        is FileSizeExceededException -> AttachmentException(
            details = "File is too large (${formatFileSize(exception.fileSize)}). " +
                "Maximum allowed size is ${formatFileSize(exception.maxAllowedSize)}.",
            cause = exception,
        )

        // Add more type-based matches as needed
        else -> null
    }

    /**
     * Try to match by message patterns across all messages in the exception chain.
     *
     * @param messages All messages from the exception chain
     * @param rootCause The root cause exception to use in the created AskimoException
     * @param providerName Display name of the active provider (e.g. "Gemini"), or null if unknown
     * @return An AskimoException based on message pattern matching
     */
    private fun matchByMessage(
        messages: Set<String>,
        rootCause: Throwable,
        providerName: String?,
    ): AskimoException {
        val combinedMessage = messages.joinToString(" | ")

        return when {
            // Tool-calling round-trip cap exceeded — the model looped on tool calls (or the
            // task genuinely needed more round trips) than the configured
            // `maxToolCallingRoundTrips` limit allows. Fixable by the user in
            // Settings > Advanced, so checked before the generic system-error fallback.
            combinedMessage.contains("exceeded", ignoreCase = true) &&
                combinedMessage.contains("tool calling round trip", ignoreCase = true) ->
                MaxToolCallingRoundTripsExceededException(cause = rootCause)

            // Local AI server internal error – process crashed, model failed to load, etc.
            // Covers Ollama, Docker AI, LocalAI, LMStudio, and any OpenAI-compatible local backend.
            combinedMessage.contains("process has terminated", ignoreCase = true) ||
                combinedMessage.contains("llama-server", ignoreCase = true) ||
                combinedMessage.contains("llama_model_loader", ignoreCase = true) ||
                combinedMessage.contains("error loading model", ignoreCase = true) ||
                (combinedMessage.contains("api_error", ignoreCase = true) && combinedMessage.contains("exit status", ignoreCase = true)) ->
                LocalServerException(details = combinedMessage.take(300), cause = rootCause)

            // Remote AI provider returned a transient server-side error (HTTP 5xx).
            // Covers 503 Service Unavailable, 529 Overloaded, and similar temporary outages.
            combinedMessage.contains("overloaded", ignoreCase = true) ||
                combinedMessage.contains("529", ignoreCase = true) ||
                combinedMessage.contains("503", ignoreCase = true) ||
                combinedMessage.contains("service unavailable", ignoreCase = true) ||
                combinedMessage.contains("temporarily unavailable", ignoreCase = true) ||
                combinedMessage.contains("server is busy", ignoreCase = true) ||
                combinedMessage.contains("server is currently processing", ignoreCase = true) ->
                RemoteServerException(details = combinedMessage.take(300), provider = providerName, cause = rootCause)

            // Network connectivity issues. "Broken pipe"/"Connection reset" cover a
            // mid-stream socket drop (app backgrounded, Wi-Fi/VPN blip, OS network-suspend)
            // rather than a failed initial connect — same user-facing remedy (retry), so they
            // share this bucket instead of falling through to the generic SystemException below.
            combinedMessage.contains("Connection refused", ignoreCase = true) ||
                combinedMessage.contains("Network is unreachable", ignoreCase = true) ||
                combinedMessage.contains("Connection timeout", ignoreCase = true) ||
                combinedMessage.contains("Failed to connect", ignoreCase = true) ||
                combinedMessage.contains("ConnectException", ignoreCase = true) ||
                combinedMessage.contains("Broken pipe", ignoreCase = true) ||
                combinedMessage.contains("Connection reset", ignoreCase = true) ->
                NetworkException(cause = rootCause)

            // Authentication issues
            combinedMessage.contains("api key", ignoreCase = true) ||
                combinedMessage.contains("authentication", ignoreCase = true) ||
                combinedMessage.contains("unauthorized", ignoreCase = true) ||
                combinedMessage.contains("invalid API key", ignoreCase = true) ||
                combinedMessage.contains("Incorrect API key", ignoreCase = true) ||
                combinedMessage.contains("invalid_api_key", ignoreCase = true) ||
                combinedMessage.contains("401", ignoreCase = true) ->
                AuthenticationException(cause = rootCause)

            // Model configuration issues
            combinedMessage.contains("model is required", ignoreCase = true) ||
                combinedMessage.contains("No model provided", ignoreCase = true) ||
                combinedMessage.contains("model not found", ignoreCase = true) ||
                combinedMessage.contains("invalid model", ignoreCase = true) ||
                combinedMessage.contains("does not exist", ignoreCase = true) ->
                ModelNotFoundChatException(
                    model = extractModelName(combinedMessage),
                    provider = providerName,
                    cause = rootCause,
                )

            // Rate limiting
            combinedMessage.contains("rate limit", ignoreCase = true) ||
                combinedMessage.contains("quota exceeded", ignoreCase = true) ||
                combinedMessage.contains("too many requests", ignoreCase = true) ||
                combinedMessage.contains("429", ignoreCase = true) ->
                RateLimitException(provider = providerName, cause = rootCause)

            // Timeout
            combinedMessage.contains("timeout", ignoreCase = true) ||
                combinedMessage.contains("timed out", ignoreCase = true) ->
                TimeoutException(
                    timeoutSeconds = AppConfig.models.requestTimeoutInSeconds.toInt(),
                    provider = providerName,
                    cause = rootCause,
                )

            // Insufficient credits
            combinedMessage.contains("credit balance is too low", ignoreCase = true) ||
                combinedMessage.contains("insufficient_funds", ignoreCase = true) ||
                combinedMessage.contains("billing", ignoreCase = true) ||
                combinedMessage.contains("upgrade or purchase credits", ignoreCase = true) ->
                InsufficientCreditsException(provider = providerName, cause = rootCause)

            // Unsupported sampling parameters — some models (esp. reasoning models) reject
            // temperature/top_p entirely. Checked before the generic 400 bucket below.
            (
                combinedMessage.contains("temperature", ignoreCase = true) ||
                    combinedMessage.contains("top_p", ignoreCase = true) ||
                    combinedMessage.contains("topP", ignoreCase = true)
                ) && (
                combinedMessage.contains("does not support", ignoreCase = true) ||
                    combinedMessage.contains("not supported", ignoreCase = true) ||
                    combinedMessage.contains("unsupported", ignoreCase = true) ||
                    combinedMessage.contains("unsupported value", ignoreCase = true) ||
                    combinedMessage.contains("cannot both be specified", ignoreCase = true)
                ) ->
                UnsupportedSamplingException(cause = rootCause)

            // Context window exceeded (checked before generic 400 to avoid misclassification).
            // Reuses the exact same pattern as `Throwable.isContextLengthError()` (the outer
            // context-retry loop in ChatClientExtensions) so the two never drift apart.
            isContextLengthMessage(combinedMessage) ->
                ContextLengthException(cause = rootCause)

            // Malformed/hallucinated tool call — the model streamed a tool_calls entry whose
            // name/arguments never got populated. This is an AI-side glitch, not an Askimo bug.
            // Checked before the generic "invalid request"/400 bucket below.
            combinedMessage.contains("ToolExecutionRequest", ignoreCase = true) &&
                (
                    combinedMessage.contains("must be provided", ignoreCase = true) ||
                        combinedMessage.contains("must not be blank", ignoreCase = true)
                    ) ->
                MalformedToolCallException(cause = rootCause)

            // Model doesn't support multimodal (image/file) input — common with OpenAI-compatible
            // local/self-hosted servers (LM Studio, LocalAI, vLLM, etc.) when the user attaches an
            // image/file to a text-only model. Checked before the generic 400 bucket. Own message
            // key keeps the translated guidance sentence out of every locale; details carries the
            // raw provider message as-is (no authored per-provider copy).
            combinedMessage.contains("multimodal", ignoreCase = true) &&
                (
                    combinedMessage.contains("does not support", ignoreCase = true) ||
                        combinedMessage.contains("not support", ignoreCase = true) ||
                        combinedMessage.contains("unsupported", ignoreCase = true)
                    ) ->
                MultimodalNotSupportedException(details = combinedMessage.take(300), cause = rootCause)

            // Invalid request
            combinedMessage.contains("400", ignoreCase = true) ||
                combinedMessage.contains("bad request", ignoreCase = true) ||
                combinedMessage.contains("invalid request", ignoreCase = true) ||
                combinedMessage.contains("malformed", ignoreCase = true) ->
                InvalidRequestException(
                    details = combinedMessage,
                    cause = rootCause,
                )

            // Unknown error: System error (contact support)
            else -> {
                log.error("Unmapped exception chain: ${rootCause.javaClass.simpleName}", rootCause)
                SystemException(
                    message = "${rootCause.javaClass.simpleName}: ${rootCause.message ?: "Unknown"}",
                    cause = rootCause,
                )
            }
        }
    }
}
