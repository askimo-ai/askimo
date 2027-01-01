/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.logging.logger
import io.askimo.core.memory.MemoryPressureLevel
import io.askimo.core.memory.TokenAwareSummarizingMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mirrors the current session's [TokenAwareSummarizingMemory] usage (pressure, tokens,
 * compression) into Compose state, and triggers manual compression.
 */
internal class ChatMemoryStatus(
    private val scope: CoroutineScope,
    private val chatSessionService: ChatSessionService,
) {
    private val log = logger<ChatMemoryStatus>()

    var pressureLevel by mutableStateOf(MemoryPressureLevel.NORMAL)
        private set

    var utilization by mutableStateOf(0f)
        private set

    var usedTokens by mutableStateOf(0)
        private set

    var budgetTokens by mutableStateOf(0)
        private set

    var isCompressing by mutableStateOf(false)
        private set

    var isContextSizeLearned by mutableStateOf(false)
        private set

    private var subscriptionJob: Job? = null

    /**
     * Follows [sessionId]'s memory. Cancels any previous subscription first so switching
     * sessions never leaves a stale collector running.
     */
    fun subscribe(sessionId: String) {
        subscriptionJob?.cancel()
        subscriptionJob = scope.launch {
            // resumeSessionPaginated eagerly creates the memory synchronously, so this is
            // always a cache hit — no polling needed.
            val memory = withContext(Dispatchers.IO) {
                chatSessionService.getOrCreateMemoryForSession(sessionId)
            }
            launch { memory.pressureLevel.collect { pressureLevel = it } }
            launch { memory.isSummarizing.collect { isCompressing = it } }
            launch { memory.usedTokens.collect { usedTokens = it } }
            launch { memory.budgetTokens.collect { budgetTokens = it } }
            launch { memory.isContextSizeLearned.collect { isContextSizeLearned = it } }
            memory.utilization.collect { utilization = it.coerceIn(0f, 1f) }
        }
    }

    /**
     * Stops following the previous session and resets to defaults. Without this, a stale
     * WARNING/CRITICAL banner (or a "Compressing…" spinner caught mid-flight) would keep showing
     * on a blank "New Chat" screen until the old collector happened to emit again.
     */
    fun reset() {
        subscriptionJob?.cancel()
        subscriptionJob = null
        pressureLevel = MemoryPressureLevel.NORMAL
        utilization = 0f
        usedTokens = 0
        budgetTokens = 0
        isCompressing = false
        isContextSizeLearned = false
    }

    /**
     * Triggers an aggressive (COMPACT-mode) summarization. [isCompressing] follows
     * [TokenAwareSummarizingMemory.isSummarizing], so it reflects real progress rather than
     * being set here.
     */
    fun compress(sessionId: String) {
        if (isCompressing) return

        scope.launch {
            try {
                val memory = withContext(Dispatchers.IO) {
                    chatSessionService.getMemoryForSession(sessionId)
                }
                if (memory != null) {
                    memory.forceCompact()
                } else {
                    log.warn("compressMemory: no memory in cache for session {}", sessionId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("compressMemory failed for session {}", sessionId, e)
            }
        }
    }
}
