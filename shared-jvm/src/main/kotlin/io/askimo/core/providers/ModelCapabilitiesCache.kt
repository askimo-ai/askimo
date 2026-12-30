/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ImageCapabilityDetectedEvent
import io.askimo.core.event.internal.ThinkingSupportDetectedEvent
import io.askimo.core.event.internal.ToolSupportDetectedEvent
import io.askimo.core.event.system.InvalidateCacheEvent
import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.JsonUtils
import io.askimo.core.util.JsonUtils.prettyJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Tracks learned model capabilities with file-based persistence.
 * Model capabilities are learned at runtime and stored separately from user configuration.
 *
 * Cache file location: ~/.askimo/model-capabilities-cache.json
 */
object ModelCapabilitiesCache {
    private val cache = ConcurrentHashMap<String, ModelCapabilities>()
    private val cacheFile: Path = AskimoHome.base().resolve("model-capabilities-cache.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Binary search reduction - halve the context size each time for fast convergence
    private const val REDUCTION_FACTOR = 0.5

    // Provider-specific defaults
    private val PROVIDER_DEFAULTS: Map<ModelProvider, ModelCapabilities> = mapOf(
        ModelProvider.ANTHROPIC to ModelCapabilities(
            contextSize = 1_048_576,
            areToolsSupported = null, // Not tested yet
            isVisionSupported = null,
            isStreamingSupported = true,
            reasoningLevel = ReasoningEffort.MEDIUM,
        ),
        ModelProvider.GEMINI to ModelCapabilities(
            contextSize = 1_048_576,
            areToolsSupported = null,
            isVisionSupported = null,
            isStreamingSupported = true,
            reasoningLevel = ReasoningEffort.MEDIUM,
        ),
        ModelProvider.OPENAI to ModelCapabilities(
            contextSize = 1_048_576,
            areToolsSupported = null,
            isVisionSupported = null,
            isStreamingSupported = true,
            reasoningLevel = ReasoningEffort.MEDIUM,
        ),
        ModelProvider.XAI to ModelCapabilities(
            contextSize = 1_048_576,
            areToolsSupported = null,
            isVisionSupported = null,
            isStreamingSupported = true,
            reasoningLevel = ReasoningEffort.MEDIUM,
        ),
    )

    // Fallback default for unknown providers
    private val FALLBACK_DEFAULT = ModelCapabilities(
        contextSize = 131_072,
        areToolsSupported = null,
        isVisionSupported = null,
        isStreamingSupported = true,
        reasoningLevel = ReasoningEffort.MEDIUM,
    )

    private val log = logger<ModelCapabilitiesCache>()

    init {
        loadFromFile()

        // Listen for cache invalidation events
        scope.launch {
            EventBus.internalEvents.collect { event ->
                if (event is InvalidateCacheEvent) {
                    invalidateCache()
                }
            }
        }
    }

    /**
     * Get the capabilities for a given model key.
     * Returns cached capabilities if available, otherwise returns provider-specific default.
     *
     * @param modelKey The model key in format "provider:model"
     * @return The model capabilities
     */
    fun get(modelKey: String): ModelCapabilities {
        // Check cache first
        cache[modelKey]?.let { return it }

        // Extract provider from modelKey
        val provider = modelKey.substringBefore(":")
            .let { providerKey ->
                ModelProvider.entries.find { it.providerKey() == providerKey }
            }

        return PROVIDER_DEFAULTS[provider] ?: FALLBACK_DEFAULT
    }

    /**
     * Update specific capabilities for a model.
     *
     * @param modelKey The model key in format "provider:model"
     * @param update Lambda to modify capabilities
     */
    fun update(modelKey: String, update: (ModelCapabilities) -> ModelCapabilities) {
        val current = get(modelKey)
        val updated = update(current)
        cache[modelKey] = updated
        saveToFile()
    }

    /**
     * Reduce the context size using binary search (halve the size).
     *
     * @param modelKey The model key in format "provider:model"
     * @param currentSize The current context size that was exceeded
     * @return The new reduced context size
     */
    fun reduceContextSize(modelKey: String, currentSize: Int): Int {
        val newSize = (currentSize * REDUCTION_FACTOR).toInt().coerceAtLeast(4096)

        update(modelKey) { it.copy(contextSize = newSize, isContextSizeLearned = true) }

        log.info("Reduced context size for $modelKey: $currentSize → $newSize tokens (binary search)")
        return newSize
    }

    /**
     * Mark that a model supports tools.
     */
    fun markSupportsTools(modelKey: String, supports: Boolean = true) {
        update(modelKey) { it.copy(areToolsSupported = supports) }
        log.info("Updated tool support for $modelKey: $supports")
    }

    /**
     * Mark that a model supports vision.
     */
    fun markSupportsVision(modelKey: String, supports: Boolean = true) {
        update(modelKey) { it.copy(isVisionSupported = supports) }
        log.info("Updated vision support for $modelKey: $supports")
    }

    /**
     * Check if a model supports tool calling.
     * Returns false if not yet tested (null), indicating the client should test.
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return true if tested and supports tools, false if tested and doesn't support OR not yet tested
     */
    fun supportsTools(provider: ModelProvider, model: String): Boolean {
        val modelKey = modelKey(provider, model)
        return get(modelKey).areToolsSupported == true // null means not tested yet, return false
    }

    /**
     * Check if tool support has been tested for a model.
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return true if tested (value is true or false), false if not yet tested (null)
     */
    fun hasTestedToolSupport(provider: ModelProvider, model: String): Boolean {
        val modelKey = modelKey(provider, model)
        return get(modelKey).areToolsSupported != null
    }

    /**
     * Check if reasoning support has been tested (alias for thinking support test state).
     */
    fun hasTestedReasoningSupport(provider: ModelProvider, model: String): Boolean = hasTestedThinkingSupport(provider, model)

    /**
     * Check if a model supports sampling parameters (temperature, topP).
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return true if the model supports sampling parameters, false otherwise
     */
    fun supportsSampling(provider: ModelProvider, model: String): Boolean {
        val modelKey = modelKey(provider, model)
        return get(modelKey).isSamplingSupported
    }

    /**
     * Check if a model supports thinking (extended reasoning).
     * Returns false if not yet tested (null).
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return true if tested and supports thinking, false if tested and doesn't support OR not yet tested
     */
    fun supportsThinking(provider: ModelProvider, model: String): Boolean {
        val modelKey = modelKey(provider, model)
        return get(modelKey).isThinkingSupported == true // null means not tested yet, return false
    }

    /**
     * Check if thinking support has been tested for a model.
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return true if tested (value is true or false), false if not yet tested (null)
     */
    fun hasTestedThinkingSupport(provider: ModelProvider, model: String): Boolean {
        val modelKey = modelKey(provider, model)
        return get(modelKey).isThinkingSupported != null
    }

    /**
     * Update the cache with tool support information.
     * Typically called after:
     * - Successfully using tools with a model (supported = true)
     * - Getting API error about unsupported tools (supported = false)
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @param supported Whether the model supports tool calling
     */
    fun setToolSupport(provider: ModelProvider, model: String, supported: Boolean) {
        if (model.isBlank()) {
            log.warn("Cannot set tool support for empty model name (provider: ${provider.providerKey()})")
            return
        }
        val modelKey = modelKey(provider, model)
        update(modelKey) { it.copy(areToolsSupported = supported) }
        log.debug("Updated tool support for $modelKey: $supported")
        // Broadcast so UI components (e.g. ChatInputField) can reactively update
        EventBus.post(ToolSupportDetectedEvent(provider = provider, model = model, areToolsSupported = supported))
    }

    /**
     * Update the cache with sampling support information.
     * Typically called after:
     * - Successfully using sampling params with a model (supported = true)
     * - Getting API error about unsupported params (supported = false)
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @param supported Whether the model supports sampling parameters
     */
    fun setSamplingSupport(provider: ModelProvider, model: String, supported: Boolean) {
        if (model.isBlank()) {
            log.warn("Cannot set sampling support for empty model name (provider: ${provider.providerKey()})")
            return
        }
        val modelKey = modelKey(provider, model)
        update(modelKey) { it.copy(isSamplingSupported = supported) }
        log.debug("Updated sampling support for $modelKey: $supported")
    }

    /**
     * Update the cache with thinking support information.
     * Typically called after:
     * - Successfully using thinking with a model (supported = true)
     * - Getting API error about unsupported thinking (supported = false)
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @param supported Whether the model supports thinking
     */
    fun setThinkingSupport(provider: ModelProvider, model: String, supported: Boolean) {
        if (model.isBlank()) {
            log.warn("Cannot set thinking support for empty model name (provider: ${provider.providerKey()})")
            return
        }
        val modelKey = modelKey(provider, model)
        update(modelKey) { it.copy(isThinkingSupported = supported) }
        log.debug("Updated thinking support for $modelKey: $supported")
        // Broadcast so UI components (e.g. ChatInputField) can reactively update
        EventBus.post(ThinkingSupportDetectedEvent(provider = provider, model = model, isThinkingSupported = supported))
    }

    /**
     * Check if a model supports native image generation (in-chat).
     * Returns false if not yet tested (null), indicating the client should test.
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return true if native image generation supported, false if explicit toggle required OR not yet tested
     */
    fun supportsImage(provider: ModelProvider, model: String): Boolean {
        val modelKey = modelKey(provider, model)
        return get(modelKey).isImageSupported == true // null means not tested yet, return false
    }

    /**
     * Check if image support has been tested for a model.
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return true if tested (value is true or false), false if not yet tested (null)
     */
    fun hasTestedImageSupport(provider: ModelProvider, model: String): Boolean {
        val modelKey = modelKey(provider, model)
        return get(modelKey).isImageSupported != null
    }

    /**
     * Update the cache with image generation support information.
     * Typically called after probing:
     * - Successfully generating image directly in model (supported = true)
     * - Getting API error about unsupported generation (supported = false)
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @param supportsNativeImage true = native in-chat generation, false = requires explicit toggle
     */
    fun setImageSupport(provider: ModelProvider, model: String, supportsNativeImage: Boolean) {
        if (model.isBlank()) {
            log.warn("Cannot set image support for empty model name (provider: ${provider.providerKey()})")
            return
        }
        val modelKey = modelKey(provider, model)
        update(modelKey) { it.copy(isImageSupported = supportsNativeImage) }
        log.debug("Updated image support for $modelKey: $supportsNativeImage (native=$supportsNativeImage)")
        // Broadcast so UI components (e.g. ChatInputField) can reactively update
        EventBus.post(ImageCapabilityDetectedEvent(provider = provider, model = model, isNativeImageSupported = supportsNativeImage))
    }

    /**
     * Get the reasoning effort level for a model.
     * Returns the cached reasoning level, or MEDIUM if not yet set.
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @return The reasoning effort level
     */
    fun getReasoningLevel(provider: ModelProvider, model: String): ReasoningEffort {
        val modelKey = modelKey(provider, model)
        return get(modelKey).reasoningLevel
    }

    /**
     * Set the reasoning effort level for a model.
     * Typically called after user configuration or model capability detection.
     *
     * @param provider The model provider
     * @param model The model name/identifier
     * @param level The reasoning effort level to set
     */
    fun setReasoningLevel(provider: ModelProvider, model: String, level: ReasoningEffort) {
        if (model.isBlank()) {
            log.warn("Cannot set reasoning level for empty model name (provider: ${provider.providerKey()})")
            return
        }
        val modelKey = modelKey(provider, model)
        update(modelKey) { it.copy(reasoningLevel = level) }
        log.debug("Updated reasoning level for {}: {}", modelKey, level)
    }

    /**
     * Create a model key from provider and model name.
     *
     * @param provider The ModelProvider enum value
     * @param model The model name (e.g., "gpt-4", "llama3")
     * @return The model key in format "provider:model"
     */
    fun modelKey(provider: ModelProvider, model: String): String = "${provider.providerKey()}:$model"

    /**
     * Clear all cached sizes (useful for testing or reset).
     */
    fun clear() {
        cache.clear()
        saveToFile()
    }

    /**
     * Removes all capability entries belonging to [provider] from the in-memory cache and
     * persists the reduced cache to disk.
     *
     * Call this when the **last** configured instance of a provider type is removed so that
     * stale probe results (thinking support, tool support, context-size reductions) are not
     * reused the next time a new instance of the same type is added.
     *
     * @param provider The provider whose cached entries should be evicted.
     */
    fun invalidateForProvider(provider: ModelProvider) {
        val prefix = "${provider.providerKey()}:"
        val removed = cache.keys.filter { it.startsWith(prefix) }
        if (removed.isEmpty()) return
        removed.forEach { cache.remove(it) }
        saveToFile()
        log.info("Evicted {} capability cache entries for provider {}", removed.size, provider.providerKey())
    }

    /**
     * Invalidate the cache by clearing all entries and deleting the cache file.
     * This is typically triggered by user action to reset cached model capabilities.
     */
    private fun invalidateCache() {
        try {
            cache.clear()
            cacheFile.deleteIfExists()
            log.info("Model capabilities cache invalidated and file deleted")
        } catch (e: Exception) {
            log.warn("Failed to invalidate model capabilities cache", e)
        }
    }

    /**
     * Returns true when the context size for [modelKey] has been learned at runtime
     * (i.e. it comes from the persistent cache file or a context-reduction cycle),
     * rather than from the hard-coded provider defaults.
     */
    fun isContextSizeLearned(modelKey: String): Boolean = get(modelKey).isContextSizeLearned

    /**
     * Store the probed context size for [modelKey] and mark it as learned.
     * Persists to the cache file so subsequent sessions use the real value immediately.
     *
     * @param modelKey The model key in format "provider:model"
     * @param size     The real context window size in tokens returned by the provider API
     */
    fun setContextSize(modelKey: String, size: Int) {
        update(modelKey) { it.copy(contextSize = size, isContextSizeLearned = true) }
        log.info("Learned context size for {}: {} tokens", modelKey, size)
    }

    private fun loadFromFile() {
        try {
            if (cacheFile.exists()) {
                val json = cacheFile.readText()
                val cacheData = JsonUtils.json.decodeFromString<CacheData>(json)
                // All entries read from disk are considered "learned" — mark them as such
                // so the UI can show a real utilisation percentage instead of "?".
                cache.putAll(cacheData.capabilities.mapValues { (_, v) -> v.copy(isContextSizeLearned = true) })
                log.info("Loaded ${cache.size} cached model capabilities from $cacheFile")
            } else {
                log.debug("No cached model capabilities found, using defaults")
            }
        } catch (e: Exception) {
            log.warn("Failed to load model capabilities cache from $cacheFile, using defaults", e)
        }
    }

    private fun saveToFile() {
        try {
            cacheFile.parent?.let { Files.createDirectories(it) }
            val data = CacheData(capabilities = cache.toMap())
            val json = prettyJson.encodeToString(data)
            cacheFile.writeText(json)
            log.debug("Saved ${cache.size} model capabilities to $cacheFile")
        } catch (e: Exception) {
            log.warn("Failed to save model capabilities cache to $cacheFile", e)
        }
    }

    @Serializable
    private data class CacheData(
        val capabilities: Map<String, ModelCapabilities>,
    )
}

/**
 * Represents the capabilities of a model that can be learned at runtime.
 *
 * Nullable Boolean fields mean:
 * - null: Not tested yet
 * - true: Tested and supported
 * - false: Tested and NOT supported
 */
@Serializable
data class ModelCapabilities(
    val contextSize: Int,
    @SerialName("supportsTools") val areToolsSupported: Boolean? = null, // null = not tested yet
    @SerialName("supportsVision") val isVisionSupported: Boolean? = null, // null = not tested yet
    @SerialName("supportsStreaming") val isStreamingSupported: Boolean = true, // Non-nullable - always known
    @SerialName("supportsSampling") val isSamplingSupported: Boolean = true, // Non-nullable - always known
    @SerialName("supportsThinking") val isThinkingSupported: Boolean? = null, // null = not tested yet
    @SerialName("supportsImage") val isImageSupported: Boolean? = null, // null = not tested yet; true = native in-chat, false = explicit toggle
    val reasoningLevel: ReasoningEffort = ReasoningEffort.MEDIUM, // Default reasoning effort
    // For future extensibility
    val customAttributes: Map<String, String> = emptyMap(),
    /**
     * Whether the context size has been learned at runtime (from the persistent cache file or a
     * context-length-exceeded reduction cycle). False means we're still using the provider
     * default, which can be wildly inaccurate for small local models.
     *
     * Not persisted to the cache file — all entries read from disk are implicitly learned.
     */
    @kotlinx.serialization.Transient
    val isContextSizeLearned: Boolean = false,
)

/**
 * Detects whether [message] indicates a context-length/token-limit error, based on common
 * phrasing used by various AI providers.
 *
 * Takes a plain `String` (not a `Throwable`) so [io.askimo.core.exception.ExceptionMapper]
 * can reuse the same pattern over its joined cause-chain message, avoiding a duplicate copy.
 */
fun isContextLengthMessage(message: String): Boolean {
    val lower = message.lowercase()
    return (
        lower.contains("context") && (
            lower.contains("length") ||
                lower.contains("limit") ||
                lower.contains("exceeded") ||
                lower.contains("too long") ||
                lower.contains("maximum context") ||
                lower.contains("token limit") ||
                lower.contains("exceed")
            )
        ) || lower.contains("413") // HTTP 413 Payload Too Large
}

/**
 * Extension function to detect if an exception is due to context length issues.
 * Checks for common error messages from various AI providers.
 */
fun Throwable.isContextLengthError(): Boolean = isContextLengthMessage(this.message.orEmpty())
