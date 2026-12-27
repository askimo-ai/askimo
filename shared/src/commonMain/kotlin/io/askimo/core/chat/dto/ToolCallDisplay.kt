/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.dto

import kotlinx.serialization.Serializable

/** What a tool call did, independent of which agent or tool name made it. */
@Serializable
enum class ToolCallKind {
    READ,
    EDIT,
    CREATE,
    DELETE,
    MOVE,
    SEARCH,
    LIST,
    EXECUTE,
    FETCH,
    WEB_SEARCH,
    PLAN,
    SKILL,
    OTHER,
}

/**
 * Structured, agent-neutral description of a tool call, built from the agent's raw tool input at
 * capture time so the UI can render "Read TerminalPanel.kt L1–90" instead of the raw JSON.
 *
 * @property kind      The kind of operation the tool call performed.
 * @property paths     Files the call touches, as the agent gave them (absolute or relative to the
 *                     workspace). For [ToolCallKind.MOVE]: `[from, to]`.
 * @property startLine 1-based first line, or `null` when the call covers the whole file.
 * @property endLine   1-based last line (inclusive). `null` with a [startLine] means "to the end".
 * @property subject   The command ([ToolCallKind.EXECUTE]), pattern ([ToolCallKind.SEARCH]),
 *                     query ([ToolCallKind.WEB_SEARCH]), URL ([ToolCallKind.FETCH]) or skill name
 *                     ([ToolCallKind.SKILL]).
 * @property scope     Where a [ToolCallKind.SEARCH] looked: a folder or a glob.
 * @property exitCode  Exit code of an [ToolCallKind.EXECUTE] call, when the agent reports it.
 */
@Serializable
data class ToolCallDisplay(
    val kind: ToolCallKind,
    val paths: List<String> = emptyList(),
    val startLine: Int? = null,
    val endLine: Int? = null,
    val subject: String? = null,
    val scope: String? = null,
    val exitCode: Int? = null,
) {
    /** Bounded copy for persisting, like [ToolCallInfo.truncated] for the raw fields. */
    fun capped(): ToolCallDisplay = copy(
        paths = paths.take(MAX_PATHS),
        subject = subject?.capped(),
        scope = scope?.capped(),
    )

    companion object {
        const val MAX_TEXT_LENGTH = 500
        const val MAX_PATHS = 20

        private fun String.capped(): String = if (length > MAX_TEXT_LENGTH) take(MAX_TEXT_LENGTH) + "…" else this
    }
}
