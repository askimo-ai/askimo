/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.dto.ChatMessageDTO
import kotlin.time.Instant

/** Polls [condition] until it holds; collaborators hop to Dispatchers.IO, which tests can't control. */
internal fun eventually(timeoutMillis: Long = 2_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (!condition()) {
        check(System.currentTimeMillis() < deadline) { "Condition not met within ${timeoutMillis}ms" }
        Thread.sleep(10)
    }
}

internal fun userMessage(id: String, content: String = id) = ChatMessageDTO(id = id, content = content, isUser = true, timestamp = Instant.fromEpochSeconds(1))

internal fun aiMessage(id: String?, content: String = id.orEmpty()) = ChatMessageDTO(id = id, content = content, isUser = false, timestamp = id?.let { Instant.fromEpochSeconds(2) })
