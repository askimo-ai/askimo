/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

/** One level of indentation: a tab or a number of spaces. */
internal data class IndentUnit(val text: String) {
    companion object {
        val TAB = IndentUnit("\t")

        fun spaces(count: Int): IndentUnit = IndentUnit(" ".repeat(count))
    }
}

private const val MIN_SPACE_UNIT = 2
private const val MAX_SPACE_UNIT = 8

/**
 * The indentation [lines] already use. Tabs win when more lines start with a tab than with a space. Otherwise
 * the unit is the most common step, from 2 to 8 spaces, from one line to the next more indented one, the
 * smaller step on a tie. Blank lines and lines for which [isSkipped] is true are ignored. [fallback] is used
 * when nothing is indented.
 */
internal fun detectIndentUnit(
    lines: List<String>,
    fallback: IndentUnit,
    isSkipped: (Int) -> Boolean = { false },
): IndentUnit {
    var tabLines = 0
    var spaceLines = 0
    val steps = mutableMapOf<Int, Int>()
    var previousWidth = 0
    for ((index, line) in lines.withIndex()) {
        if (isSkipped(index) || line.isBlank()) continue
        val isTabIndented = line.first() == '\t'
        if (isTabIndented) tabLines++
        if (line.first() == ' ') spaceLines++
        val width = if (isTabIndented) 0 else line.takeWhile { it == ' ' }.length
        val step = width - previousWidth
        if (step in MIN_SPACE_UNIT..MAX_SPACE_UNIT) steps.merge(step, 1, Int::plus)
        previousWidth = width
    }
    val mostCommonStep = steps.entries
        .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key })
        ?.key
    return when {
        tabLines > spaceLines -> IndentUnit.TAB
        mostCommonStep != null -> IndentUnit.spaces(mostCommonStep)
        else -> fallback
    }
}
