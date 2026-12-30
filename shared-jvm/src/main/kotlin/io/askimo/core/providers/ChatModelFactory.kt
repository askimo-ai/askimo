/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import dev.langchain4j.data.message.TextContent
import dev.langchain4j.exception.InvalidRequestException
import dev.langchain4j.memory.ChatMemory
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.image.ImageModel
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.service.AiServices
import dev.langchain4j.service.tool.ToolProvider
import io.askimo.core.context.ExecutionMode
import io.askimo.core.logging.Logger
import io.askimo.core.logging.logger
import io.askimo.tools.fs.LocalFsTools
import java.util.Base64

/**
 * Factory interface for creating chat model instances for a specific AI provider.
 * Each implementation corresponds to a different model provider (e.g., OpenAI, Ollama).
 *
 * @param T The specific ProviderSettings type for this factory
 */
interface ChatModelFactory<T : ProviderSettings> {
    private val log: Logger
        get() = logger<ChatModelFactory<*>>()

    /**
     * Returns a list of available models for this provider.
     *
     * Each entry carries the [ModelProvider], the [ModelDTO.modelId] sent in API requests,
     * and a human-readable [ModelDTO.displayName] for the UI.
     *
     * @param settings Provider-specific settings that may be needed to retrieve available models
     * @return List of [ModelDTO] entries that can be selected by the user
     */
    fun availableModels(settings: T): List<ModelDTO>

    /**
     * Returns the list of models suitable for use as an embedding model.
     *
     * Most providers expose embedding and chat models through the same listing endpoint,
     * so the default implementation simply narrows [availableModels] via [filterModelsForType].
     *
     * Providers whose embedding catalog lives behind a *different* endpoint from the chat
     * model catalog (e.g. OpenRouter, which serves embeddings from
     * `/api/v1/embeddings/models` rather than `/api/v1/models`) should override this to query
     * that endpoint directly instead of relying on keyword filtering.
     *
     * @param settings Provider-specific settings that may be needed to retrieve available models
     * @return List of [ModelDTO] entries suitable for embeddings
     */
    fun availableEmbeddingModels(settings: T): List<ModelDTO> = filterModelsForType(availableModels(settings), SpecialModelType.EMBEDDING)

    /**
     * Returns the provider type for this factory.
     *
     * @return The ModelProvider enum value representing this factory's provider
     */
    fun getProvider(): ModelProvider

    /**
     * Returns the default settings for this provider.
     *
     * @return Default provider-specific settings that can be used to initialize models
     */
    fun defaultSettings(): T

    /**
     * Creates a chat service instance with the specified parameters.
     *
     * @param sessionId Optional chat session id; background capability probes wait for this
     * session's first chat response before running. Pass null to run them immediately.
     * @param settings Provider-specific settings to configure the model
     * @param toolProvider Optional tool provider for providing tools to the model. If provided, the factory will integrate the tools into the model configuration. Pass null to disable tools.
     * @param retriever Optional content retriever for RAG (Retrieval-Augmented Generation).
     * If provided, the factory will create a RetrievalAugmentor internally with appropriate
     * configuration. Pass null to disable retrieval augmentation.
     * @param executionMode The execution mode indicating how the user is running the application.
     * Tools are disabled for DESKTOP mode.
     * @param chatMemory Optional chat memory for conversation context. If provided, memory will be
     * integrated into the LangChain4j AI service.
     * @return A configured ChatModel instance
     */
    fun create(
        sessionId: String? = null,
        settings: T,
        toolProvider: ToolProvider? = null,
        retriever: ContentRetriever? = null,
        executionMode: ExecutionMode,
        chatMemory: ChatMemory? = null,
    ): ChatClient

    fun createImageModel(
        settings: T,
    ): ImageModel

    /**
     * Creates a bare [StreamingChatModel] instance configured for this provider.
     * @param settings Provider-specific settings (credentials, model name, base URL, etc.)
     * @return A fully configured [StreamingChatModel] ready to be used or wrapped
     */
    fun createStreamingModel(settings: T): StreamingChatModel

    /**
     * Creates a bare [ChatModel] (non-streaming) instance configured for this provider.
     *
     * Uses the same model as [createStreamingModel] — i.e. `settings.defaultModel` with the
     * same temperature — but returns a synchronous [ChatModel] instead of a streaming one.
     * Useful when a caller needs a blocking chat call (e.g. LangChain4j components that only
     * accept [ChatModel]) without sacrificing model quality.
     *
     * Note: for lightweight classification or utility tasks, prefer [createUtilityClient] which
     * uses a cheaper secondary model where available.
     *
     * @param settings Provider-specific settings (credentials, model name, base URL, etc.)
     * @return A fully configured [ChatModel] ready to be used or wrapped
     */
    fun createModel(settings: T): ChatModel

    /**
     * Creates a lightweight secondary [ChatModel] using the provider's utility/cheap model.
     *
     * This is the non-streaming counterpart used for tasks that don't need the full frontier
     * model — e.g. RAG query compression, intent classification, session title generation.
     * For cloud providers this maps to a smaller/cheaper model (e.g. `utilityModel` from
     * AppConfig). For local providers it typically falls back to `settings.defaultModel`
     * since there is no extra cost distinction.
     *
     * @param settings Provider-specific settings (credentials, model name, base URL, etc.)
     * @return A fully configured cheap [ChatModel] ready to be used or wrapped
     */
    fun createSecondaryModel(settings: T): ChatModel

    /**
     * Returns helpful guidance text to display when no models are available for this provider.
     * Each factory can override this to provide provider-specific instructions.
     *
     * @return Help text explaining how to set up or configure the provider
     */
    fun getNoModelsHelpText(): String = "Please check your provider configuration."

    /**
     * Creates an intent classification client for RAG decisions.
     * Returns a cheap, fast model suitable for YES/NO classification.
     *
     * For cloud providers: returns a cheap model (e.g., GPT-3.5-turbo for OpenAI)
     * For local providers: returns the current model (no extra overhead)
     *
     * @param settings Provider-specific settings
     * @return ChatClient configured with a classification model
     */
    fun createUtilityClient(
        settings: T,
    ): ChatClient

    /**
     * Indicates whether this provider supports embedding models.
     * Providers that do not support embeddings (e.g., Anthropic, xAI) return false.
     */
    fun supportsEmbedding(): Boolean = false

    /**
     * Creates an embedding model for this provider.
     * Throws [UnsupportedOperationException] by default for providers that don't support embeddings.
     *
     * @param settings Provider-specific settings
     * @return Configured [EmbeddingModel] instance
     */
    fun createEmbeddingModel(settings: T): EmbeddingModel = throw UnsupportedOperationException(
        "${getProvider().name} does not support embedding models. " +
            "Please switch to a provider that supports embeddings (OpenAI, Gemini, Ollama, etc.) to use RAG features.",
    )

    /**
     * Probes whether the model supports tool calling by sending a minimal test request
     * with tools attached. Called once per model — result should be cached in
     * [ModelCapabilitiesCache] by the calling [create] implementation.
     *
     * Default implementation is generic and works for any [StreamingChatModel].
     * Override in provider-specific factories if the probe needs special handling.
     *
     * @param modelName Model name used for log messages
     * @param streamingChatModel The streaming model instance to probe
     * @param executionMode Determines which tools to attach during the probe
     * @return true if the model accepted the tool-enabled request, false otherwise
     */
    fun probeToolSupport(
        modelName: String,
        streamingChatModel: StreamingChatModel,
        executionMode: ExecutionMode,
    ): Boolean = try {
        val testClientBuilder = AiServices.builder(ChatClient::class.java)
            .streamingChatModel(streamingChatModel)

        if (executionMode.isToolEnabled()) {
            testClientBuilder.tools(LocalFsTools)
        }

        val testClient = testClientBuilder.maxToolCallingRoundTrips(1).build()
        testClient.sendStreamingMessageWithCallback(null, listOf(TextContent("Capability tool probe — reply with 'ok'.")))
        true
    } catch (e: InvalidRequestException) {
        log.warn("Model '$modelName' does not support tool calling: ${e.message ?: e.javaClass.simpleName}. Tools will be disabled")
        false
    } catch (e: Exception) {
        val errorMessage = e.message?.lowercase().orEmpty()
        val causeMessage = e.cause?.message?.lowercase().orEmpty()

        val isToolUnsupportedError =
            errorMessage.contains("does not support tool") ||
                (
                    errorMessage.contains("tool") && (
                        errorMessage.contains("not supported") ||
                            errorMessage.contains("unsupported") ||
                            errorMessage.contains("not available") ||
                            errorMessage.contains("unavailable")
                        )
                    ) ||
                causeMessage.contains("does not support tool") ||
                (
                    causeMessage.contains("tool") && (
                        causeMessage.contains("not supported") ||
                            causeMessage.contains("unsupported")
                        )
                    ) ||
                e.cause is InvalidRequestException

        if (isToolUnsupportedError) {
            log.warn("Model '$modelName' does not support tool calling: ${e.message ?: e.javaClass.simpleName}. Tools will be disabled")
        } else {
            log.warn("Error testing tool support for model '$modelName': ${e.message ?: e.javaClass.simpleName}. Assuming tools are NOT supported", e)
        }
        false
    }

    /**
     * Probes whether a model supports native image generation (in-chat).
     * Tests by asking the chat model directly to generate an image.
     *
     * - Success: Model supports native image generation (multi-modal)
     * - Failure: Model requires explicit toggle to image mode (DALL-E, Stable Diffusion, etc.)
     *
     * @param provider The model provider
     * @param modelName The model name/identifier
     * @param streamingChatModel The streaming model instance to probe
     * @return true if model supports native image generation, false otherwise
     */
    fun probeImageCapability(
        provider: ModelProvider,
        modelName: String,
        streamingChatModel: StreamingChatModel,
    ): Boolean {
        return try {
            val testClient = AiServices.builder(ChatClient::class.java)
                .streamingChatModel(streamingChatModel)
                .build()

            // Ask for a strict data URI response so plain SVG/text does not pass.
            val testPrompt =
                "Generate a tiny 64x64 PNG image of a red circle on white background. " +
                    "Return ONLY a single data URI in this exact format: data:image/png;base64,<base64>. " +
                    "Do not return SVG, markdown, code blocks, or explanations."
            val response = testClient.sendStreamingMessageWithCallback(null, listOf(TextContent(testPrompt))).trim()

            // Extract first data:image/*;base64,... token from raw or markdown text.
            val dataUriRegex = Regex("""data:image/([a-zA-Z0-9.+-]+);base64,([A-Za-z0-9+/=\r\n]+)""")
            val match = dataUriRegex.find(response)
            if (match == null) {
                log.info(
                    "Model '{}' on provider '{}' returned no valid image data URI in probe; treating as non-native image model",
                    modelName,
                    provider.providerKey(),
                )
                return false
            }

            val mimeSubtype = match.groupValues[1].lowercase()
            val base64Payload = match.groupValues[2].replace("\n", "").replace("\r", "")
            val decoded = try {
                Base64.getDecoder().decode(base64Payload)
            } catch (_: IllegalArgumentException) {
                ByteArray(0)
            }

            fun startsWith(bytes: ByteArray, signature: IntArray): Boolean = bytes.size >= signature.size && signature.indices.all { i -> bytes[i].toUByte().toInt() == signature[i] }

            // Verify real binary image signatures to avoid text-only hallucinations.
            val isSignatureMatch = when {
                mimeSubtype.contains("png") -> startsWith(decoded, intArrayOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

                mimeSubtype.contains("jpeg") || mimeSubtype.contains("jpg") -> startsWith(decoded, intArrayOf(0xFF, 0xD8, 0xFF))

                mimeSubtype.contains("gif") -> startsWith(decoded, intArrayOf(0x47, 0x49, 0x46, 0x38))

                mimeSubtype.contains("webp") ->
                    startsWith(decoded, intArrayOf(0x52, 0x49, 0x46, 0x46)) &&
                        decoded.size >= 12 &&
                        decoded[8].toUByte().toInt() == 0x57 &&
                        decoded[9].toUByte().toInt() == 0x45 &&
                        decoded[10].toUByte().toInt() == 0x42 &&
                        decoded[11].toUByte().toInt() == 0x50

                else -> false
            }

            if (isSignatureMatch) {
                log.info("Model '{}' on provider '{}' supports native in-chat image generation", modelName, provider.providerKey())
                true
            } else {
                log.info(
                    "Model '{}' on provider '{}' returned non-image/invalid binary payload in probe; treating as non-native image model",
                    modelName,
                    provider.providerKey(),
                )
                false
            }
        } catch (e: Exception) {
            // Any exception means model doesn't support native generation
            log.debug("Model '{}' on provider '{}' does not support native image generation: {}", modelName, provider.providerKey(), e.message)
            false
        }
    }

    /**
     * Probes the real context-window size from the provider's model-info API.
     *
     * Called once per model asynchronously from [create]; result is stored in
     * [ModelCapabilitiesCache] via [ModelCapabilitiesCache.setContextSize].
     *
     * Default returns `null` — no probe, keep the provider default, chip stays "?".
     * Each provider factory that supports a model-info endpoint should override this.
     *
     * @return Context window size in tokens, or `null` if the probe is not supported or fails.
     */
    fun probeContextSize(settings: T): Int? = null
}
