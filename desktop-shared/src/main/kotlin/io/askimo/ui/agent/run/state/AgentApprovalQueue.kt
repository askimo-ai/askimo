/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.agent.AgentApprovalEffect
import io.askimo.core.agent.AgentApprovalRequest
import io.askimo.core.logging.currentFileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration

private val log = currentFileLogger()

/**
 * Permission requests an agent turn is waiting on, in arrival order. Each request is denied when
 * nobody decides within [timeout], when its turn ends, or when it arrives for a turn that is no
 * longer active.
 */
internal class AgentApprovalQueue(
    private val scope: CoroutineScope,
    private val timeout: Duration,
    private val isTurnActive: (turnId: Long) -> Boolean,
    private val gateLogId: () -> Int,
) {
    var pending by mutableStateOf<List<AgentApprovalRequest>>(emptyList())
        private set

    private val mutex = Mutex()
    private val turnByRequestId = ConcurrentHashMap<String, Long>()
    private val timeoutJobs = ConcurrentHashMap<String, Job>()

    fun enqueue(turnId: Long, request: AgentApprovalRequest) {
        scope.launch {
            mutex.withLock {
                when {
                    !isTurnActive(turnId) -> deny(request)

                    turnByRequestId.containsKey(request.requestId) -> {
                        log.warn("Ignoring duplicate agent approval request {}", request.requestId)
                        deny(request)
                    }

                    else -> add(turnId, request)
                }
            }
        }
    }

    fun resolve(requestId: String, actionId: String) {
        scope.launch {
            mutex.withLock {
                val request = pending.firstOrNull { it.requestId == requestId }
                if (request != null) {
                    val wasResolved = try {
                        request.resolve(actionId)
                    } catch (e: Exception) {
                        log.error("Failed to resolve agent approval request {}: {}", requestId, e.message, e)
                        request.isResolved
                    }
                    // Also drop cards the agent already withdrew, so they don't linger until the turn ends.
                    if (wasResolved || request.isResolved) remove(request)
                }
            }
        }
    }

    /** Denies and removes every request still waiting for [turnId]. */
    suspend fun denyTurn(turnId: Long) {
        mutex.withLock {
            pending
                .filter { turnByRequestId[it.requestId] == turnId }
                .forEach { request ->
                    deny(request)
                    remove(request)
                }
        }
    }

    /** Denies every waiting request and stops their timeouts, without waiting for the lock. */
    fun close() {
        pending.forEach(::deny)
        pending = emptyList()
        turnByRequestId.clear()
        timeoutJobs.values.forEach { it.cancel() }
        timeoutJobs.clear()
    }

    private fun add(turnId: Long, request: AgentApprovalRequest) {
        turnByRequestId[request.requestId] = turnId
        pending = pending + request
        log.debug("Agent approval: queued turn={} gate={} request={}", turnId, gateLogId(), request.requestId.hashCode())
        timeoutJobs[request.requestId] = scope.launch {
            delay(timeout)
            log.warn("Agent approval request {} timed out", request.requestId)
            resolve(request.requestId, request.actions.first { it.effect == AgentApprovalEffect.DENY }.id)
        }
    }

    private fun remove(request: AgentApprovalRequest) {
        pending = pending.filterNot { it.requestId == request.requestId }
        turnByRequestId.remove(request.requestId)
        timeoutJobs.remove(request.requestId)?.cancel()
    }
}

private fun deny(request: AgentApprovalRequest) {
    val deny = request.actions.firstOrNull { it.effect == AgentApprovalEffect.DENY } ?: return
    runCatching { request.resolve(deny.id) }
        .onFailure { log.warn("Failed to deny agent approval request {}: {}", request.requestId, it.message) }
}
