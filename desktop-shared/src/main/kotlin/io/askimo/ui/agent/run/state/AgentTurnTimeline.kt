/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.agent.ExternalAgent
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.dto.appendDeduped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/**
 * Chronologically-ordered timeline of the turn currently in flight, and the id of the turn that
 * may still write to it.
 */
internal class AgentTurnTimeline {
    var entries by mutableStateOf(emptyList<TurnTimelineEntry>())
        private set

    /**
     * Guards every read-modify-write of [entries]. [ExternalAgent.run]'s stream callbacks fire
     * from whatever IO thread reads the agent process's stdout, and their mutations run on
     * [Dispatchers.Default] — a multi-threaded pool (this project has no `Dispatchers.Main`
     * artifact on the classpath, see [io.askimo.ui.session.SessionManager]). Without this lock,
     * two writers could race on the unsynchronized read-modify-write and one could silently
     * clobber the other's entry. Mirrors [io.askimo.ui.session.SessionManager]'s own
     * `mutex.withLock` guard around its equivalent timeline mutations.
     */
    private val mutex = Mutex()

    /**
     * Monotonically-increasing id of the turn currently allowed to mutate [entries]. A turn
     * captures the value returned by [nextTurn] when it starts and passes it to every [append];
     * any reset point (new conversation, preload, the next turn) calls [nextTurn] first. This
     * lets [append] reject writes from a *stale* turn's callback — one already in flight when
     * the reset happened — which mutual exclusion alone cannot prevent: a mutex only makes
     * concurrent writes atomic, it says nothing about a late write from a superseded turn
     * landing after a reset. Atomic because [nextTurn] runs on the UI thread while [append]
     * reads it from arbitrary pool threads.
     */
    private val currentTurnId = AtomicLong(0L)

    /** Advances the turn id and returns it, invalidating every earlier turn's in-flight [append] calls. */
    fun nextTurn(): Long = currentTurnId.incrementAndGet()

    fun isCurrent(turnId: Long): Boolean = turnId == currentTurnId.get()

    val currentTurn: Long
        get() = currentTurnId.get()

    /**
     * Atomically completes any still-running tool entry and appends [entry], unless [turnId]
     * has since been superseded — then the write is dropped instead of corrupting the
     * now-unrelated timeline.
     */
    suspend fun append(turnId: Long, entry: TurnTimelineEntry) {
        mutex.withLock {
            if (isCurrent(turnId)) {
                completeRunningTools()
                entries = entries.appendDeduped(entry)
            }
        }
    }

    /** Clears the timeline for a new turn or conversation; pairs with a [nextTurn] call so stale callbacks are rejected whenever this runs. */
    suspend fun reset() {
        mutex.withLock {
            entries = emptyList()
        }
    }

    /**
     * Marks the last running tool as done, since no later event arrived to do it, and returns the
     * final timeline. The snapshot is taken while holding the lock, so a callback still in flight
     * cannot append between the two.
     */
    suspend fun finish(): List<TurnTimelineEntry> = mutex.withLock {
        completeRunningTools()
        entries
    }

    /**
     * Flips every still-[ToolCallStatus.RUNNING] tool entry to [ToolCallStatus.DONE], preserving
     * position and [ToolCallInfo.startedAtMillis]. Called before appending any other event,
     * since that arrival is the only signal [ExternalAgent.run] gives that a tool call has
     * finished — it only reports a call at the moment it's invoked.
     *
     * Callers must hold [mutex].
     */
    private fun completeRunningTools() {
        if (entries.none { it is TurnTimelineEntry.Tool && it.toolCall.status == ToolCallStatus.RUNNING }) return
        entries = entries.map { entry ->
            if (entry is TurnTimelineEntry.Tool && entry.toolCall.status == ToolCallStatus.RUNNING) {
                TurnTimelineEntry.Tool(entry.toolCall.copy(status = ToolCallStatus.DONE))
            } else {
                entry
            }
        }
    }
}
