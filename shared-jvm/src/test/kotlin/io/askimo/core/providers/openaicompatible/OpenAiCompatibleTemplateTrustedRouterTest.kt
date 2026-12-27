/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.openaicompatible

import com.sun.net.httpserver.HttpServer
import io.askimo.core.context.AppContext
import io.askimo.core.context.ExecutionMode
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@AskimoTestHome
class OpenAiCompatibleTemplateTrustedRouterTest {

    private data class Seen(val pathAndQuery: String, val authorization: String?, val title: String?)

    private val seen = CopyOnWriteArrayList<Seen>()
    private lateinit var server: HttpServer

    @BeforeEach
    fun setUp() {
        AppContext.reset()
        AppContext.initialize(mode = ExecutionMode.STATELESS_MODE)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1") { exchange ->
            exchange.requestBody.readAllBytes()
            seen += Seen(
                exchange.requestURI.toString(),
                exchange.requestHeaders.getFirst("Authorization"),
                exchange.requestHeaders.getFirst("X-Title"),
            )
            val body = when (exchange.requestURI.toString()) {
                "/v1/models?output_modalities=text" -> """{"data":[{"id":"vendor/chat-b"},{"id":"vendor/chat-a"}]}"""
                "/v1/models?output_modalities=embeddings" -> """{"data":[{"id":"vendor/embed"}]}"""
                else -> """{"id":"1","choices":[{"index":0,"message":{"role":"assistant","content":"hi"},"finish_reason":"stop"}]}"""
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.stop(0)
        AppContext.reset()
    }

    private fun settings(template: OpenAiCompatibleTemplate) = OpenAiCompatibleSettings(
        apiKey = "test-key",
        baseUrl = "http://127.0.0.1:${server.address.port}/v1",
        defaultModel = "vendor/chat-a",
        apiMode = template.apiMode,
        isTemplate = true,
        templateName = template.name,
    )

    @Test
    fun `TrustedRouter template points at the public API and key page`() {
        val template = OpenAiCompatibleTemplate.TRUSTEDROUTER
        assertEquals("https://api.trustedrouter.com/v1", template.baseUrl)
        assertEquals("https://trustedrouter.com/console/api-keys?utm_source=askimo", template.apiKeyUrl)
        assertTrue(template.isApiKeyRequired)
        assertEquals(OpenAiApiMode.CHAT_COMPLETIONS, template.apiMode)
    }

    @Test
    fun `chat and embedding pickers ask for their own kind of model`() {
        val factory = OpenAiCompatibleModelFactory()
        val settings = settings(OpenAiCompatibleTemplate.TRUSTEDROUTER)
        assertEquals(listOf("vendor/chat-a", "vendor/chat-b"), factory.availableModels(settings).map { it.modelId })
        assertEquals(listOf("vendor/embed"), factory.availableEmbeddingModels(settings).map { it.modelId })
    }

    @Test
    fun `only TrustedRouter chat requests carry the app title`() {
        val factory = OpenAiCompatibleModelFactory()
        assertEquals("hi", factory.createModel(settings(OpenAiCompatibleTemplate.TRUSTEDROUTER)).chat("hello"))
        assertEquals("hi", factory.createModel(settings(OpenAiCompatibleTemplate.LLMTR)).chat("hello"))
        assertEquals(
            listOf(
                Seen("/v1/chat/completions", "Bearer test-key", "Askimo"),
                Seen("/v1/chat/completions", "Bearer test-key", null),
            ),
            seen.toList(),
        )
        assertTrue(OpenAiCompatibleTemplate.entries.filter { it.requestHeaders.isNotEmpty() } == listOf(OpenAiCompatibleTemplate.TRUSTEDROUTER))
    }
}
