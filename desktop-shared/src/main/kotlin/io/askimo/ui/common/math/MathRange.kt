/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.math

/**
 * An inline math expression found in running text.
 *
 * @property range Inclusive character range of the whole expression, delimiters included.
 * @property content The expression between the delimiters.
 * @property isDisplay Whether the expression used a display delimiter (`\[ \]`, `[ ]` or `$$ $$`).
 */
internal data class MathRange(
    val range: IntRange,
    val content: String,
    val isDisplay: Boolean,
)

// Only text that looks like a formula (letters, operators, braces, ...) is treated as math
private val MATH_CONTENT_REGEX = Regex("[a-zA-Z\\\\^_{}=+\\-*/()]")
private val DOLLAR_MATH_REGEX = """\$\$(.+?)\$\$|\$([^\$\n]+?)\$""".toRegex()

/**
 * Finds the math expressions in [text], ordered by position and never overlapping.
 *
 * Recognized delimiters, in order of precedence: `\[ \]` or a bare `[ ]` (the markdown parser may
 * strip the backslash), `\( \)`, then `$$ $$` and `$ $`. When two candidates overlap, the one found
 * by the earlier delimiter family wins.
 */
internal fun findMathRanges(text: String): List<MathRange> {
    val found = mutableListOf<MathRange>()
    found += findBracketMath(text)
    findParenMath(text).forEach { found.addIfFree(it) }
    DOLLAR_MATH_REGEX.findAll(text).forEach { match ->
        found.addIfFree(
            MathRange(
                range = match.range,
                content = match.groupValues[1].ifEmpty { match.groupValues[2] },
                isDisplay = match.value.startsWith("$$"),
            ),
        )
    }
    return found.sortedBy { it.range.first }
}

private fun findBracketMath(text: String): List<MathRange> {
    val found = mutableListOf<MathRange>()
    var i = 0
    while (i < text.length) {
        val math = matchBracketMath(text, i)
        if (math == null) {
            i++
        } else {
            found += math
            i = math.range.last + 1
        }
    }
    return found
}

private fun matchBracketMath(text: String, start: Int): MathRange? {
    val hasBackslash = text.startsWith("\\[", start)
    val isOpenBracket = text[start] == '[' && (start == 0 || text[start - 1] != '\\')
    if (!hasBackslash && !isOpenBracket) return null

    val contentStart = if (hasBackslash) start + 2 else start + 1
    for (j in contentStart until text.length) {
        val hasEndBackslash = text.startsWith("\\]", j)
        val isCloseBracket = text[j] == ']' && (j == 0 || text[j - 1] != '\\')
        if (!hasEndBackslash && !isCloseBracket) continue

        val content = text.substring(contentStart, j)
        if (MATH_CONTENT_REGEX.containsMatchIn(content)) {
            val end = if (hasEndBackslash) j + 1 else j
            return MathRange(start..end, content, isDisplay = true)
        }
    }
    return null
}

private fun findParenMath(text: String): List<MathRange> {
    val found = mutableListOf<MathRange>()
    var i = 0
    while (i < text.length - 1) {
        val math = matchParenMath(text, i)
        if (math == null) {
            i++
        } else {
            found += math
            i = math.range.last + 1
        }
    }
    return found
}

private fun matchParenMath(text: String, start: Int): MathRange? {
    if (!text.startsWith("\\(", start)) return null

    val contentStart = start + 2
    for (j in contentStart until text.length - 1) {
        if (!text.startsWith("\\)", j)) continue

        val content = text.substring(contentStart, j)
        if (MATH_CONTENT_REGEX.containsMatchIn(content)) {
            return MathRange(start..j + 1, content, isDisplay = false)
        }
    }
    return null
}

private fun MutableList<MathRange>.addIfFree(candidate: MathRange) {
    if (none { it.range.overlaps(candidate.range) }) add(candidate)
}

private fun IntRange.overlaps(other: IntRange): Boolean = first in other || last in other || other.first in this || other.last in this
