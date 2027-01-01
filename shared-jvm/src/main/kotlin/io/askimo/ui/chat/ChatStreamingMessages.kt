/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.dto.ChatMessageDTO

/**
 * Pure list updates for placing a streaming AI reply in the message list.
 *
 * A streaming reply is a temporary AI message with `id == null`. In retry mode it goes at
 * `retryPosition` (right after the outdated AI message); otherwise it replaces a trailing
 * AI message or is appended.
 */
internal object ChatStreamingMessages {

    /** Whether a temporary (id=null) AI message is already present. */
    fun hasPlaceholder(messages: List<ChatMessageDTO>): Boolean = messages.any { !it.isUser && it.id == null }

    /** First-time placement of a new streaming bubble. */
    fun insert(messages: List<ChatMessageDTO>, message: ChatMessageDTO, retryPosition: Int?): List<ChatMessageDTO> = if (retryPosition != null) {
        messages.toMutableList().apply { add(retryPosition, message) }
    } else {
        replaceTrailingAiOrAppend(messages, message)
    }

    /** Updates the streaming bubble in place, or places it if it doesn't exist yet. */
    fun upsert(messages: List<ChatMessageDTO>, message: ChatMessageDTO, retryPosition: Int?): List<ChatMessageDTO> {
        if (retryPosition == null) return replaceTrailingAiOrAppend(messages, message)
        val list = messages.toMutableList()
        val existing = list.getOrNull(retryPosition)
        if (existing != null && !existing.isUser && existing.id == null) {
            list[retryPosition] = message
        } else {
            list.add(retryPosition, message)
        }
        return list
    }

    /**
     * Replaces the streaming bubble with the persisted reply once the turn completes. In retry
     * mode the temporary message (or, failing that, the last AI message) is replaced in place.
     */
    fun replaceWithSaved(messages: List<ChatMessageDTO>, saved: ChatMessageDTO, retryPosition: Int?): List<ChatMessageDTO> {
        if (retryPosition == null) return replaceTrailingAiOrAppend(messages, saved)
        val list = messages.toMutableList()
        val tempIndex = list.indexOfLast { !it.isUser && it.id == null }
        val targetIndex = if (tempIndex >= 0) tempIndex else list.indexOfLast { !it.isUser }
        if (targetIndex >= 0) list[targetIndex] = saved else list.add(saved)
        return list
    }

    /** Replaces the last temporary message with [failed], or appends it when there is none. */
    fun replaceTemporary(messages: List<ChatMessageDTO>, failed: ChatMessageDTO): List<ChatMessageDTO> = messages.toMutableList().apply {
        val tempIndex = indexOfLast { !it.isUser && it.id == null }
        if (tempIndex >= 0) this[tempIndex] = failed else add(failed)
    }

    /** Marks the message at [fromIndex] and everything after it as outdated; a negative index changes nothing. */
    fun markOutdatedFrom(messages: List<ChatMessageDTO>, fromIndex: Int): List<ChatMessageDTO> {
        if (fromIndex < 0) return messages
        return messages.mapIndexed { index, message -> if (index >= fromIndex) message.copy(isOutdated = true) else message }
    }

    private fun replaceTrailingAiOrAppend(messages: List<ChatMessageDTO>, message: ChatMessageDTO): List<ChatMessageDTO> {
        val last = messages.lastOrNull()
        return if (last != null && !last.isUser) messages.dropLast(1) + message else messages + message
    }
}
