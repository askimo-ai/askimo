/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.math

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MathRangesTest {
    private fun ranges(text: String): List<Triple<IntRange, String, Boolean>> = findMathRanges(text).map { Triple(it.range, it.content, it.isDisplay) }

    @Test
    fun `plain text has no math`() {
        assertTrue(findMathRanges("just some words, 1 + 1 and 100%").isEmpty())
        assertTrue(findMathRanges("").isEmpty())
    }

    @Test
    fun `backslash bracket delimiters are display math`() {
        assertEquals(listOf(Triple(0..6, "x^2", true)), ranges("""\[x^2\]"""))
    }

    @Test
    fun `bare bracket delimiters are display math when the markdown parser stripped the backslash`() {
        assertEquals(listOf(Triple(3..7, "a+b", true)), ranges("is [a+b] ok"))
    }

    @Test
    fun `brackets around plain numbers are not math`() {
        assertTrue(findMathRanges("see [123]").isEmpty())
    }

    @Test
    fun `an unclosed bracket is not math`() {
        assertTrue(findMathRanges("""\[x + y""").isEmpty())
    }

    @Test
    fun `a bracket without formula content extends to the next closing bracket that has some`() {
        assertEquals(listOf(Triple(0..11, "12] and [x", true)), ranges("[12] and [x]"))
    }

    @Test
    fun `paren delimiters are inline math`() {
        assertEquals(listOf(Triple(0..4, "x", false)), ranges("""\(x\)"""))
    }

    @Test
    fun `paren delimiters around plain numbers are not math`() {
        assertTrue(findMathRanges("""\(12\)""").isEmpty())
    }

    @Test
    fun `single dollar delimiters are inline math`() {
        assertEquals(listOf(Triple(2..4, "x", false)), ranges("a ${'$'}x${'$'} b"))
    }

    @Test
    fun `double dollar delimiters are display math`() {
        assertEquals(listOf(Triple(0..4, "x", true)), ranges("${'$'}${'$'}x${'$'}${'$'}"))
    }

    @Test
    fun `a single dollar expression does not span lines`() {
        assertTrue(findMathRanges("${'$'}a\nb${'$'}").isEmpty())
    }

    @Test
    fun `expressions are returned in text order whatever delimiter found them`() {
        assertEquals(
            listOf(
                Triple(0..2, "a", false),
                Triple(8..12, "b", false),
                Triple(18..20, "c", true),
            ),
            ranges("""${'$'}a${'$'} and \(b\) and [c]"""),
        )
    }

    @Test
    fun `adjacent paren expressions are both found`() {
        assertEquals(
            listOf(Triple(0..4, "a", false), Triple(6..10, "b", false)),
            ranges("""\(a\) \(b\)"""),
        )
    }

    @Test
    fun `a paren expression inside a display expression is dropped`() {
        assertEquals(listOf(Triple(0..12, """a \(b\) c""", true)), ranges("""\[a \(b\) c\]"""))
    }

    @Test
    fun `a dollar expression overlapping a bracket expression is dropped`() {
        assertEquals(listOf(Triple(0..5, "a ${'$'}b", true)), ranges("[a ${'$'}b] c${'$'}"))
    }
}
