/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.chat.service

import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.memory.MemoryMessage
import kotlin.time.toJavaInstant

/**
 * Convert a persisted [ChatMessage] (DB/display row) to a [MemoryMessage] for
 * reconstructing a session's working memory (fork, turn deletion, or reload after an
 * edit/retry).
 *
 * Tool-call metadata (toolCallId/toolName/toolExecutionRequests) is intentionally
 * not carried over here. It only exists to pair tool_use/tool_result blocks for
 * providers that validate that pairing — it doesn't affect future AI answers.
 * loadFromFilteredMemory() silently drops any TOOL_EXECUTION_RESULT_MESSAGE row
 * missing this metadata (see MemoryMessage.toChatMessage()), which is fine here:
 * the conversational text content is preserved either way, and [ChatMessage] never
 * carried this metadata in the first place — it only lives on a session's own
 * persisted MemoryMessage rows.
 */
internal fun ChatMessage.toMemoryMessage(): MemoryMessage = MemoryMessage(
    content = content,
    type = role.value,
    createdAt = createdAt.toJavaInstant(),
)
