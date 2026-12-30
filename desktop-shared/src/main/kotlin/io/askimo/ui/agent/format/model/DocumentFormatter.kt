/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

import io.askimo.core.language.CodeLanguage
import io.askimo.core.language.Formatting

/** The outcome of Format Document. */
internal sealed interface FormatResult {
    data class Formatted(val text: String) : FormatResult

    /** The text is already formatted, or has nothing to format. */
    data object Unchanged : FormatResult

    /** The text can't be formatted because of the problem at [offset], which is on 1-based [line] and [column]. */
    data class Problem(
        val line: Int,
        val column: Int,
        val offset: Int,
        val kind: FormatProblemKind,
        val detail: String? = null,
    ) : FormatFailure

    /** The formatter would have changed more than whitespace, so its result was dropped. */
    data object Unsafe : FormatFailure
}

/** A result that leaves the text unchanged and is shown to the user. */
internal sealed interface FormatFailure : FormatResult

/** A [failure] found in [text]; the editor shows it only while its text is still [text]. */
internal data class ShownFormatFailure(val text: String, val failure: FormatFailure)

internal enum class FormatProblemKind {
    /** [FormatResult.Problem.detail] is the text found. */
    UNEXPECTED,
    UNEXPECTED_END,
    UNCLOSED_STRING,
    UNCLOSED_COMMENT,
    INVALID_NUMBER,
    INVALID_ESCAPE,

    /** [FormatResult.Problem.detail] is the bracket left open. */
    UNCLOSED_BRACKET,
}

/** A problem a formatter found at [offset], before the offset is turned into a line and column. */
internal data class FormatProblemAt(val offset: Int, val kind: FormatProblemKind, val detail: String? = null)

/** What a single formatter returns; [formatDocument] checks it before it reaches the editor. */
internal sealed interface FormatterOutput {
    data class Text(val text: String) : FormatterOutput

    data class Failed(val problem: FormatProblemAt) : FormatterOutput

    data object Unsafe : FormatterOutput
}

/**
 * Formats [text] as [language], changing only whitespace: JSON is pretty-printed and brace languages are
 * re-indented. Returns [FormatResult.Unchanged] for a language without a formatter.
 */
internal fun formatDocument(text: String, language: CodeLanguage): FormatResult {
    val output = when (language.formatting) {
        Formatting.JSON -> formatJson(text)
        Formatting.BRACE_INDENT -> formatBraceIndent(text, language)
        null -> return FormatResult.Unchanged
    }
    return when (output) {
        is FormatterOutput.Text -> when {
            output.text == text -> FormatResult.Unchanged
            !hasSameNonWhitespace(text, output.text) -> FormatResult.Unsafe
            else -> FormatResult.Formatted(output.text)
        }

        is FormatterOutput.Failed -> problemAt(text, output.problem)

        FormatterOutput.Unsafe -> FormatResult.Unsafe
    }
}

private fun problemAt(text: String, problem: FormatProblemAt): FormatResult.Problem {
    val offset = problem.offset.coerceIn(0, text.length)
    val lineStart = text.lastIndexOf('\n', offset - 1) + 1
    val line = (0 until offset).count { text[it] == '\n' } + 1
    return FormatResult.Problem(line, offset - lineStart + 1, offset, problem.kind, problem.detail)
}

/** True when [first] and [second] differ only in whitespace. */
internal fun hasSameNonWhitespace(first: String, second: String): Boolean {
    var firstIndex = 0
    var secondIndex = 0
    var isSame = true
    while (isSame) {
        while (firstIndex < first.length && first[firstIndex].isWhitespace()) firstIndex++
        while (secondIndex < second.length && second[secondIndex].isWhitespace()) secondIndex++
        val isFirstDone = firstIndex == first.length
        val isSecondDone = secondIndex == second.length
        if (isFirstDone || isSecondDone) return isFirstDone && isSecondDone
        isSame = first[firstIndex] == second[secondIndex]
        firstIndex++
        secondIndex++
    }
    return false
}
