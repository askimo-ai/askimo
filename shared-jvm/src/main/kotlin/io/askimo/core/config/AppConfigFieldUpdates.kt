/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.config

import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.LanguageDirectiveChangedEvent
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.rag.MetadataAwareContentInjector
import io.askimo.core.security.SecureKeyManager.StorageMethod

private val log = currentFileLogger()

/** Pure per-section updates and load-time normalization for [AppConfig.updateField]. */
internal object AppConfigFieldUpdates {
    /** Applies [value] to `section.field` of [current]; null when [section] is unknown. */
    fun applyFieldUpdate(current: AppConfigData, section: String, field: String, value: Any): AppConfigData? = when (section) {
        "developer" -> current.copy(developer = updateDeveloperField(current.developer, field, value))
        "retry" -> current.copy(retry = updateRetryField(current.retry, field, value))
        "throttle" -> current.copy(throttle = updateThrottleField(current.throttle, field, value))
        "embedding" -> current.copy(embedding = updateEmbeddingField(current.embedding, field, value))
        "chat" -> current.copy(chat = updateChatField(current.chat, field, value))
        "memory" -> current.copy(memory = updateMemoryField(current.memory, field, value))
        "rag" -> current.copy(rag = updateRagField(current.rag, field, value))
        "models" -> current.copy(models = updateModelsField(current.models, field, value))
        "localLlm" -> current.copy(localLlm = updateLocalLlmField(current.localLlm, field, value))
        "proxy" -> current.copy(proxy = updateProxyField(current.proxy, field, value))
        "analytics" -> current.copy(analytics = updateAnalyticsField(current.analytics, field, value))
        "indexing" -> current.copy(indexing = updateIndexingField(current.indexing, field, value))
        "webSearch" -> current.copy(webSearch = updateWebSearchField(current.webSearch, field, value))
        "voice" -> current.copy(voice = updateVoiceField(current.voice, field, value))
        "notifications" -> current.copy(notifications = updateNotificationsField(current.notifications, field, value))
        "suggestions" -> current.copy(suggestions = updateSuggestionsField(current.suggestions, field, value))
        "editor" -> current.copy(editor = updateEditorField(current.editor, field, value))
        "gitStatus" -> current.copy(gitStatus = updateGitStatusField(current.gitStatus, field, value))
        "workspaceSearch" -> current.copy(workspaceSearch = updateWorkspaceSearchField(current.workspaceSearch, field, value))
        else -> null
    }

    /**
     * After YAML deserialization, checks whether [MemoryConfig] fields are consistent with
     * the selected [MemoryMode]. If a non-BALANCED mode is selected but all numeric fields
     * still hold the BALANCED defaults (e.g. the YAML had `null` values that Jackson defaulted),
     * the config is auto-resolved to the correct mode preset and a warning is logged.
     */
    fun normalizeMemoryConfig(memory: MemoryConfig): MemoryConfig {
        if (memory.mode == MemoryMode.BALANCED) return memory
        val balanced = MemoryConfig.BALANCED
        val isLikelyDefaulted = memory.summarizationThreshold == balanced.summarizationThreshold &&
            memory.protectedRecentTurns == balanced.protectedRecentTurns &&
            memory.summarizationPruneFraction == balanced.summarizationPruneFraction &&
            memory.maxKeyFacts == balanced.maxKeyFacts &&
            memory.maxMainTopics == balanced.maxMainTopics &&
            memory.maxSummaryLength == balanced.maxSummaryLength &&
            memory.memoryBudgetFraction == balanced.memoryBudgetFraction
        return if (isLikelyDefaulted) {
            val resolved = MemoryConfig.preset(memory.mode)
            log.warn("Memory config fields appear unset (defaulted to BALANCED) but mode=${memory.mode}. Auto-resolving to ${memory.mode} preset.")
            resolved
        } else {
            memory
        }
    }

    fun normalizeEditorConfig(config: EditorConfig): EditorConfig = config.copy(
        maxEditableFileSizeKb = config.maxEditableFileSizeKb.coerceIn(
            EditorConfig.MIN_FILE_SIZE_KB,
            EditorConfig.MAX_FILE_SIZE_KB,
        ),
        maxSyntaxHighlightFileSizeKb = config.maxSyntaxHighlightFileSizeKb.coerceIn(
            EditorConfig.MIN_FILE_SIZE_KB,
            EditorConfig.MAX_FILE_SIZE_KB,
        ),
        maxSearchMatches = config.maxSearchMatches.coerceIn(
            EditorConfig.MIN_SEARCH_MATCHES,
            EditorConfig.MAX_SEARCH_MATCHES,
        ),
        undoGroupingMillis = config.undoGroupingMillis.coerceIn(
            EditorConfig.MIN_UNDO_GROUPING_MILLIS,
            EditorConfig.MAX_UNDO_GROUPING_MILLIS,
        ),
        undoHistoryLimit = config.undoHistoryLimit.coerceIn(
            EditorConfig.MIN_UNDO_HISTORY_LIMIT,
            EditorConfig.MAX_UNDO_HISTORY_LIMIT,
        ),
        undoHistoryMaxChars = config.undoHistoryMaxChars.coerceIn(
            EditorConfig.MIN_UNDO_HISTORY_MAX_CHARS,
            EditorConfig.MAX_UNDO_HISTORY_MAX_CHARS,
        ),
        autosaveDelayMillis = config.autosaveDelayMillis.coerceIn(
            EditorConfig.MIN_AUTOSAVE_DELAY_MILLIS,
            EditorConfig.MAX_AUTOSAVE_DELAY_MILLIS,
        ),
        externalChangePollMillis = config.externalChangePollMillis.coerceIn(
            EditorConfig.MIN_EXTERNAL_CHANGE_POLL_MILLIS,
            EditorConfig.MAX_EXTERNAL_CHANGE_POLL_MILLIS,
        ),
    )

    fun updateEditorField(config: EditorConfig, field: String, value: Any): EditorConfig {
        val parsed = when (value) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        } ?: run {
            log.error("Invalid editor field value for $field: $value", null)
            return config
        }

        fun bounded(min: Int, max: Int): Int = parsed.coerceIn(min.toLong(), max.toLong()).toInt()

        return when (field) {
            "maxEditableFileSizeKb" -> config.copy(
                maxEditableFileSizeKb = bounded(EditorConfig.MIN_FILE_SIZE_KB, EditorConfig.MAX_FILE_SIZE_KB),
            )

            "maxSyntaxHighlightFileSizeKb" -> config.copy(
                maxSyntaxHighlightFileSizeKb = bounded(EditorConfig.MIN_FILE_SIZE_KB, EditorConfig.MAX_FILE_SIZE_KB),
            )

            "maxSearchMatches" -> config.copy(
                maxSearchMatches = bounded(EditorConfig.MIN_SEARCH_MATCHES, EditorConfig.MAX_SEARCH_MATCHES),
            )

            "undoGroupingMillis" -> config.copy(
                undoGroupingMillis = bounded(
                    EditorConfig.MIN_UNDO_GROUPING_MILLIS,
                    EditorConfig.MAX_UNDO_GROUPING_MILLIS,
                ),
            )

            "undoHistoryLimit" -> config.copy(
                undoHistoryLimit = bounded(EditorConfig.MIN_UNDO_HISTORY_LIMIT, EditorConfig.MAX_UNDO_HISTORY_LIMIT),
            )

            "undoHistoryMaxChars" -> config.copy(
                undoHistoryMaxChars = bounded(
                    EditorConfig.MIN_UNDO_HISTORY_MAX_CHARS,
                    EditorConfig.MAX_UNDO_HISTORY_MAX_CHARS,
                ),
            )

            "autosaveDelayMillis" -> config.copy(
                autosaveDelayMillis = bounded(
                    EditorConfig.MIN_AUTOSAVE_DELAY_MILLIS,
                    EditorConfig.MAX_AUTOSAVE_DELAY_MILLIS,
                ),
            )

            "externalChangePollMillis" -> config.copy(
                externalChangePollMillis = bounded(
                    EditorConfig.MIN_EXTERNAL_CHANGE_POLL_MILLIS,
                    EditorConfig.MAX_EXTERNAL_CHANGE_POLL_MILLIS,
                ),
            )

            else -> {
                log.error("Unknown editor field: $field", null)
                config
            }
        }
    }

    fun updateAnalyticsField(config: AnalyticsConfig, field: String, value: Any): AnalyticsConfig = when (field) {
        "opted_in" -> config.copy(isOptedIn = value as Boolean)
        "endpoint" -> config.copy(endpoint = value as String)
        else -> config
    }

    fun updateDeveloperField(config: DeveloperConfig, field: String, value: Any): DeveloperConfig = when (field) {
        "enabled" -> config.copy(isEnabled = value as Boolean)
        "active" -> config.copy(isActive = value as Boolean)
        else -> config
    }

    /** Updates a single [RetryConfig] field by name; unknown fields are ignored. */
    fun updateRetryField(config: RetryConfig, field: String, value: Any): RetryConfig = when (field) {
        "attempts" -> config.copy(attempts = value as Int)
        "baseDelayMs" -> config.copy(baseDelayMs = value as Long)
        else -> config
    }

    /** Updates a single [ThrottleConfig] field by name; unknown fields are ignored. */
    fun updateThrottleField(config: ThrottleConfig, field: String, value: Any): ThrottleConfig = when (field) {
        "perRequestSleepMs" -> config.copy(perRequestSleepMs = value as Long)
        else -> config
    }

    /** Updates a single [EmbeddingConfig] field by name; unknown fields are ignored. */
    fun updateEmbeddingField(config: EmbeddingConfig, field: String, value: Any): EmbeddingConfig = when (field) {
        "maxCharsPerChunk" -> config.copy(maxCharsPerChunk = value as Int)
        "chunkOverlap" -> config.copy(chunkOverlap = value as Int)
        else -> config
    }

    /** Updates a single [ChatConfig] field by name; locale changes also fire [LanguageDirectiveChangedEvent]. */
    fun updateChatField(config: ChatConfig, field: String, value: Any): ChatConfig = when (field) {
        "maxTokens" -> config.copy(maxTokens = value as Int)

        "defaultResponseAILocale" -> {
            val newLocale = if (value is String && value.isBlank()) null else value as? String
            EventBus.post(
                LanguageDirectiveChangedEvent(localeString = newLocale),
            )
            config.copy(defaultResponseAILocale = newLocale)
        }

        else -> config
    }

    /**
     * Updates a single [MemoryConfig] field by name. Setting `mode` swaps the entire config to
     * that mode's preset rather than mutating fields individually.
     */
    fun updateMemoryField(config: MemoryConfig, field: String, value: Any): MemoryConfig = when (field) {
        "mode" -> {
            val newMode = when (value) {
                is MemoryMode -> value
                else -> runCatching { MemoryMode.valueOf(value.toString()) }.getOrElse { config.mode }
            }
            // Swapping mode replaces the entire config with the mode's preset.
            // Individual fields can still be overridden afterwards via separate updateField calls.
            MemoryConfig.preset(newMode)
        }

        "summarizationThreshold" -> config.copy(summarizationThreshold = (value as Number).toDouble())

        "protectedRecentTurns" -> config.copy(protectedRecentTurns = (value as Number).toInt())

        "summarizationPruneFraction" -> config.copy(summarizationPruneFraction = (value as Number).toDouble())

        "maxKeyFacts" -> config.copy(maxKeyFacts = (value as Number).toInt())

        "maxMainTopics" -> config.copy(maxMainTopics = (value as Number).toInt())

        "maxSummaryLength" -> config.copy(maxSummaryLength = (value as Number).toInt())

        "memoryBudgetFraction" -> config.copy(memoryBudgetFraction = (value as Number).toDouble())

        else -> config
    }

    /** Updates a single [RagConfig] field by name; unknown fields are ignored. */
    fun updateRagField(config: RagConfig, field: String, value: Any): RagConfig = when (field) {
        "vectorSearchMaxResults" -> config.copy(vectorSearchMaxResults = value as Int)

        "vectorSearchMinScore" -> config.copy(vectorSearchMinScore = (value as Number).toDouble())

        "hybridMaxResults" -> config.copy(hybridMaxResults = value as Int)

        "rankFusionConstant" -> config.copy(rankFusionConstant = value as Int)

        "useAbsolutePathInCitations" -> config.copy(useAbsolutePathInCitations = value as Boolean)

        "citationStyle" -> {
            val newStyle = when (value) {
                is MetadataAwareContentInjector.CitationStyle -> value
                else -> runCatching { MetadataAwareContentInjector.CitationStyle.valueOf(value.toString()) }.getOrElse { config.citationStyle }
            }
            config.copy(citationStyle = newStyle)
        }

        "queryExpansionEnabled" -> config.copy(isQueryExpansionEnabled = value as Boolean)

        "queryExpansionVariants" -> config.copy(queryExpansionVariants = value as Int)

        "reranker" -> {
            val newMode = when (value) {
                is RerankerMode -> value
                else -> runCatching { RerankerMode.valueOf(value.toString()) }.getOrElse { config.reranker }
            }
            config.copy(reranker = newMode)
        }

        "diversitySelectionEnabled" -> config.copy(isDiversitySelectionEnabled = value as Boolean)

        "mmrLambda" -> config.copy(mmrLambda = (value as Number).toDouble())

        else -> config
    }

    /** Updates a single [ModelsConfig] field by name; `requestTimeoutInSeconds` is clamped to [MIN_MODEL_TIMEOUT_SECONDS]. */
    fun updateModelsField(config: ModelsConfig, field: String, value: Any): ModelsConfig {
        // Handle top-level scalar fields on ModelsConfig (no nested dot)
        if (field == "maxToolCallingRoundTrips") {
            return config.copy(
                maxToolCallingRoundTrips = value as? Int ?: value.toString().toIntOrNull() ?: config.maxToolCallingRoundTrips,
            )
        }

        if (field == "requestTimeoutInSeconds") {
            val stringValue = value as? String ?: value.toString()
            return config.copy(
                requestTimeoutInSeconds = stringValue.toLongOrNull()
                    ?.coerceAtLeast(MIN_MODEL_TIMEOUT_SECONDS)
                    ?: config.requestTimeoutInSeconds,
            )
        }

        log.error("Unknown models config path '$field'. Per-provider model fields are now configured per-instance in Settings > AI Provider.", null)
        return config
    }

    /** Updates a single [LocalLlmConfig] field by name, coercing values into safe/valid ranges where applicable. */
    fun updateLocalLlmField(config: LocalLlmConfig, field: String, value: Any): LocalLlmConfig = when (field) {
        "lastSelectedModelFileName" -> config.copy(lastSelectedModelFileName = (value as? String)?.ifBlank { null })

        "lastSelectedModelIsEmbedding" -> config.copy(isLastSelectedModelEmbedding = value as Boolean)

        "ctxSize" -> config.copy(ctxSize = (value as Int).coerceAtLeast(512))

        "nGpuLayers" -> config.copy(nGpuLayers = (value as Int).coerceAtLeast(0))

        "cacheTypeK" -> config.copy(cacheTypeK = (value as String).ifBlank { config.cacheTypeK })

        "cacheTypeV" -> config.copy(cacheTypeV = (value as String).ifBlank { config.cacheTypeV })

        "batchSize" -> config.copy(batchSize = (value as Int).coerceAtLeast(1))

        "ubatchSize" -> config.copy(ubatchSize = (value as Int).coerceAtLeast(1))

        "flashAttn" -> config.copy(isFlashAttnEnabled = value as Boolean)

        "noMmap" -> config.copy(isMmapDisabled = value as Boolean)

        "mlock" -> config.copy(isMlockEnabled = value as Boolean)

        "numParallel" -> config.copy(numParallel = (value as Int).coerceAtLeast(1))

        "contBatching" -> config.copy(isContBatchingEnabled = value as Boolean)

        "noWarmup" -> config.copy(isWarmupDisabled = value as Boolean)

        "numaMode" -> config.copy(numaMode = value as String)

        "nPredict" -> config.copy(nPredict = value as Int)

        "ropeFreqBase" -> config.copy(ropeFreqBase = value as? Double ?: (value as? Int)?.toDouble() ?: config.ropeFreqBase)

        "ropeFreqScale" -> config.copy(ropeFreqScale = value as? Double ?: (value as? Int)?.toDouble() ?: config.ropeFreqScale)

        else -> {
            log.error("Unknown localLlm field: $field", null)
            config
        }
    }

    /** Updates a single [ProxyConfig] field by name; `password` is routed through secure storage. */
    fun updateProxyField(config: ProxyConfig, field: String, value: Any): ProxyConfig = when (field) {
        "type" -> config.copy(type = if (value is String) ProxyType.valueOf(value) else value as ProxyType)

        "host" -> config.copy(host = value as String)

        "port" -> config.copy(port = value as Int)

        "username" -> config.copy(username = value as String)

        "password" -> {
            val password = value as String

            // Only store if it's an actual password (not a placeholder)
            if (ProxyConfig.isActualPassword(password)) {
                val result = ProxyConfig.setSecurePassword(config.type, password)

                when (result.method) {
                    StorageMethod.KEYCHAIN -> {
                        log.debug("Proxy password stored securely in system keychain")
                    }

                    StorageMethod.ENCRYPTED -> {
                        log.warn("Proxy password stored with encryption ({})", result.warningMessage)
                    }

                    StorageMethod.INSECURE_FALLBACK -> {
                        log.warn("⚠️ Proxy password storage: {}", result.warningMessage)
                    }
                }

                config.copy(password = ProxyConfig.getPasswordPlaceholder())
            } else if (password.isEmpty()) {
                // User explicitly cleared the field — remove the stored password too, otherwise
                // AppConfig.proxy would keep resolving the stale keychain entry.
                ProxyConfig.setSecurePassword(config.type, "")
                config.copy(password = "")
            } else {
                // Keep placeholder as-is
                config.copy(password = password)
            }
        }

        else -> {
            log.error("Unknown proxy field: $field", null)
            config
        }
    }

    /** Updates a single [IndexingConfig] field by name; unknown fields are ignored. */
    @Suppress("UNCHECKED_CAST")
    fun updateIndexingField(config: IndexingConfig, field: String, value: Any): IndexingConfig = when (field) {
        "maxFileBytes" -> config.copy(maxFileBytes = (value as Number).toLong())
        "embeddingBatchSize" -> config.copy(embeddingBatchSize = (value as Number).toInt().coerceAtLeast(1))
        "supportedExtensions" -> config.copy(supportedExtensions = value as Set<String>)
        "excludeFileNames" -> config.copy(excludeFileNames = value as Set<String>)
        "binaryExtensions" -> config.copy(binaryExtensions = value as Set<String>)
        "commonExcludes" -> config.copy(commonExcludes = value as Set<String>)
        else -> config
    }

    /** Updates a single [WebSearchConfig] field by name; API keys are routed through secure storage. */
    fun updateWebSearchField(config: WebSearchConfig, field: String, value: Any): WebSearchConfig = when (field) {
        "backend" -> config.copy(
            backend = if (value is WebSearchBackend) {
                value
            } else {
                runCatching { WebSearchBackend.valueOf(value.toString()) }.getOrElse { config.backend }
            },
        )

        "searxngEndpoint" -> config.copy(searxngEndpoint = value as String)

        "enabled" -> config.copy(isEnabled = value as Boolean)

        "braveApiKey" -> {
            val key = value as String
            when {
                WebSearchConfig.isActualKey(key) -> {
                    val result = WebSearchConfig.setSecureBraveKey(key)
                    when (result.method) {
                        StorageMethod.KEYCHAIN ->
                            log.debug("Brave Search API key stored securely in keychain")

                        StorageMethod.ENCRYPTED ->
                            log.warn("Brave Search API key stored with encryption ({})", result.warningMessage)

                        StorageMethod.INSECURE_FALLBACK ->
                            log.warn("⚠️ Brave Search API key storage: {}", result.warningMessage)
                    }
                    config.copy(braveApiKey = WebSearchConfig.getKeyPlaceholder())
                }

                key.isEmpty() -> {
                    WebSearchConfig.setSecureBraveKey("")
                    config.copy(braveApiKey = "")
                }

                else -> config.copy(braveApiKey = key)
            }
        }

        "tavilyApiKey" -> {
            val key = value as String
            when {
                WebSearchConfig.isActualKey(key) -> {
                    val result = WebSearchConfig.setSecureTavilyKey(key)
                    when (result.method) {
                        StorageMethod.KEYCHAIN ->
                            log.debug("Tavily API key stored securely in keychain")

                        StorageMethod.ENCRYPTED ->
                            log.warn("Tavily API key stored with encryption ({})", result.warningMessage)

                        StorageMethod.INSECURE_FALLBACK ->
                            log.warn("⚠️ Tavily API key storage: {}", result.warningMessage)
                    }
                    config.copy(tavilyApiKey = WebSearchConfig.getKeyPlaceholder())
                }

                key.isEmpty() -> {
                    WebSearchConfig.setSecureTavilyKey("")
                    config.copy(tavilyApiKey = "")
                }

                else -> config.copy(tavilyApiKey = key)
            }
        }

        "serplyApiKey" -> {
            val key = value as String
            when {
                WebSearchConfig.isActualKey(key) -> {
                    val result = WebSearchConfig.setSecureSerplyKey(key)
                    when (result.method) {
                        StorageMethod.KEYCHAIN ->
                            log.debug("Serply API key stored securely in keychain")

                        StorageMethod.ENCRYPTED ->
                            log.warn("Serply API key stored with encryption ({})", result.warningMessage)

                        StorageMethod.INSECURE_FALLBACK ->
                            log.warn("⚠️ Serply API key storage: {}", result.warningMessage)
                    }
                    config.copy(serplyApiKey = WebSearchConfig.getKeyPlaceholder())
                }

                key.isEmpty() -> {
                    WebSearchConfig.setSecureSerplyKey("")
                    config.copy(serplyApiKey = "")
                }

                else -> config.copy(serplyApiKey = key)
            }
        }

        else -> {
            log.error("Unknown webSearch field: $field", null)
            config
        }
    }

    /** Updates a single [VoiceConfig] field by name; `openAiApiKey` is routed through secure storage. */
    fun updateVoiceField(config: VoiceConfig, field: String, value: Any): VoiceConfig = when (field) {
        "enabled" -> config.copy(isEnabled = value as Boolean)

        "sttProvider" -> config.copy(
            sttProvider = value as? VoiceProvider ?: runCatching { VoiceProvider.valueOf(value.toString()) }.getOrElse { config.sttProvider },
        )

        "ttsProvider" -> config.copy(
            ttsProvider = value as? VoiceProvider ?: runCatching { VoiceProvider.valueOf(value.toString()) }.getOrElse { config.ttsProvider },
        )

        "sttModel" -> config.copy(sttModel = value as String)

        "ttsModel" -> config.copy(ttsModel = value as String)

        "ttsVoice" -> config.copy(ttsVoice = value as String)

        "ttsSpeed" -> {
            val parsed = value as? Double ?: (value as? Number)?.toDouble() ?: value.toString().toDoubleOrNull()
            config.copy(ttsSpeed = parsed?.takeIf { it.isFinite() }?.coerceIn(0.25, 4.0) ?: config.ttsSpeed)
        }

        "useProviderKeyForVoice" -> config.copy(useProviderKeyForVoice = value as Boolean)

        "localSttEndpoint" -> config.copy(localSttEndpoint = value as String)

        "localWhisperModelPath" -> config.copy(localWhisperModelPath = value as String)

        "whisperModelBaseUrl" -> config.copy(whisperModelBaseUrl = (value as String).trimEnd('/').ifBlank { config.whisperModelBaseUrl })

        "localTtsEndpoint" -> config.copy(localTtsEndpoint = value as String)

        "autoSendTranscript" -> config.copy(shouldAutoSendTranscript = value as Boolean)

        "autoPlayResponses" -> config.copy(shouldAutoPlayResponses = value as Boolean)

        "autoStopOnSilence" -> config.copy(shouldAutoStopOnSilence = value as Boolean)

        "autoStopSilenceDurationMs" -> {
            val parsed = value as? Long ?: (value as? Int)?.toLong() ?: value.toString().toLongOrNull()
            config.copy(autoStopSilenceDurationMs = parsed?.takeIf { it > 0 } ?: config.autoStopSilenceDurationMs)
        }

        "liveTranscriptionEnabled" -> config.copy(isLiveTranscriptionEnabled = value as Boolean)

        "openAiTtsVoices" -> {
            val voices = when (value) {
                is List<*> -> value.mapNotNull { it?.toString() }.filter { it.isNotBlank() }
                is String -> value.split(",").map { it.trim() }.filter { it.isNotBlank() }
                else -> config.openAiTtsVoices
            }
            // Never persist an empty list — that would leave the Settings UI dropdown with
            // nothing to select. Falls back to the current value instead.
            config.copy(openAiTtsVoices = voices.ifEmpty { config.openAiTtsVoices })
        }

        "ttsCacheMaxMessages" -> {
            val parsed = value as? Int ?: value.toString().toIntOrNull()
            config.copy(ttsCacheMaxMessages = parsed?.takeIf { it > 0 } ?: config.ttsCacheMaxMessages)
        }

        "ttsCacheMaxBytes" -> {
            val parsed = value as? Long ?: (value as? Int)?.toLong() ?: value.toString().toLongOrNull()
            config.copy(ttsCacheMaxBytes = parsed?.takeIf { it > 0 } ?: config.ttsCacheMaxBytes)
        }

        "openAiApiKey" -> {
            val key = value as String
            when {
                VoiceConfig.isActualKey(key) -> {
                    val result = VoiceConfig.setSecureOpenAiKey(key)
                    when (result.method) {
                        StorageMethod.KEYCHAIN ->
                            log.debug("Voice OpenAI API key stored securely in keychain")

                        StorageMethod.ENCRYPTED ->
                            log.warn("Voice OpenAI API key stored with encryption ({})", result.warningMessage)

                        StorageMethod.INSECURE_FALLBACK ->
                            log.warn("⚠️ Voice OpenAI API key storage: {}", result.warningMessage)
                    }
                    config.copy(openAiApiKey = VoiceConfig.getKeyPlaceholder())
                }

                key.isEmpty() -> {
                    // User explicitly cleared the field — remove the stored key too, otherwise
                    // AppConfig.voice would keep resolving the stale keychain entry.
                    VoiceConfig.setSecureOpenAiKey("")
                    config.copy(openAiApiKey = "")
                }

                else -> config.copy(openAiApiKey = key)
            }
        }

        else -> {
            log.error("Unknown voice field: $field", null)
            config
        }
    }

    /** Updates a single [NotificationsConfig] field by name; unknown fields are ignored. */
    fun updateNotificationsField(config: NotificationsConfig, field: String, value: Any): NotificationsConfig = when (field) {
        "enabled" -> config.copy(isEnabled = value as Boolean)

        "onlyWhenUnfocused" -> config.copy(shouldNotifyOnlyWhenUnfocused = value as Boolean)

        "showDetails" -> config.copy(isDetailsVisible = value as Boolean)

        else -> {
            log.error("Unknown notifications field: $field", null)
            config
        }
    }

    /** Updates a single [SuggestionsConfig] field by name; unknown fields are ignored. */
    fun updateSuggestionsField(config: SuggestionsConfig, field: String, value: Any): SuggestionsConfig = when (field) {
        "aiExtractionEnabled" -> config.copy(isAiExtractionEnabled = value as Boolean)

        else -> {
            log.error("Unknown suggestions field: $field", null)
            config
        }
    }

    fun normalizeGitStatusConfig(config: GitStatusConfig): GitStatusConfig = config.copy(
        maxConcurrentProcesses = config.maxConcurrentProcesses.coerceIn(
            GitStatusConfig.MIN_CONCURRENT_PROCESSES,
            GitStatusConfig.MAX_CONCURRENT_PROCESSES,
        ),
        commandTimeoutMillis = config.commandTimeoutMillis.coerceIn(
            GitStatusConfig.MIN_COMMAND_TIMEOUT_MILLIS,
            GitStatusConfig.MAX_COMMAND_TIMEOUT_MILLIS,
        ),
    )

    fun normalizeGitDiffConfig(config: GitDiffConfig): GitDiffConfig {
        val maxPatchBytes = config.maxPatchBytes.coerceIn(GitDiffConfig.MIN_PATCH_BYTES, GitDiffConfig.MAX_PATCH_BYTES)
        return config.copy(
            maxPatchLines = config.maxPatchLines.coerceIn(GitDiffConfig.MIN_PATCH_LINES, GitDiffConfig.MAX_PATCH_LINES),
            maxPatchBytes = maxPatchBytes,
            maxHighlightBytes = config.maxHighlightBytes.coerceIn(0, maxPatchBytes),
            maxLineChars = config.maxLineChars.coerceIn(GitDiffConfig.MIN_LINE_CHARS, GitDiffConfig.MAX_LINE_CHARS),
            maxEditSteps = config.maxEditSteps.coerceIn(GitDiffConfig.MIN_EDIT_STEPS, GitDiffConfig.MAX_EDIT_STEPS),
        )
    }

    fun normalizeAgentChangesConfig(config: AgentChangesConfig): AgentChangesConfig = config.copy(
        snapshotTimeoutMillis = config.snapshotTimeoutMillis.coerceIn(
            AgentChangesConfig.MIN_SNAPSHOT_TIMEOUT_MILLIS,
            AgentChangesConfig.MAX_SNAPSHOT_TIMEOUT_MILLIS,
        ),
        maxUntrackedFileBytes = config.maxUntrackedFileBytes.coerceIn(AgentChangesConfig.MIN_FILE_BYTES, AgentChangesConfig.MAX_FILE_BYTES),
        maxCopyFileBytes = config.maxCopyFileBytes.coerceIn(AgentChangesConfig.MIN_FILE_BYTES, AgentChangesConfig.MAX_FILE_BYTES),
        maxCopyFiles = config.maxCopyFiles.coerceIn(AgentChangesConfig.MIN_COPY_FILES, AgentChangesConfig.MAX_COPY_FILES),
        maxCopyTotalBytes = config.maxCopyTotalBytes.coerceIn(
            AgentChangesConfig.MIN_COPY_TOTAL_BYTES,
            AgentChangesConfig.MAX_COPY_TOTAL_BYTES,
        ),
    )

    /** Updates a single [GitStatusConfig] field by name; unknown fields are ignored. */
    fun updateGitStatusField(config: GitStatusConfig, field: String, value: Any): GitStatusConfig = when (field) {
        "enabled" -> config.copy(isEnabled = value as Boolean)

        "maxConcurrentProcesses" -> normalizeGitStatusConfig(config.copy(maxConcurrentProcesses = (value as Number).toInt()))

        "commandTimeoutMillis" -> normalizeGitStatusConfig(config.copy(commandTimeoutMillis = (value as Number).toInt()))

        else -> {
            log.error("Unknown gitStatus field: $field", null)
            config
        }
    }

    fun normalizeWorkspaceSearchConfig(config: WorkspaceSearchConfig): WorkspaceSearchConfig = config.copy(
        maxResults = config.maxResults.coerceIn(WorkspaceSearchConfig.MIN_RESULTS, WorkspaceSearchConfig.MAX_RESULTS),
        maxMatchesPerFile = config.maxMatchesPerFile.coerceIn(
            WorkspaceSearchConfig.MIN_MATCHES_PER_FILE,
            WorkspaceSearchConfig.MAX_MATCHES_PER_FILE,
        ),
        debounceMillis = config.debounceMillis.coerceIn(
            WorkspaceSearchConfig.MIN_DEBOUNCE_MILLIS,
            WorkspaceSearchConfig.MAX_DEBOUNCE_MILLIS,
        ),
        extraExcludeGlobs = config.extraExcludeGlobs.map(String::trim).filter(String::isNotEmpty),
        maxConcurrentScans = config.maxConcurrentScans.coerceIn(
            WorkspaceSearchConfig.MIN_CONCURRENT_SCANS,
            WorkspaceSearchConfig.MAX_CONCURRENT_SCANS,
        ),
        regexTimeoutMillisPerFile = config.regexTimeoutMillisPerFile.coerceIn(
            WorkspaceSearchConfig.MIN_REGEX_TIMEOUT_MILLIS,
            WorkspaceSearchConfig.MAX_REGEX_TIMEOUT_MILLIS,
        ),
    )

    /** Updates a single [WorkspaceSearchConfig] field by name; unknown fields are ignored. */
    fun updateWorkspaceSearchField(config: WorkspaceSearchConfig, field: String, value: Any): WorkspaceSearchConfig {
        val updated = when (field) {
            "maxResults" -> config.copy(maxResults = (value as Number).toInt())

            "maxMatchesPerFile" -> config.copy(maxMatchesPerFile = (value as Number).toInt())

            "debounceMillis" -> config.copy(debounceMillis = (value as Number).toInt())

            "extraExcludeGlobs" -> config.copy(extraExcludeGlobs = (value as List<*>).mapNotNull { it?.toString() })

            "maxConcurrentScans" -> config.copy(maxConcurrentScans = (value as Number).toInt())

            "regexTimeoutMillisPerFile" -> config.copy(regexTimeoutMillisPerFile = (value as Number).toInt())

            else -> {
                log.error("Unknown workspaceSearch field: $field", null)
                return config
            }
        }
        return normalizeWorkspaceSearchConfig(updated)
    }
}
