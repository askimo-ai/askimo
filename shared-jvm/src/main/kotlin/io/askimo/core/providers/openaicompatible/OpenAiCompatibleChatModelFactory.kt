/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.openaicompatible

import dev.langchain4j.memory.ChatMemory
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.image.ImageModel
import dev.langchain4j.model.openai.OpenAiEmbeddingModel.OpenAiEmbeddingModelBuilder
import dev.langchain4j.model.openai.OpenAiImageModel
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.service.AiServices
import dev.langchain4j.service.tool.ToolProvider
import io.askimo.core.config.AppConfig
import io.askimo.core.context.AppContext
import io.askimo.core.context.ExecutionMode
import io.askimo.core.logging.logger
import io.askimo.core.providers.AiServiceBuilder
import io.askimo.core.providers.ChatClient
import io.askimo.core.providers.ChatModelFactory
import io.askimo.core.providers.HasBaseUrl
import io.askimo.core.providers.ModelCapabilitiesCache
import io.askimo.core.providers.ModelDTO
import io.askimo.core.providers.ProviderModelUtils
import io.askimo.core.providers.ProviderSettings
import io.askimo.core.providers.runAsBackgroundProbe
import io.askimo.core.telemetry.TelemetryChatModelListener
import io.askimo.core.util.createJdkHttpClientBuilder
import io.askimo.core.util.toJdkVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Abstract base factory for all OpenAI-compatible API providers.
 *
 * Subclasses must implement [getProvider] and [io.askimo.core.providers.ChatModelFactory.defaultSettings].
 * The [apiDelegate] selects which OpenAI API surface is used ([ResponsesApiDelegate] for
 * `/v1/responses`, [CompletionsApiDelegate] for
 * `/v1/chat/completions`) and owns `probeThinkingSupport`.
 * HTTP version is declared per-provider via [io.askimo.core.providers.ProviderSettings.httpVersion].
 *
 * @param T Provider-specific settings. Must implement both [io.askimo.core.providers.ProviderSettings] and [io.askimo.core.providers.HasBaseUrl].
 * @param apiDelegate Strategy that builds models and probes thinking support. Defaults to
 * [ResponsesApiDelegate]; pass [CompletionsApiDelegate]
 * for providers that target `/v1/chat/completions`.
 */
abstract class OpenAiCompatibleChatModelFactory<T>(
    protected val apiDelegate: OpenAiApiDelegate = ResponsesApiDelegate(),
) : ChatModelFactory<T>
    where T : ProviderSettings, T : HasBaseUrl {

    /**
     * Logger named after the concrete subclass so log output identifies the right factory.
     * Resolved at construction time using the runtime class.
     */
    protected val log = logger<OpenAiCompatibleChatModelFactory<*>>()

    // ── Template-method hooks ──────────────────────────────────────────────────

    /**
     * Returns the API key sent in every HTTP request to this provider.
     *
     * Local providers (Ollama, LocalAI, and OpenAI-compatible templates like LM Studio, Docker AI)
     * don't require a real key but
     * include one as a placeholder to satisfy defensive null/blank checks in certain server
     * implementations. The default value `"not-needed"` is safe for all such servers.
     *
     * Cloud providers (OpenAI-compatible with auth, xAI/Grok) override this to return the
     * real key from [settings].
     */
    protected open fun resolveApiKey(settings: T): String = "not-needed"

    /**
     * Fallback model name used for the secondary/utility model when no explicit utility model
     * is configured in [AppConfig].
     *
     * Defaults to [ProviderSettings.defaultModel]. Override for providers where the active
     * model is tracked elsewhere (e.g., OpenAI-compatible template instances read from AppContext.params.model).
     */
    protected open fun utilityModelFallback(settings: T): String = settings.defaultModel

    /**
     * Guards the model-list fetch in [availableModels].
     *
     * Return `false` to skip the HTTP call and return an empty list immediately.
     * Use this when a prerequisite (e.g., base URL or API key) is not yet configured.
     */
    protected open fun canFetchModels(settings: T): Boolean = true

    /**
     * Template method for embedding model availability verification.
     *
     * **Local providers** (Ollama, LocalAI, and OpenAI-compatible templates) override this to call
     * [io.askimo.core.providers.ensureLocalEmbeddingModelAvailable], which verifies the server is reachable and the
     * requested model is pulled/available.
     *
     * **Remote / cloud providers** leave this as a no-op — the embedding endpoint is assumed
     * to be available whenever the credentials are valid.
     */
    protected open fun checkEmbeddingAvailability(baseUrl: String, modelName: String) { /* no-op for remote providers */ }

    /**
     * Hook to apply additional configuration to the [OpenAiEmbeddingModelBuilder] before [build].
     *
     * The default is an identity transform (no changes).
     * Override when the provider needs extra builder settings for embeddings.
     */
    protected open fun customizeEmbeddingBuilder(
        settings: T,
        builder: OpenAiEmbeddingModelBuilder,
    ): OpenAiEmbeddingModelBuilder = builder

    /**
     * Delegates thinking-support probing to [apiDelegate].
     * [CompletionsApiDelegate] returns `false`
     * immediately; [ResponsesApiDelegate] fires a live HTTP probe.
     * Result is cached by the calling [create] method.
     */
    protected open fun probeThinkingSupport(settings: T): Boolean = apiDelegate.probeThinkingSupport(
        baseUrl = settings.baseUrl,
        apiKey = resolveApiKey(settings),
        modelName = settings.defaultModel,
        httpClientBuilder = createJdkHttpClientBuilder(settings.baseUrl, settings.httpVersion),
        log = log,
    )

    // probeContextSize() intentionally not overridden here — returns null (interface default).
    // OpenAI-compatible providers do not reliably expose context_window via their API.
    // The UI chip shows "?" until a context-length error fires reduceContextSize().
    // Ollama overrides this with the native /api/show probe.

    // ── Shared helpers ─────────────────────────────────────────────────────────

    /** Provider key recorded in telemetry/analytics for models built from [settings]. Override to report a more specific key than [getProvider]. */
    protected open fun telemetryProviderKey(settings: T): String = getProvider().providerKey()

    /**
     * Creates the [TelemetryChatModelListener] attached to every model built by this factory.
     */
    protected open fun createTelemetryListener(settings: T): TelemetryChatModelListener = TelemetryChatModelListener(AppContext.getInstance().telemetry, telemetryProviderKey(settings))

    // ── ChatModelFactory implementation ────────────────────────────────────────

    override fun availableModels(settings: T): List<ModelDTO> {
        if (!canFetchModels(settings)) return emptyList()
        return ProviderModelUtils.fetchModels(
            apiKey = resolveApiKey(settings),
            url = "${settings.baseUrl.trimEnd('/')}/models",
            providerName = getProvider(),
            httpVersion = settings.httpVersion.toJdkVersion(),
        ).map { ModelDTO.of(getProvider(), it) }
    }

    override fun create(
        sessionId: String?,
        settings: T,
        toolProvider: ToolProvider?,
        retriever: ContentRetriever?,
        executionMode: ExecutionMode,
        chatMemory: ChatMemory?,
    ): ChatClient {
        // Probe thinking support once — result is persisted in ModelCapabilitiesCache
        if (!ModelCapabilitiesCache.hasTestedThinkingSupport(getProvider(), settings.defaultModel)) {
            val supportsThinking = probeThinkingSupport(settings)
            ModelCapabilitiesCache.setThinkingSupport(getProvider(), settings.defaultModel, supportsThinking)
        }

        // Create streaming model once — reused for both the tool probe and the real client
        val streamingModel = createStreamingModel(settings)

        // Probe tool support once — run async so it never blocks the caller.
        // Optimistically mark as true (supported) so tools are available immediately;
        // the background probe will call setToolSupport() with the real result,
        // which fires ToolSupportDetectedEvent so the UI reacts if the model rejects tools.
        if (executionMode.isToolEnabled() &&
            !ModelCapabilitiesCache.hasTestedToolSupport(getProvider(), settings.defaultModel)
        ) {
            ModelCapabilitiesCache.setToolSupport(getProvider(), settings.defaultModel, true)
            val provider = getProvider()
            val modelName = settings.defaultModel
            CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                runAsBackgroundProbe(sessionId, settings.baseUrl, AppConfig.models.requestTimeoutInSeconds.seconds) {
                    val supportsTools = probeToolSupport(modelName, streamingModel, executionMode)
                    ModelCapabilitiesCache.setToolSupport(provider, modelName, supportsTools)
                }
            }
        }

        // Probe image generation capability once — run async so it never blocks the caller.
        // Optimistically mark as false (not supported) so the UI is usable immediately;
        // the background probe will call setImageSupport() again with the real result,
        // which fires ImageCapabilityDetectedEvent so the UI reacts without a restart.
        if (!ModelCapabilitiesCache.hasTestedImageSupport(getProvider(), settings.defaultModel)) {
            ModelCapabilitiesCache.setImageSupport(getProvider(), settings.defaultModel, false)
            val provider = getProvider()
            val modelName = settings.defaultModel
            CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                runAsBackgroundProbe(sessionId, settings.baseUrl, AppConfig.models.requestTimeoutInSeconds.seconds) {
                    val supportsImage = probeImageCapability(provider, modelName, streamingModel)
                    ModelCapabilitiesCache.setImageSupport(provider, modelName, supportsImage)
                }
            }
        }

        // Probe the real context-window size once — run async so it never blocks the caller.
        // Until the probe resolves the UI shows "?" (isContextSizeLearned = false).
        // On success the cache is updated and the memory chip re-renders with a real %.
        val modelKey = ModelCapabilitiesCache.modelKey(getProvider(), settings.defaultModel)
        if (!ModelCapabilitiesCache.isContextSizeLearned(modelKey)) {
            CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                runAsBackgroundProbe(sessionId, settings.baseUrl, AppConfig.models.requestTimeoutInSeconds.seconds) {
                    probeContextSize(settings)?.let { size ->
                        ModelCapabilitiesCache.setContextSize(modelKey, size)
                    }
                }
            }
        }

        return AiServiceBuilder.buildChatClient(
            sessionId = sessionId,
            settings = settings,
            provider = getProvider(),
            chatModel = streamingModel,
            secondaryChatModel = createSecondaryModel(settings),
            chatMemory = chatMemory,
            toolProvider = toolProvider,
            retriever = retriever,
        )
    }

    override fun createStreamingModel(settings: T): StreamingChatModel {
        val listener = createTelemetryListener(settings)
        return apiDelegate.createStreamingModel(
            baseUrl = settings.baseUrl,
            apiKey = resolveApiKey(settings),
            modelName = settings.defaultModel,
            httpClientBuilder = createJdkHttpClientBuilder(settings.baseUrl, settings.httpVersion),
            listener = listener,
            provider = getProvider(),
        )
    }

    override fun createSecondaryModel(settings: T): ChatModel {
        val listener = createTelemetryListener(settings)
        val modelName = settings.utilityModel.ifBlank { utilityModelFallback(settings) }
        return apiDelegate.createSecondaryModel(
            baseUrl = settings.baseUrl,
            apiKey = resolveApiKey(settings),
            modelName = modelName,
            httpClientBuilder = createJdkHttpClientBuilder(settings.baseUrl, settings.httpVersion),
            listener = listener,
        )
    }

    override fun createModel(settings: T): ChatModel {
        val listener = createTelemetryListener(settings)
        return apiDelegate.createModel(
            baseUrl = settings.baseUrl,
            apiKey = resolveApiKey(settings),
            modelName = settings.defaultModel,
            httpClientBuilder = createJdkHttpClientBuilder(settings.baseUrl, settings.httpVersion),
            listener = listener,
            provider = getProvider(),
        )
    }

    override fun createImageModel(settings: T): ImageModel = OpenAiImageModel.builder()
        .baseUrl(settings.baseUrl)
        .apiKey(resolveApiKey(settings))
        .modelName(settings.imageModel)
        .httpClientBuilder(createJdkHttpClientBuilder(settings.baseUrl, settings.httpVersion))
        // Explicit — see CompletionsApiDelegate's doc: langchain4j defaults its own internal
        // timeout to 15s/60s whenever this isn't set, silently overriding httpClientBuilder's
        // configured readTimeout.
        .timeout(Duration.ofSeconds(AppConfig.models.requestTimeoutInSeconds))
        .build()

    override fun createUtilityClient(settings: T): ChatClient = AiServices.builder(ChatClient::class.java)
        .chatModel(createSecondaryModel(settings))
        .build()

    override fun supportsEmbedding(): Boolean = true

    override fun createEmbeddingModel(settings: T): EmbeddingModel {
        val baseUrl = settings.baseUrl.removeSuffix("/")
        val modelName = settings.embeddingModel
        check(modelName.isNotBlank()) {
            "No embedding model is configured for ${getProvider().name}. " +
                "Go to Settings > AI Provider and select an embedding model under the provider configuration card."
        }
        checkEmbeddingAvailability(baseUrl, modelName)
        return customizeEmbeddingBuilder(
            settings,
            OpenAiEmbeddingModelBuilder()
                .apiKey("not-needed")
                .baseUrl(baseUrl)
                .httpClientBuilder(createJdkHttpClientBuilder(baseUrl, settings.httpVersion))
                .modelName(modelName)
                // See createImageModel's doc for why this must be explicit.
                .timeout(Duration.ofSeconds(AppConfig.models.requestTimeoutInSeconds)),
        ).build()
    }
}
