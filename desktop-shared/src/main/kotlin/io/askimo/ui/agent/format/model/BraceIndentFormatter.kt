/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

import io.askimo.core.language.CodeLanguage
import io.askimo.ui.agent.common.model.CodeSpan
import io.askimo.ui.agent.common.model.CodeSpanKind
import io.askimo.ui.agent.common.model.lineStartOffsets
import io.askimo.ui.agent.common.model.logicalLineAt
import io.askimo.ui.agent.common.model.scanCodeText

private const val OPENERS = "{[("
private const val CLOSERS = "}])"
private val OPENER_OF = mapOf('}' to '{', ']' to '[', ')' to '(')
private val DIRECTIVE_LANGUAGES = setOf(CodeLanguage.C, CodeLanguage.CPP, CodeLanguage.CSHARP)
private val SWIFT_DIRECTIVE = Regex("""^#(if|elseif|else|endif)\b""")
private val SWITCH_LABEL = Regex("""^(case\b|default\s*(:|->)|@unknown\s+default\b)""")
private val CPP_ACCESS_SPECIFIER = Regex("""^((public|protected|private)(\s+slots)?|signals|Q_SIGNALS|Q_SLOTS)\s*:(?!:)""")
private val CONTROL_WORDS = setOf("if", "for", "while", "foreach")
private val BRACELESS_WORDS = setOf("else", "do")
private val HEADER_WORDS = setOf("throws", "extends", "implements", "where")
private val CONTINUATION_PREFIXES = listOf("?.", "?:", "??", "&&", "||")
private val SPACED_OPERATORS = listOf(
    "===", "!==", "==", "!=", "<=", ">=", "<<", ">>", "=>", "->",
    "+", "-", "*", "/", "%", "|", "&", "^", "<", ">", "=", "?", ":",
)
private val OPERATOR_ENDINGS = listOf("?:", "->", "=>", "&&", "||", "??", "<<")
private val NON_OPERATOR_ENDINGS = listOf("++", "--", ".*", "..", ">>")
private const val OPERATOR_END_CHARS = "=+-*/%|&^."
private val SWITCH_WORD = Regex("""\bswitch\b""")
private val GO_SELECT_WORD = Regex("""\bselect\b""")

/**
 * Re-indents [text] by its brackets: each `{`, `[` or `(` left open at the end of a line indents the lines
 * after it by one unit, until its closer. Continued statements, bodies of `if`/`for`/`while` without braces,
 * `case` labels and C++ access specifiers get their usual indentation. Only the whitespace at the start of
 * lines changes; lines inside strings and preprocessor lines are kept as they are, and the later lines of a
 * block comment or JSX element move with its first line.
 */
internal fun formatBraceIndent(text: String, language: CodeLanguage): FormatterOutput {
    val scan = scanCodeText(text, language, isEmbeddedMarkupRecognized = true)
    val unclosed = scan.unclosed
    if (unclosed != null) {
        val kind = if (unclosed.kind == CodeSpanKind.COMMENT) FormatProblemKind.UNCLOSED_COMMENT else FormatProblemKind.UNCLOSED_STRING
        return FormatterOutput.Failed(FormatProblemAt(unclosed.start, kind))
    }
    val lines = sourceLines(text, scan.spans, language)
    val fallback = if (language == CodeLanguage.GO) IndentUnit.TAB else IndentUnit.spaces(4)
    val unit = detectIndentUnit(lines.map { it.text }, fallback) { lines[it].kind !in RECOMPUTED_KINDS }
    return BraceIndenter(language, lines, unit).indent()
}

private enum class LineKind {
    /** Starts inside a string or PHP's inline text: kept as it is. */
    KEPT,

    /** Starts inside a block comment or JSX element: moves with the line where that starts. */
    SHIFTED,
    BLANK,
    DIRECTIVE,
    COMMENT,
    CODE,
}

private val RECOMPUTED_KINDS = setOf(LineKind.COMMENT, LineKind.CODE)

private data class Bracket(val char: Char, val offset: Int, val codeIndex: Int)

/**
 * One line of the source, without its line break. [code] is the line's code with comments blanked out and each
 * string or JSX element shortened to `"`.
 */
private class SourceLine(
    val start: Int,
    val text: String,
    val carriageReturn: String,
    val startSpan: CodeSpan?,
    val code: String,
    val brackets: List<Bracket>,
    val isTemplateEnd: Boolean,
) {
    var kind = LineKind.CODE
}

private fun sourceLines(text: String, spans: List<CodeSpan>, language: CodeLanguage): List<SourceLine> {
    val starts = lineStartOffsets(text)
    var spanIndex = 0
    val lines = starts.indices.map { line ->
        val start = starts[line]
        val lineBreak = if (line + 1 < starts.size) starts[line + 1] - 1 else text.length
        val end = if (lineBreak > start && text[lineBreak - 1] == '\r') lineBreak - 1 else lineBreak
        while (spanIndex < spans.size && spans[spanIndex].end <= start) spanIndex++
        buildSourceLine(text, spans, spanIndex, start, end, lineBreak)
    }
    classifyLines(lines, language)
    return lines
}

private fun buildSourceLine(
    text: String,
    spans: List<CodeSpan>,
    spanIndex: Int,
    start: Int,
    end: Int,
    lineBreak: Int,
): SourceLine {
    val first = spans.getOrNull(spanIndex)?.takeIf { it.start <= start && it.kind != CodeSpanKind.CODE }
    val startSpan = first?.takeIf { it.start < start || it.kind == CodeSpanKind.TEMPLATE_TEXT }
    val code = StringBuilder()
    val brackets = mutableListOf<Bracket>()
    var isTemplateEnd = false
    var index = spanIndex
    while (index < spans.size && spans[index].start < end) {
        val span = spans[index]
        when (span.kind) {
            CodeSpanKind.CODE -> appendCodeSpan(text, span, start, end, code, brackets)

            CodeSpanKind.STRING, CodeSpanKind.MARKUP -> if (span.start >= start || span.end <= end) code.append('"')

            CodeSpanKind.COMMENT -> code.append(' ')

            CodeSpanKind.TEMPLATE_TEXT -> {
                code.append(' ')
                if (span.end in (start + 1)..lineBreak && span.end < text.length) isTemplateEnd = true
            }
        }
        index++
    }
    return SourceLine(start, text.substring(start, end), text.substring(end, lineBreak), startSpan, code.toString(), brackets, isTemplateEnd)
}

private fun appendCodeSpan(text: String, span: CodeSpan, start: Int, end: Int, code: StringBuilder, brackets: MutableList<Bracket>) {
    for (offset in maxOf(span.start, start) until minOf(span.end, end)) {
        val char = text[offset]
        if (char in OPENERS || char in CLOSERS) brackets += Bracket(char, offset, code.length)
        code.append(char)
    }
}

private fun classifyLines(lines: List<SourceLine>, language: CodeLanguage) {
    var isDirectiveContinued = false
    for (line in lines) {
        val spanKind = line.startSpan?.kind
        line.kind = when {
            isDirectiveContinued -> LineKind.DIRECTIVE
            spanKind == CodeSpanKind.STRING || spanKind == CodeSpanKind.TEMPLATE_TEXT -> LineKind.KEPT
            spanKind == CodeSpanKind.COMMENT || spanKind == CodeSpanKind.MARKUP -> LineKind.SHIFTED
            line.text.isBlank() -> LineKind.BLANK
            isDirective(line.text.trimStart(), language) -> LineKind.DIRECTIVE
            line.code.isBlank() -> LineKind.COMMENT
            else -> LineKind.CODE
        }
        isDirectiveContinued = line.kind == LineKind.DIRECTIVE && language in DIRECTIVE_LANGUAGES && line.text.trimEnd().endsWith('\\')
    }
}

private fun isDirective(trimmed: String, language: CodeLanguage): Boolean = when {
    language in DIRECTIVE_LANGUAGES -> trimmed.startsWith('#')
    language == CodeLanguage.SWIFT -> SWIFT_DIRECTIVE.containsMatchIn(trimmed)
    else -> false
}

private enum class FrameKind { PLAIN, SWITCH, CONTROL_PAREN }

private enum class LineEnding { NONE, END, COMMA, OPERATOR, OTHER }

/** An open bracket, with what the lines inside it have done so far. */
private class Frame(
    val opener: Char,
    val offset: Int,
    val openerIndent: String,
    var contentIndent: String,
    val kind: FrameKind,
) {
    /** Where the statement being read started. */
    var statementIndent = contentIndent
    var ending = LineEnding.NONE
    var isInContinuation = false

    /** The indent of the last `case` label, in a `switch`. */
    var labelIndent: String? = null

    /** The indent of an `if (…)`, `else` or `do` whose body, without braces, is the next line. */
    var bracelessIndent: String? = null

    fun copy(): Frame = Frame(opener, offset, openerIndent, contentIndent, kind).also { frame ->
        frame.statementIndent = statementIndent
        frame.ending = ending
        frame.isInContinuation = isInContinuation
        frame.labelIndent = labelIndent
        frame.bracelessIndent = bracelessIndent
    }
}

private class BraceIndenter(
    private val language: CodeLanguage,
    private val lines: List<SourceLine>,
    private val unit: IndentUnit,
) {
    private val stack = mutableListOf(Frame(' ', -1, "", "", FrameKind.PLAIN))
    private val snapshots = mutableListOf<List<Frame>>()
    private val newTexts = arrayOfNulls<String>(lines.size)
    private val lineStarts = IntArray(lines.size) { lines[it].start }
    private var previousCode = ""

    /** Set by [codeIndent] when the line continues a class or function header, such as `implements Foo {`. */
    private var isHeaderContinuation = false

    fun indent(): FormatterOutput {
        var problem: FormatProblemAt? = null
        for ((index, line) in lines.withIndex()) {
            if (problem != null) break
            problem = indentLine(index, line)
        }
        val unclosed = stack.last()
        return when {
            problem != null -> FormatterOutput.Failed(problem)
            stack.size > 1 -> FormatterOutput.Failed(FormatProblemAt(unclosed.offset, FormatProblemKind.UNCLOSED_BRACKET, unclosed.opener.toString()))
            !isOnlyIndentChanged() -> FormatterOutput.Unsafe
            else -> FormatterOutput.Text(lines.indices.joinToString("\n") { newTexts[it] + lines[it].carriageReturn })
        }
    }

    private fun indentLine(index: Int, line: SourceLine): FormatProblemAt? {
        if (line.isTemplateEnd) startTemplateCode(line)
        isHeaderContinuation = false
        val newText = when (line.kind) {
            LineKind.KEPT -> line.text
            LineKind.SHIFTED -> shiftedText(line)
            LineKind.BLANK -> ""
            LineKind.DIRECTIVE -> line.text.also { trackDirective(index, line) }
            LineKind.COMMENT -> commentIndent() + line.text.withoutIndent()
            LineKind.CODE -> codeIndent(line) + line.text.withoutIndent()
        }
        newTexts[index] = newText
        if (line.kind == LineKind.BLANK || line.kind == LineKind.DIRECTIVE || line.kind == LineKind.COMMENT) return null
        val problem = trackBrackets(line, newText.leadingIndent())
        if (line.code.isNotBlank()) previousCode = line.code
        return problem
    }

    /** PHP code after `<?php` is indented from that tag's line. */
    private fun startTemplateCode(line: SourceLine) {
        stack.first().contentIndent = line.text.leadingIndent()
        stack.first().statementIndent = stack.first().contentIndent
        stack.last().ending = LineEnding.NONE
        stack.last().isInContinuation = false
        stack.last().bracelessIndent = null
    }

    private fun shiftedText(line: SourceLine): String {
        val spanStart = line.startSpan?.start ?: return line.text
        val anchor = logicalLineAt(lineStarts, spanStart)
        val oldIndent = lines[anchor].text.leadingIndent()
        val newIndent = newTexts[anchor]?.leadingIndent() ?: oldIndent
        return when {
            line.text.isBlank() -> ""
            line.text.startsWith(oldIndent) -> newIndent + line.text.removePrefix(oldIndent)
            else -> line.text
        }
    }

    private fun trackDirective(index: Int, line: SourceLine) {
        if (index > 0 && lines[index - 1].kind == LineKind.DIRECTIVE && lines[index - 1].text.trimEnd().endsWith('\\')) return
        val keyword = line.text.trimStart().drop(1).trimStart().takeWhile { it.isLetter() }
        when (keyword) {
            "if", "ifdef", "ifndef" -> snapshots += stack.map { it.copy() }

            "elif", "elifdef", "elifndef", "else", "elseif" -> snapshots.lastOrNull()?.let { snapshot ->
                stack.clear()
                stack += snapshot.map { it.copy() }
            }

            "endif" -> snapshots.removeLastOrNull()
        }
    }

    private fun bodyIndent(frame: Frame): String = frame.labelIndent?.let { it + unit.text } ?: frame.contentIndent

    private fun commentIndent(): String {
        val top = stack.last()
        val braceless = top.bracelessIndent
        return when {
            braceless != null -> braceless + unit.text
            top.ending == LineEnding.OPERATOR -> top.statementIndent + unit.text
            else -> bodyIndent(top)
        }
    }

    private fun codeIndent(line: SourceLine): String {
        val top = stack.last()
        val code = line.code.trim()
        val first = code.first()
        val braceless = top.bracelessIndent
        top.bracelessIndent = null
        return when {
            first in CLOSERS -> top.openerIndent

            top.kind == FrameKind.SWITCH && SWITCH_LABEL.containsMatchIn(code) -> {
                val labelIndent = if (language == CodeLanguage.GO || language == CodeLanguage.SWIFT) top.openerIndent else top.contentIndent
                top.labelIndent = labelIndent
                startStatement(top, labelIndent)
            }

            language == CodeLanguage.CPP && CPP_ACCESS_SPECIFIER.containsMatchIn(code) -> top.openerIndent

            braceless != null -> startStatement(top, if (first == '{') braceless else braceless + unit.text)

            isContinuation(top, code) -> if (first == '{') {
                top.isInContinuation = false
                top.statementIndent
            } else {
                top.isInContinuation = true
                isHeaderContinuation = firstWord(code) in HEADER_WORDS
                top.statementIndent + unit.text
            }

            else -> startStatement(top, bodyIndent(top))
        }
    }

    private fun startStatement(frame: Frame, indent: String): String {
        frame.statementIndent = indent
        frame.isInContinuation = false
        return indent
    }

    private fun isContinuation(frame: Frame, code: String): Boolean = when (frame.ending) {
        LineEnding.OPERATOR -> true
        LineEnding.COMMA -> frame.isInContinuation
        LineEnding.OTHER -> startsWithContinuation(code)
        LineEnding.NONE, LineEnding.END -> false
    }

    private fun startsWithContinuation(code: String): Boolean {
        val word = firstWord(code)
        return when {
            CONTINUATION_PREFIXES.any { code.startsWith(it) } -> true
            code.startsWith('.') -> code.getOrNull(1)?.let { it.isLetter() || it == '_' } == true
            SPACED_OPERATORS.any { code.startsWith("$it ") } -> true
            word == "where" -> language != CodeLanguage.RUST
            else -> word in HEADER_WORDS
        }
    }

    /** Opens and closes the line's brackets, then records how the line ended. */
    private fun trackBrackets(line: SourceLine, lineIndent: String): FormatProblemAt? {
        var closedIndent: String? = null
        var lastClosed: Frame? = null
        for (bracket in line.brackets) {
            if (bracket.char in OPENERS) {
                val headerIndent = stack.last().statementIndent.takeIf { isHeaderContinuation && bracket.char == '{' }
                val openerIndent = closedIndent ?: headerIndent ?: lineIndent
                stack += Frame(bracket.char, bracket.offset, openerIndent, openerIndent + unit.text, frameKind(line, bracket))
                lastClosed = null
            } else {
                val top = stack.last()
                if (stack.size == 1 || top.opener != OPENER_OF[bracket.char]) {
                    return FormatProblemAt(bracket.offset, FormatProblemKind.UNEXPECTED, bracket.char.toString())
                }
                stack.removeAt(stack.lastIndex)
                if (top.offset < line.start) closedIndent = top.openerIndent
                lastClosed = top
            }
        }
        val frame = stack.last()
        val code = line.code.trim()
        if (frame.offset < line.start && code.isNotEmpty()) recordEnding(frame, code, lineIndent, lastClosed)
        return null
    }

    private fun recordEnding(frame: Frame, code: String, lineIndent: String, lastClosed: Frame?) {
        frame.ending = lineEnding(code)
        if (frame.ending == LineEnding.END) frame.isInContinuation = false
        frame.bracelessIndent = when {
            code.endsWith(')') && lastClosed?.kind == FrameKind.CONTROL_PAREN -> lastClosed.openerIndent
            lastWord(code) in BRACELESS_WORDS -> lineIndent
            else -> null
        }
    }

    private fun lineEnding(code: String): LineEnding = when {
        code.endsWith(';') -> LineEnding.END
        code.endsWith(',') -> LineEnding.COMMA
        language == CodeLanguage.RUST && code == "where" -> LineEnding.OPERATOR
        NON_OPERATOR_ENDINGS.any { code.endsWith(it) } -> LineEnding.OTHER
        OPERATOR_ENDINGS.any { code.endsWith(it) } || code.last() in OPERATOR_END_CHARS -> LineEnding.OPERATOR
        else -> LineEnding.OTHER
    }

    private fun frameKind(line: SourceLine, bracket: Bracket): FrameKind {
        val before = line.code.substring(0, bracket.codeIndex)
        return when (bracket.char) {
            '{' -> {
                val header = before.ifBlank { previousCode }
                val isSwitch = SWITCH_WORD.containsMatchIn(header) ||
                    (language == CodeLanguage.GO && GO_SELECT_WORD.containsMatchIn(header))
                if (isSwitch) FrameKind.SWITCH else FrameKind.PLAIN
            }

            '(' -> {
                val word = lastWord(before.trimEnd())
                val isDoWhileTail = word == "while" && before.trimEnd().removeSuffix(word).trimEnd().endsWith('}')
                if (word in CONTROL_WORDS && !isDoWhileTail) FrameKind.CONTROL_PAREN else FrameKind.PLAIN
            }

            else -> FrameKind.PLAIN
        }
    }

    /** True when every line kept its text after the indent, and kept lines kept everything. */
    private fun isOnlyIndentChanged(): Boolean = lines.indices.all { index ->
        val line = lines[index]
        val newText = newTexts[index].orEmpty()
        when (line.kind) {
            LineKind.KEPT, LineKind.DIRECTIVE -> newText == line.text
            LineKind.BLANK -> newText.isEmpty()
            LineKind.SHIFTED -> newText.withoutIndent() == line.text.withoutIndent() || (line.text.isBlank() && newText.isEmpty())
            LineKind.COMMENT, LineKind.CODE -> newText.withoutIndent() == line.text.withoutIndent()
        }
    }
}

private fun String.leadingIndent(): String = takeWhile { it == ' ' || it == '\t' }

private fun String.withoutIndent(): String = dropWhile { it == ' ' || it == '\t' }

private fun firstWord(code: String): String = code.takeWhile { it.isLetterOrDigit() || it == '_' }

private fun lastWord(code: String): String = code.takeLastWhile { it.isLetterOrDigit() || it == '_' }
