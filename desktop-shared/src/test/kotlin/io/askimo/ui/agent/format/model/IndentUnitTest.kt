/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class IndentUnitTest {
    private val fallback = IndentUnit.spaces(4)

    @Test
    fun `uses the most common step between indented lines`() {
        val lines = listOf("a {", "  b {", "    c", "  }", "  d", "}")

        assertEquals(IndentUnit.spaces(2), detectIndentUnit(lines, fallback))
    }

    @Test
    fun `prefers the smaller step on a tie and ignores one-space steps`() {
        assertEquals(IndentUnit.spaces(2), detectIndentUnit(listOf("a", "  b", "a", "    b"), fallback))
        assertEquals(fallback, detectIndentUnit(listOf("a", " b", "  c"), fallback))
    }

    @Test
    fun `uses tabs when more lines start with a tab`() {
        assertEquals(IndentUnit.TAB, detectIndentUnit(listOf("a", "\tb", "\t\tc", "  d"), fallback))
    }

    @Test
    fun `falls back when nothing counted is indented`() {
        assertEquals(fallback, detectIndentUnit(listOf("a", "", "b"), fallback))
        assertEquals(fallback, detectIndentUnit(listOf("a", "   b"), fallback) { it == 1 })
    }
}
