/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EditorSearchTest {

    @Test
    fun `search finds non-overlapping matches without case sensitivity by default`() {
        val results = findEditorSearchMatches("Askimo askimo ASKIMO", "askimo", limit = 1_000)

        assertEquals(
            listOf(
                EditorSearchMatch(0, 6),
                EditorSearchMatch(7, 13),
                EditorSearchMatch(14, 20),
            ),
            results.matches,
        )
        assertEquals(false, results.isCapped)
    }

    @Test
    fun `search can match case-sensitively and reports capped results`() {
        val caseSensitive = findEditorSearchMatches("Aa aa AA", "Aa", caseSensitive = true, limit = 1_000)
        assertEquals(listOf(EditorSearchMatch(0, 2)), caseSensitive.matches)

        val capped = findEditorSearchMatches("x x x x", "x", limit = 2)
        assertEquals(listOf(EditorSearchMatch(0, 1), EditorSearchMatch(2, 3)), capped.matches)
        assertEquals(true, capped.isCapped)
    }
}
