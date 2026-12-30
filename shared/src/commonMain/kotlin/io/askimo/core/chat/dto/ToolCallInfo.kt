/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.time.Clock

/**
 * Status of a single tool call made by the AI during a streaming response.
 */
@Serializable
enum class ToolCallStatus {
    /** The tool has been requested and is currently executing. */
    RUNNING,

    /** The tool has finished executing successfully. */
    DONE,
}

/**
 * Represents a single tool call made by the AI during a streaming response.
 *
 * Persisted as part of a turn's ordered content blocks — see [TurnTimelineEntry] — for both
 * agentic runs and regular chat, since knowing which tools were used, in order, is a useful
 * audit trail. Raw "thinking"/reasoning content is deliberately NOT persisted alongside it
 * (session-only).
 *
 * [arguments]/[result] are kept **full/untruncated** in the live, in-session timeline — a
 * `Write`/`Edit` tool's `content`/`new_string` argument is often the AI's actual "response"
 * for that turn and should be fully visible while the run is happening. Truncation to
 * [MAX_FIELD_LENGTH] (see [truncated]) is applied only once, right before persisting a turn
 * (via [io.askimo.core.chat.dto.truncatedForStorage]) — some tools can otherwise produce
 * megabytes of raw text, bloating the persisted `content_json` column and any sync payload.
 * Once truncated, these fields still retain enough raw content to stay useful for
 * debugging/audit — just not unbounded.
 *
 * @property toolName     The name of the tool being called (e.g. "weather_lookup", "read_file")
 * @property status       Current execution status: [ToolCallStatus.RUNNING] or [ToolCallStatus.DONE]
 * @property arguments    Raw JSON arguments string passed to the tool (available from the start)
 * @property result       Tool output text; null while still running or if the tool produced no output
 * @property hasFailed    Whether the tool execution ended with an error
 * @property startedAtMillis Wall-clock start time, used to render a live "still running... Ns"
 *   elapsed timer while [status] is [ToolCallStatus.RUNNING] — without it, a long-running tool
 *   gives no feedback that the AI is still working. Marked [Transient] — session-only, never
 *   persisted, since it's meaningless for historical tool calls loaded back from `content_json`.
 * @property requestId    `ToolExecutionRequest.id`, the model's unique id for this specific
 *   invocation. Used only to match a RUNNING entry to its DONE update when the same tool is
 *   called more than once with identical arguments in one parallel batch — `(toolName,
 *   arguments)` alone can't distinguish those. Marked [Transient]: meaningless once reloaded
 *   from persisted `content_json`, and not every tool-calling model provider supplies one.
 * @property display      What the call did (read a file, ran a command, …) for a readable row;
 *   `null` for tools no mapper recognizes, chat-mode tools and turns saved before it existed.
 *   Persisted, so reloaded turns render the same rows as live ones.
 */
@Serializable
data class ToolCallInfo(
    val toolName: String,
    val status: ToolCallStatus,
    val arguments: String? = null,
    val result: String? = null,
    val hasFailed: Boolean = false,
    @Transient val startedAtMillis: Long = Clock.System.now().toEpochMilliseconds(),
    @Transient val requestId: String? = null,
    val display: ToolCallDisplay? = null,
) {
    companion object {
        /** Max length of [arguments]/[result] before truncation — see [truncated]. */
        const val MAX_FIELD_LENGTH = 1_000

        /**
         * Builds a [ToolCallInfo] with [arguments]/[result] truncated to [MAX_FIELD_LENGTH] and
         * [display] capped (see [ToolCallDisplay.capped]).
         * Call only once, right before persisting a turn — see
         * [io.askimo.core.chat.dto.truncatedForStorage] — never at live construction time
         * (the in-memory/UI timeline should always see the full content).
         */
        fun truncated(
            toolName: String,
            status: ToolCallStatus,
            arguments: String? = null,
            result: String? = null,
            hasFailed: Boolean = false,
            startedAtMillis: Long = Clock.System.now().toEpochMilliseconds(),
            display: ToolCallDisplay? = null,
        ): ToolCallInfo = ToolCallInfo(
            toolName = toolName,
            status = status,
            arguments = arguments?.truncateField(),
            result = result?.truncateField(),
            hasFailed = hasFailed,
            startedAtMillis = startedAtMillis,
            display = display?.capped(),
        )

        private fun String.truncateField(): String = if (length > MAX_FIELD_LENGTH) take(MAX_FIELD_LENGTH) + "…" else this
    }
}
