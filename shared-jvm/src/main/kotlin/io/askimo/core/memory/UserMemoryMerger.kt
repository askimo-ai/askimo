/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import io.askimo.core.logging.logger
import io.askimo.core.util.JsonUtils.json

/**
 * Extracts stable user facts from a conversation and merges them into the persistent user
 * memory (see [UserMemorySummary.merge]).
 *
 * @param extractFacts Asks the model for user facts found in a conversation text
 * @param loadMemoryJson Returns the stored [UserMemorySummary] JSON, or null when none exists
 * @param saveMemoryJson Stores the merged [UserMemorySummary] JSON
 * @param onMerged Called after a successful save, e.g. to invalidate cached user memory
 */
internal class UserMemoryMerger(
    private val extractFacts: (conversationText: String) -> Map<String, String>,
    private val loadMemoryJson: () -> String?,
    private val saveMemoryJson: (String) -> Unit,
    private val onMerged: () -> Unit,
) {
    private val log = logger<UserMemoryMerger>()

    /** Never throws: a failed merge only costs the facts from this cycle. */
    fun merge(conversationText: String, sessionId: String) {
        try {
            val extracted = extractFacts(conversationText)
            if (extracted.isEmpty()) return

            val current = loadMemoryJson()
                ?.let { json.decodeFromString(UserMemorySummary.serializer(), it) }
                ?: UserMemorySummary()

            saveMemoryJson(json.encodeToString(UserMemorySummary.serializer(), current.merge(extracted)))
            onMerged()
            log.debug("Merged {} user memory facts for session {}", extracted.size, sessionId)
        } catch (e: Exception) {
            log.warn("Failed to merge user memory for session {}: {}", sessionId, e.message)
        }
    }
}
