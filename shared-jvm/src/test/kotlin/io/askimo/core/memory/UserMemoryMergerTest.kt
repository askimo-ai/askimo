/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import io.askimo.core.util.JsonUtils.json
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UserMemoryMergerTest {

    private var stored: String? = null
    private var mergedCount = 0

    private fun merger(extractFacts: (String) -> Map<String, String>) = UserMemoryMerger(
        extractFacts = extractFacts,
        loadMemoryJson = { stored },
        saveMemoryJson = { stored = it },
        onMerged = { mergedCount++ },
    )

    private fun storedFacts(): Map<String, String> = json.decodeFromString(UserMemorySummary.serializer(), stored!!).facts

    @Test
    fun `new facts are merged into the stored memory`() {
        stored = json.encodeToString(UserMemorySummary.serializer(), UserMemorySummary(mapOf("role" to "developer")))

        merger { mapOf("role" to "lead", "language" to "Kotlin") }.merge("conversation", "s1")

        assertEquals(mapOf("role" to "developer, lead", "language" to "Kotlin"), storedFacts())
        assertEquals(1, mergedCount)
    }

    @Test
    fun `facts are saved when nothing was stored before`() {
        merger { mapOf("language" to "Kotlin") }.merge("conversation", "s1")

        assertEquals(mapOf("language" to "Kotlin"), storedFacts())
    }

    @Test
    fun `nothing is saved when no facts are found`() {
        merger { emptyMap() }.merge("conversation", "s1")

        assertNull(stored)
        assertEquals(0, mergedCount)
    }

    @Test
    fun `a failing extraction is swallowed`() {
        merger { error("model unavailable") }.merge("conversation", "s1")

        assertNull(stored)
        assertEquals(0, mergedCount)
    }
}
