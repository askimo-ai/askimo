/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.local

import com.sun.net.httpserver.HttpServer
import io.askimo.core.providers.llama.LlamaModelEntry
import io.askimo.core.util.httpGet
import io.askimo.core.util.httpPost
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Covers what [LocalAIProcessManager] does for any [LocalAIBackend] — forwarding, slot reuse and
 * swap, drain, start failures — against an in-process fake engine, so no binary or model is
 * needed. The llama.cpp side of request validation is covered by `LlamaServerProcessManagerTest`.
 */
@AskimoTestHome
class LocalAIProcessManagerTest {

    private val backend = FakeBackend()
    private lateinit var baseUrl: String

    @BeforeEach
    fun startProxy() {
        LocalAIProcessManager.backendsOverride = listOf(backend)
        baseUrl = LocalAIProcessManager.run {
            startProxy()
            proxyBaseUrl
        }
    }

    @AfterEach
    fun stopProxy() {
        backend.releaseResponses.countDown()
        runBlocking { LocalAIProcessManager.stopProxy() }
        LocalAIProcessManager.backendsOverride = null
    }

    private fun chat(model: String) = httpPost(url = "$baseUrl/chat/completions", body = """{"model":"$model"}""")

    private fun embed(model: String) = httpPost(url = "$baseUrl/embeddings", body = """{"model":"$model"}""")

    @Test
    fun `lists the backend's models`() {
        val (status, body) = httpGet(url = "$baseUrl/models")

        assertEquals(200, status)
        assertTrue(body.contains(""""id":"model-a""""), body)
        assertTrue(body.contains(""""owned_by":"fake-engine""""), body)
    }

    @Test
    fun `forwards to the started server and reuses it for the same model`() {
        assertEquals(200 to "served by model-a", chat("model-a"))
        assertEquals(200 to "served by model-a", chat("model-a"))

        assertEquals(listOf("start model-a"), backend.events)
        assertEquals("model-a", LocalAIProcessManager.status.value.modelFileName)
    }

    @Test
    fun `stops the current server before starting another model in the same slot`() {
        chat("model-a")
        assertEquals(200 to "served by model-b", chat("model-b"))

        assertEquals(listOf("start model-a", "stop model-a", "start model-b"), backend.events)
    }

    @Test
    fun `keeps chat and embedding models loaded side by side`() {
        chat("model-a")
        assertEquals(200 to "served by model-b", embed("model-b"))
        chat("model-a")

        assertEquals(listOf("start model-a", "start model-b (embedding)"), backend.events)
    }

    @Test
    fun `restarts a server that died or was started with another launch variant`() {
        chat("model-a")
        backend.servers.last().kill()
        chat("model-a")
        backend.launchVariant = "changed"
        chat("model-a")

        assertEquals(3, backend.events.count { it == "start model-a" })
    }

    @Test
    fun `waits for an in-flight response before swapping models`() {
        chat("model-a")
        backend.holdResponses = true
        val inFlight = CompletableFuture.supplyAsync { chat("model-a") }
        assertTrue(backend.requestHeld.await(5, TimeUnit.SECONDS), "request never reached the server")

        val swap = CompletableFuture.supplyAsync { chat("model-b") }
        // Several drain polls (100ms each) go by with the response still open.
        Thread.sleep(500)
        assertFalse("stop model-a" in backend.events, "server was stopped under an open response")

        backend.releaseResponses.countDown()
        assertEquals(200 to "served by model-a", inFlight.get(5, TimeUnit.SECONDS))
        assertEquals(200 to "served by model-b", swap.get(5, TimeUnit.SECONDS))
        assertEquals(listOf("start model-a", "stop model-a", "start model-b"), backend.events)
    }

    @Test
    fun `reports a backend start failure and recovers`() {
        backend.startError = "engine exploded"
        val (status, body) = chat("model-a")

        assertEquals(502, status)
        assertTrue(body.contains("engine exploded"), body)
        assertFalse(LocalAIProcessManager.status.value.isLoading)
        assertFalse(LocalAIProcessManager.status.value.isRunning)

        backend.startError = null
        assertEquals(200 to "served by model-a", chat("model-a"))
    }

    @Test
    fun `loads, unloads and deletes a model through the backend`() = runBlocking {
        LocalAIProcessManager.loadModel(entry("model-a"))
        LocalAIProcessManager.loadModel(entry("model-a"))
        assertTrue(LocalAIProcessManager.status.value.isRunning)

        LocalAIProcessManager.unloadModel(embeddingMode = false)
        assertNull(LocalAIProcessManager.status.value.modelFileName)

        LocalAIProcessManager.loadModel(entry("model-a"))
        LocalAIProcessManager.deleteModel(entry("model-a"))

        assertEquals(
            listOf("start model-a", "stop model-a", "start model-a", "stop model-a", "delete model-a"),
            backend.events,
        )
        val error = assertFailsWith<IllegalStateException> { LocalAIProcessManager.loadModel(entry("missing")) }
        assertEquals("Model \"missing\" is not downloaded.", error.message)
    }

    @Test
    fun `runs each model on the engine that has it`() {
        val other = FakeBackend(engineName = "other-engine", models = listOf("model-c"))
        LocalAIProcessManager.backendsOverride = listOf(other, backend)

        val (_, models) = httpGet(url = "$baseUrl/models")
        assertTrue(models.contains(""""id":"model-c","object":"model","created":0,"owned_by":"other-engine""""), models)
        assertTrue(models.contains(""""id":"model-a","object":"model","created":0,"owned_by":"fake-engine""""), models)

        assertEquals(200 to "served by model-c", chat("model-c"))
        assertEquals("other-engine", LocalAIProcessManager.status.value.engineName)
        assertEquals(200 to "served by model-a", chat("model-a"))
        assertEquals("fake-engine", LocalAIProcessManager.status.value.engineName)

        assertEquals(listOf("start model-c", "stop model-c"), other.events)
        assertEquals(listOf("start model-a"), backend.events)
        assertEquals(404, chat("model-d").first)
    }

    private fun entry(name: String) = LlamaModelEntry(fileName = name, labelKey = "", approxSizeBytes = 0, downloadUrl = "")

    /** Engine whose "servers" are plain in-process HTTP servers answering `served by <model>`. */
    private class FakeBackend(
        override val engineName: String = "fake-engine",
        private val models: List<String> = listOf("model-a", "model-b"),
    ) : LocalAIBackend {
        val events: MutableList<String> = CopyOnWriteArrayList()
        val servers: MutableList<FakeServer> = CopyOnWriteArrayList()
        val requestHeld = CountDownLatch(1)
        val releaseResponses = CountDownLatch(1)

        @Volatile var holdResponses = false

        @Volatile var startError: String? = null

        @Volatile var launchVariant: String? = null

        override val serverName = "$engineName-server"

        override fun listDownloadedModelNames() = models

        override fun findModel(entry: LlamaModelEntry) = findModel(entry.fileName, entry.isEmbedding)

        override fun findModel(modelName: String, embeddingMode: Boolean) = if (modelName in listDownloadedModelNames()) {
            LocalAIModelFile(Path.of(modelName), launchVariant, validationError = null)
        } else {
            null
        }

        override fun deleteModel(entry: LlamaModelEntry) {
            events += "delete ${entry.fileName}"
        }

        override suspend fun startServer(modelPath: Path, embeddingMode: Boolean): LocalAIServer {
            startError?.let { error(it) }
            events += "start $modelPath" + if (embeddingMode) " (embedding)" else ""
            return FakeServer(modelPath.toString(), launchVariant).also { servers += it }
        }

        override fun stopServer(server: LocalAIServer) {
            server as FakeServer
            events += "stop ${server.model}"
            server.kill()
        }

        inner class FakeServer(val model: String, override val launchVariant: String?) : LocalAIServer {
            private val threads = Executors.newCachedThreadPool()
            private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                executor = threads
                createContext("/") { exchange ->
                    val _ = exchange.requestBody.readBytes()
                    if (holdResponses) {
                        requestHeld.countDown()
                        releaseResponses.await(10, TimeUnit.SECONDS)
                    }
                    val body = "served by $model".toByteArray()
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                start()
            }

            @Volatile override var isAlive = true
                private set

            override val port: Int get() = http.address.port

            fun kill() {
                isAlive = false
                http.stop(0)
                threads.shutdownNow()
            }
        }
    }
}
