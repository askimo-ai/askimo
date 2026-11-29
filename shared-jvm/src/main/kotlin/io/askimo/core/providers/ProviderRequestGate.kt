/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.ChatCompletedEvent
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration

/**
 * Serializes background requests (capability probes, title generation) per provider endpoint
 * so they never pile up and contend with — or time out alongside — the user's visible chat
 * request. Matters most for single-slot local servers (llama.cpp, Ollama, LM Studio, ...),
 * where a queued request's client-side deadline keeps ticking even while it waits, but applies
 * to every provider since background work should never race the visible response (see
 * [runAsBackgroundProbe]).
 *
 * Keyed by a caller-supplied string — typically the provider's base URL, or a provider/model
 * key when no base URL is available — so different endpoints get independent gates.
 */
object ProviderRequestGate {
    private val semaphores = ConcurrentHashMap<String, Semaphore>()

    private fun normalize(key: String): String = key.trim().trimEnd('/').lowercase()

    private fun semaphoreFor(key: String): Semaphore = semaphores.computeIfAbsent(normalize(key)) { Semaphore(1) }

    /**
     * Runs [block] holding the single permit for [key] — at most one caller runs at a time per
     * key. Suspends rather than blocking a thread while waiting for the permit.
     */
    suspend fun <T> withPermit(key: String, block: suspend () -> T): T = semaphoreFor(key).withPermit { block() }
}

/**
 * Suspends until [sessionId]'s first [ChatCompletedEvent] arrives or [timeout] elapses,
 * whichever is first — deferring background work (probes, title generation) so it runs after
 * the user's real chat request instead of racing it.
 *
 * Bounded by [timeout] so the work still eventually proceeds (e.g. populating
 * [ModelCapabilitiesCache]) even if the session is abandoned before any message completes.
 */
suspend fun awaitFirstChatResponseOrTimeout(sessionId: String, timeout: Duration) {
    withTimeoutOrNull(timeout) {
        EventBus.internalEvents.filterIsInstance<ChatCompletedEvent>().first { it.sessionId == sessionId }
    }
}

/**
 * Runs [block] directly if [sessionId] is unknown; otherwise waits for that session's first
 * chat response (bounded by [timeout]) and then runs [block] serialized against other
 * background work for [gateKey] via [ProviderRequestGate].
 *
 * Applies to every provider — background work should never race or delay the user-visible
 * chat response, regardless of how fast or slow that provider's API is.
 *
 * @param gateKey Identifies the endpoint to serialize against — typically the provider's base
 * URL, falling back to a provider/model key when no base URL is available.
 */
suspend fun runAsBackgroundProbe(sessionId: String?, gateKey: String, timeout: Duration, block: suspend () -> Unit) {
    if (sessionId == null) {
        block()
        return
    }
    awaitFirstChatResponseOrTimeout(sessionId, timeout)
    ProviderRequestGate.withPermit(gateKey) { block() }
}
