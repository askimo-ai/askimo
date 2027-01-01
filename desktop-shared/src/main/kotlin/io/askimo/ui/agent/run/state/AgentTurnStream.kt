/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentToolCall
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.ui.common.OrderedEventQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job

/**
 * The stream events of one agent turn. The agent calls [onToken], [onToolCall], [onStatus] and
 * [onThinking] from its own reader thread; each event reaches [timeline] through one
 * single-consumer [OrderedEventQueue], so events apply in arrival order (see that class for why
 * a `launch` per callback would not keep it).
 *
 * The queue and the job draining it live in this per-turn object, so a turn always closes and
 * joins its own queue, never the one of a turn that started after it.
 */
internal class AgentTurnStream(
    val turnId: Long,
    private val timeline: AgentTurnTimeline,
    private val onEvent: () -> Unit,
) {
    private val queue = OrderedEventQueue()

    @Volatile
    private var processingJob: Job? = null

    private val fullResponse = StringBuilder()

    /**
     * The text shown for this turn while it is the current one. It stops growing once a reset or
     * a newer turn supersedes it, so a late token cannot change a turn that was already finished.
     */
    @Volatile
    var liveResponse: String = ""
        private set

    /** Every token this turn received, including the ones after it was superseded. */
    val response: String
        get() = fullResponse.toString()

    fun start(scope: CoroutineScope): Job = queue.startProcessing(scope).also { processingJob = it }

    fun enqueue(action: suspend () -> Unit) {
        queue.enqueue(action)
    }

    /** Stops taking events and waits until every event already received has been applied. */
    suspend fun drain() {
        queue.close()
        processingJob?.join()
    }

    fun onToken(token: String) {
        fullResponse.append(token)
        if (timeline.isCurrent(turnId)) liveResponse += token
        append { TurnTimelineEntry.Token(token) }
    }

    fun onToolCall(call: AgentToolCall) {
        append {
            TurnTimelineEntry.Tool(
                ToolCallInfo(toolName = call.name, status = ToolCallStatus.RUNNING, arguments = call.rawInput, display = call.display),
            )
        }
    }

    fun onStatus(status: String) {
        append { TurnTimelineEntry.Status(status) }
    }

    fun onThinking(chunk: String) {
        append { TurnTimelineEntry.Thinking(chunk) }
    }

    private fun append(entry: () -> TurnTimelineEntry) {
        queue.enqueue {
            onEvent()
            timeline.append(turnId, entry())
        }
    }
}
