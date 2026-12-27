/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.chat.dto.ToolCallDisplay

/**
 * A tool the agent invoked (read a file, ran a command, …), as reported to
 * [ExternalAgent.run]'s `onToolCall`.
 *
 * @property name     The tool's name, or the agent's title for it (ACP agents send titles such as
 *                    "Viewing …").
 * @property rawInput The tool input as the agent sent it — JSON where the agent provides it — kept
 *                    full/untruncated; only the copy persisted to `content_json` is capped (see
 *                    [io.askimo.core.chat.dto.truncatedForStorage]).
 * @property display  What the call did, for a readable row; `null` when no mapper recognizes it.
 */
data class AgentToolCall(
    val name: String,
    val rawInput: String? = null,
    val display: ToolCallDisplay? = null,
)
