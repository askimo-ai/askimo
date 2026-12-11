/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import com.sun.net.httpserver.HttpServer
import dev.langchain4j.model.chat.response.StreamingHandle
import dev.langchain4j.model.openai.OpenAiResponsesStreamingChatModel
import dev.langchain4j.service.AiServices
import dev.langchain4j.service.TokenStream
import dev.langchain4j.service.UserMessage
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class StreamingCancellationTest {
    @Test
    fun `Responses API cancellation closes the real HTTP stream`() {
        val disconnected = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newSingleThreadExecutor()
        server.executor = executor
        server.createContext("/responses") { exchange ->
            exchange.requestBody.readAllBytes()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            try {
                exchange.responseBody.use { output ->
                    repeat(500) {
                        output.write(
                            (
                                "event: response.output_text.delta\n" +
                                    "data: {\"type\":\"response.output_text.delta\",\"delta\":\"hello\",\"output_index\":0}\n\n"
                                )
                                .toByteArray(),
                        )
                        output.flush()
                        Thread.sleep(10)
                    }
                }
            } catch (e: IOException) {
                disconnected.countDown()
            } finally {
                exchange.close()
            }
        }
        server.start()
        try {
            val model = OpenAiResponsesStreamingChatModel.builder()
                .baseUrl("http://127.0.0.1:${server.address.port}")
                .apiKey("test")
                .modelName("test")
                .build()
            val client = AiServices.builder(TestClient::class.java).streamingChatModel(model).build()
            val stopped = AtomicBoolean(false)
            val cancellation = StreamingCancellation { stopped.get() }
            val firstToken = CompletableFuture<String>()
            client.chat("translate")
                .onPartialResponseWithContext { partial, context ->
                    if (cancellation.register(context.streamingHandle())) {
                        firstToken.complete(partial.text())
                    }
                }
                .onError { firstToken.completeExceptionally(it) }
                .onCompleteResponse { }
                .start()
            assertTrue(firstToken.get(3, TimeUnit.SECONDS).contains("hello"))
            stopped.set(true)
            assertThrows(CancellationException::class.java) {
                cancellation.await(CountDownLatch(1))
            }
            assertTrue(disconnected.await(3, TimeUnit.SECONDS))
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun `stop cancels the transport even when no more tokens arrive`() {
        val stopped = AtomicBoolean(false)
        val waiting = CountDownLatch(1)
        val cancellation = StreamingCancellation {
            waiting.countDown()
            stopped.get()
        }
        val handle = TestHandle()
        assertTrue(cancellation.register(handle))
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Boolean> {
                assertThrows(CancellationException::class.java) {
                    cancellation.await(CountDownLatch(1))
                }
                true
            }
            assertTrue(waiting.await(1, TimeUnit.SECONDS))
            stopped.set(true)
            assertTrue(result.get(2, TimeUnit.SECONDS))
            assertTrue(handle.isCancelled)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `stop before first token cancels a handle arriving later`() {
        val cancellation = StreamingCancellation { true }
        assertThrows(CancellationException::class.java) {
            cancellation.await(CountDownLatch(1))
        }
        val handle = TestHandle()
        assertFalse(cancellation.register(handle))
        assertTrue(handle.isCancelled)
    }

    @Test
    fun `normal completion does not cancel the transport`() {
        val cancellation = StreamingCancellation { false }
        val handle = TestHandle()
        assertTrue(cancellation.register(handle))
        cancellation.await(CountDownLatch(0))
        assertFalse(handle.isCancelled)
    }

    private class TestHandle : StreamingHandle {
        private val stopped = AtomicBoolean(false)
        override fun cancel() {
            stopped.set(true)
        }
        override fun isCancelled(): Boolean = stopped.get()
    }

    interface TestClient {
        fun chat(@UserMessage message: String): TokenStream
    }
}
