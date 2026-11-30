/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class ProviderRequestGateTest {

    @Test
    fun `withPermit serializes concurrent calls for the same key`() = runBlocking {
        val baseUrl = "http://localhost:8099/v1"
        val concurrentCount = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)

        val jobs = (1..5).map {
            async {
                ProviderRequestGate.withPermit(baseUrl) {
                    val current = concurrentCount.incrementAndGet()
                    maxObservedConcurrency.updateAndGet { prev -> maxOf(prev, current) }
                    delay(20.milliseconds)
                    concurrentCount.decrementAndGet()
                }
            }
        }
        jobs.forEach { it.await() }

        assertEquals(1, maxObservedConcurrency.get(), "At most one withPermit block should run at a time for the same key")
    }

    @Test
    fun `withPermit normalizes key so trailing slash and case don't bypass the gate`() = runBlocking {
        val maxObservedConcurrency = AtomicInteger(0)
        val concurrentCount = AtomicInteger(0)

        val variants = listOf(
            "http://LOCALHOST:9999/v1",
            "http://localhost:9999/v1/",
            "http://localhost:9999/v1",
        )
        val jobs = variants.map { url ->
            async {
                ProviderRequestGate.withPermit(url) {
                    val current = concurrentCount.incrementAndGet()
                    maxObservedConcurrency.updateAndGet { prev -> maxOf(prev, current) }
                    delay(20.milliseconds)
                    concurrentCount.decrementAndGet()
                }
            }
        }
        jobs.forEach { it.await() }

        assertEquals(1, maxObservedConcurrency.get(), "Equivalent keys (case/trailing slash) must share the same gate")
    }

    @Test
    fun `withPermit allows concurrent execution for different keys`() = runBlocking {
        val maxObservedConcurrency = AtomicInteger(0)
        val concurrentCount = AtomicInteger(0)

        val jobs = (1..5).map { i ->
            async {
                ProviderRequestGate.withPermit("http://localhost:800$i/v1") {
                    val current = concurrentCount.incrementAndGet()
                    maxObservedConcurrency.updateAndGet { prev -> maxOf(prev, current) }
                    delay(50.milliseconds)
                    concurrentCount.decrementAndGet()
                }
            }
        }
        jobs.forEach { it.await() }

        assertTrue(maxObservedConcurrency.get() > 1, "Different keys must not contend for the same permit")
    }

    @Test
    fun `awaitFirstChatResponseOrTimeout resolves as soon as the session is completed`() = runBlocking {
        val sessionId = "session-${TimeSource.Monotonic.markNow()}"

        val waiter = async { awaitFirstChatResponseOrTimeout(sessionId, 5.seconds) }
        // Give the waiter time to register before completing, exercising the
        // waiter-registers-first ordering.
        delay(100.milliseconds)
        ChatCompletionSignal.complete(sessionId)

        withTimeout(2.seconds) { waiter.await() }
    }

    @Test
    fun `awaitFirstChatResponseOrTimeout resolves immediately when completed before the waiter starts`() = runBlocking {
        val sessionId = "session-${TimeSource.Monotonic.markNow()}"

        // Completion happens first — this is the race that EventBus (replay = 0) used to lose.
        ChatCompletionSignal.complete(sessionId)

        val start = TimeSource.Monotonic.markNow()
        withTimeout(1.seconds) {
            awaitFirstChatResponseOrTimeout(sessionId, 5.seconds)
        }
        assertTrue(start.elapsedNow() < 1.seconds, "Should resolve immediately, not wait out the timeout")
    }

    @Test
    fun `awaitFirstChatResponseOrTimeout ignores other sessions and returns after timeout`() = runBlocking {
        val sessionId = "session-a-${TimeSource.Monotonic.markNow()}"
        val otherSessionId = "session-b-${TimeSource.Monotonic.markNow()}"
        val timeout = 300.milliseconds

        val collector = launch {
            delay(50.milliseconds)
            ChatCompletionSignal.complete(otherSessionId)
        }

        val start = TimeSource.Monotonic.markNow()
        withTimeout(2.seconds) {
            awaitFirstChatResponseOrTimeout(sessionId, timeout)
        }
        val elapsed = start.elapsedNow()
        collector.join()

        assertTrue(elapsed >= timeout, "Should wait out the full timeout since the other session's completion must not resolve it early")
    }

    @Test
    fun `runAsBackgroundProbe executes immediately when sessionId is null`() = runBlocking {
        var wasExecuted = false

        withTimeout(1.seconds) {
            runAsBackgroundProbe(sessionId = null, gateKey = "irrelevant-key", timeout = 5.seconds) {
                wasExecuted = true
            }
        }

        assertTrue(wasExecuted, "Block should run immediately without waiting when sessionId is null")
    }

    @Test
    fun `runAsBackgroundProbe defers until the session's chat response and serializes by gate key`() = runBlocking {
        val sessionId = "session-${TimeSource.Monotonic.markNow()}"
        val gateKey = "gate-${TimeSource.Monotonic.markNow()}"
        var wasExecuted = false

        val worker = async {
            runAsBackgroundProbe(sessionId, gateKey, 2.seconds) {
                wasExecuted = true
            }
        }

        // The probe should not run before the chat response arrives.
        delay(100.milliseconds)
        assertTrue(!wasExecuted, "Block must not run before the session's first chat response")

        ChatCompletionSignal.complete(sessionId)
        withTimeout(2.seconds) { worker.await() }

        assertTrue(wasExecuted, "Block should run once the session's first chat response arrives")
    }

    @Test
    fun `runAsBackgroundProbe serializes concurrent calls that share a gate key`() = runBlocking {
        val gateKey = "gate-${TimeSource.Monotonic.markNow()}"
        val sessionIds = (1..3).map { "session-$it-${TimeSource.Monotonic.markNow()}" }
        val concurrentCount = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)

        val jobs = sessionIds.map { sessionId ->
            async {
                runAsBackgroundProbe(sessionId, gateKey, 2.seconds) {
                    val current = concurrentCount.incrementAndGet()
                    maxObservedConcurrency.updateAndGet { prev -> maxOf(prev, current) }
                    delay(20.milliseconds)
                    concurrentCount.decrementAndGet()
                }
            }
        }

        // Resolve all three sessions together so their gate-acquisition attempts genuinely
        // overlap, exercising runAsBackgroundProbe's own serialization — not just withPermit's.
        delay(100.milliseconds)
        sessionIds.forEach { ChatCompletionSignal.complete(it) }
        jobs.forEach { it.await() }

        assertEquals(1, maxObservedConcurrency.get(), "Concurrent runAsBackgroundProbe calls sharing a gate key must not run at the same time")
    }
}
