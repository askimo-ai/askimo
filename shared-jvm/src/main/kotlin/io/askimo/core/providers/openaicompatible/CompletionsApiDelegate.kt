/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.openaicompatible

import dev.langchain4j.http.client.HttpClientBuilder
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.openai.OpenAiChatModel
import dev.langchain4j.model.openai.OpenAiStreamingChatModel
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.Logger
import io.askimo.core.providers.ModelProvider
import io.askimo.core.telemetry.TelemetryChatModelListener
import java.time.Duration

/**
 * Builds models using the standard `/v1/chat/completions` endpoint.
 *
 * Use for virtually every third-party OpenAI-compatible provider (NVIDIA NIM, OpenRouter,
 * Groq, Together AI, Cloudflare AI, Ollama, LM Studio, Docker AI, LocalAI, etc.).
 * Thinking is hard-wired to `false` — the Completions surface has no reasoning support.
 */
class CompletionsApiDelegate : OpenAiApiDelegate {

    override fun createStreamingModel(
        baseUrl: String,
        apiKey: String,
        modelName: String,
        httpClientBuilder: HttpClientBuilder,
        listener: TelemetryChatModelListener,
        provider: ModelProvider,
    ): StreamingChatModel = OpenAiStreamingChatModel.builder()
        .httpClientBuilder(httpClientBuilder)
        .baseUrl(baseUrl)
        .apiKey(apiKey)
        .modelName(modelName)
        // Explicit — otherwise langchain4j defaults its own internal timeout to 60s,
        // silently overriding httpClientBuilder's configured readTimeout.
        .timeout(Duration.ofSeconds(AppConfig.models.requestTimeoutInSeconds))
        .listeners(listOf(listener))
        .build()

    override fun createSecondaryModel(
        baseUrl: String,
        apiKey: String,
        modelName: String,
        httpClientBuilder: HttpClientBuilder,
        listener: TelemetryChatModelListener,
    ): ChatModel = OpenAiChatModel.builder()
        .httpClientBuilder(httpClientBuilder)
        .baseUrl(baseUrl)
        .apiKey(apiKey)
        .modelName(modelName)
        // See createStreamingModel's comment for why this must be explicit.
        .timeout(Duration.ofSeconds(AppConfig.models.requestTimeoutInSeconds))
        .listeners(listOf(listener))
        .build()

    override fun createModel(
        baseUrl: String,
        apiKey: String,
        modelName: String,
        httpClientBuilder: HttpClientBuilder,
        listener: TelemetryChatModelListener,
        provider: ModelProvider,
    ): ChatModel = OpenAiChatModel.builder()
        .httpClientBuilder(httpClientBuilder)
        .baseUrl(baseUrl)
        .apiKey(apiKey)
        .modelName(modelName)
        // See createStreamingModel's comment for why this must be explicit.
        .timeout(Duration.ofSeconds(AppConfig.models.requestTimeoutInSeconds))
        .listeners(listOf(listener))
        .build()

    /** Chat Completions surface has no reasoning support — always returns `false`. */
    override fun probeThinkingSupport(
        baseUrl: String,
        apiKey: String,
        modelName: String,
        httpClientBuilder: HttpClientBuilder,
        log: Logger,
    ): Boolean = false
}
