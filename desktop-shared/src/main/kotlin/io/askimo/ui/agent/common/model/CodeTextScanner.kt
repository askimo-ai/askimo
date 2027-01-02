/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import io.askimo.core.language.CodeLanguage

/** What a stretch of source text is. */
internal enum class CodeSpanKind {
    CODE,
    COMMENT,

    /** A string, character, raw or regular expression literal, with any template expressions inside it. */
    STRING,

    /** PHP's text outside `<?php … ?>`, with the tags themselves. */
    TEMPLATE_TEXT,

    /** A JSX element, with everything inside it. */
    MARKUP,
}

/** The text `[start, end)`, which is all [kind]. */
internal data class CodeSpan(val kind: CodeSpanKind, val start: Int, val end: Int)

/**
 * [spans] cover the text in order. [unclosed] is the first block comment or multi-line string that the text
 * ends inside; a string that may only span one line ends at the line break instead.
 */
internal data class CodeScan(val spans: List<CodeSpan>, val unclosed: CodeSpan?)

/**
 * Splits [text] into code, comments and literals by the rules of [language], so brackets and keywords can be
 * read from the code alone. [isEmbeddedMarkupRecognized] also finds JSX elements in JavaScript and TypeScript
 * and the inline text around `<?php … ?>` in PHP; folding leaves it off, so braces in those still fold.
 */
internal fun scanCodeText(
    text: String,
    language: CodeLanguage,
    isEmbeddedMarkupRecognized: Boolean = false,
): CodeScan = CodeTextScanner(text, language, isEmbeddedMarkupRecognized).scan()

private class CodeTextScanner(
    private val text: String,
    private val language: CodeLanguage,
    isEmbeddedMarkupRecognized: Boolean,
) {
    private val spans = mutableListOf<CodeSpan>()
    private var unclosed: CodeSpan? = null
    private val comments = language.comments
    private val isPhpTemplate = isEmbeddedMarkupRecognized && language == CodeLanguage.PHP
    private val isJsxRecognized = isEmbeddedMarkupRecognized && language in JSX_LANGUAGES

    /** False when the literal or comment just read ran to the end of the text without closing. */
    private var isLastLiteralClosed = true

    fun scan(): CodeScan {
        if (isPhpTemplate) {
            var index = 0
            while (index < text.length) {
                val codeStart = phpCodeStart(index)
                spans += CodeSpan(CodeSpanKind.TEMPLATE_TEXT, index, codeStart)
                index = scanCode(codeStart, closer = null, isEmitted = true)
            }
        } else {
            scanCode(0, closer = null, isEmitted = true)
        }
        return CodeScan(spans, unclosed)
    }

    /**
     * Scans code from [start] and returns where it stopped: at [closer] when it closes the scan's own bracket,
     * at PHP's `?>`, or at the end. Only a scan with [isEmitted] records spans; the others skip a template
     * expression or a JSX attribute inside a literal that is recorded whole.
     */
    private fun scanCode(start: Int, closer: Char?, isEmitted: Boolean): Int {
        val opener = closer?.let { OPENER_OF.getValue(it) }
        var depth = 0
        var index = start
        var codeStart = start
        val context = ExpressionContext()
        fun flush(end: Int) {
            if (isEmitted && end > codeStart) spans += CodeSpan(CodeSpanKind.CODE, codeStart, end)
        }

        while (index < text.length) {
            val char = text[index]
            val literal = literalAt(index, context) ?: if (isIdentifierStart(char)) identifierAt(index, context) else null
            if (isScanEnd(index, char, closer, depth)) break
            when {
                literal != null -> {
                    if (literal.kind != CodeSpanKind.CODE) {
                        flush(index)
                        recordLiteral(literal, index, isEmitted, context)
                        codeStart = literal.end
                    }
                    index = literal.end
                }

                else -> {
                    depth = advanceCodeChar(char, opener, closer, depth, context)
                    index++
                }
            }
        }
        flush(index)
        return index
    }

    private fun isScanEnd(index: Int, char: Char, closer: Char?, depth: Int): Boolean = (closer != null && char == closer && depth == 0) ||
        (closer == null && isPhpTemplate && text.startsWith("?>", index))

    private fun advanceCodeChar(char: Char, opener: Char?, closer: Char?, depth: Int, context: ExpressionContext): Int {
        if (!char.isWhitespace()) context.noteChar(char)
        return when (char) {
            opener -> depth + 1
            closer -> depth - 1
            else -> depth
        }
    }

    private class Literal(val kind: CodeSpanKind, val end: Int)

    private fun identifierAt(index: Int, context: ExpressionContext): Literal {
        val wordEnd = identifierEnd(index)
        val word = text.substring(index, wordEnd)
        val prefixed = prefixedLiteralEnd(word, wordEnd)
        if (prefixed != null) return Literal(CodeSpanKind.STRING, prefixed)
        context.noteWord(word)
        return Literal(CodeSpanKind.CODE, wordEnd)
    }

    private fun recordLiteral(literal: Literal, start: Int, isEmitted: Boolean, context: ExpressionContext) {
        if (isEmitted) {
            val span = CodeSpan(literal.kind, start, literal.end)
            spans += span
            if (!isLastLiteralClosed && unclosed == null) unclosed = span
        }
        if (literal.kind != CodeSpanKind.COMMENT) context.noteValue()
    }

    /** The comment or literal that starts at [index], or null when code continues there. */
    private fun literalAt(index: Int, context: ExpressionContext): Literal? {
        isLastLiteralClosed = true
        val char = text[index]
        val lineComment = comments?.line
        val blockStart = comments?.blockStart
        val blockEnd = comments?.blockEnd
        return when {
            lineComment != null && text.startsWith(lineComment, index) -> Literal(CodeSpanKind.COMMENT, lineCommentEnd(index))

            language == CodeLanguage.PHP && char == '#' && text.getOrNull(index + 1) != '[' ->
                Literal(CodeSpanKind.COMMENT, lineCommentEnd(index))

            blockStart != null && blockEnd != null && text.startsWith(blockStart, index) ->
                Literal(CodeSpanKind.COMMENT, blockCommentEnd(index, blockStart, blockEnd, comments.areNestedBlocksSupported))

            isJsxRecognized && char == '<' && context.isExpressionStart() ->
                jsxElementEnd(index)?.let { Literal(CodeSpanKind.MARKUP, it) }

            language in REGEX_LANGUAGES && char == '/' && context.isExpressionStart() ->
                regexEnd(index)?.let { Literal(CodeSpanKind.STRING, it) }

            else -> stringEnd(index)?.let { Literal(CodeSpanKind.STRING, it) }
        }
    }

    private fun lineCommentEnd(index: Int): Int {
        val lineEnd = text.indexOf('\n', index).let { if (it < 0) text.length else it }
        if (!isPhpTemplate) return lineEnd
        val tagEnd = text.indexOf("?>", index)
        return if (tagEnd in 0 until lineEnd) tagEnd else lineEnd
    }

    private fun blockCommentEnd(start: Int, blockStart: String, blockEnd: String, isNested: Boolean): Int {
        var depth = 1
        var index = start + blockStart.length
        while (index < text.length) {
            when {
                isNested && text.startsWith(blockStart, index) -> {
                    depth++
                    index += blockStart.length
                }

                text.startsWith(blockEnd, index) -> {
                    depth--
                    index += blockEnd.length
                    if (depth == 0) return index
                }

                else -> index++
            }
        }
        isLastLiteralClosed = false
        return text.length
    }

    /** The end of a string or character literal at [index] without an identifier prefix, or null. */
    private fun stringEnd(index: Int): Int? {
        val char = text[index]
        return when (language) {
            CodeLanguage.KOTLIN -> when {
                text.startsWith("\"\"\"", index) -> quotedEnd(index, "\"\"\"", Quoting(isEscaped = false, templateStart = "\${"))
                char == '"' -> quotedEnd(index, "\"", Quoting(isSingleLine = true, templateStart = "\${"))
                char == '\'' -> quotedEnd(index, "'", Quoting(isSingleLine = true))
                char == '`' -> quotedEnd(index, "`", Quoting(isEscaped = false, isSingleLine = true))
                else -> null
            }

            CodeLanguage.JAVA -> when {
                text.startsWith("\"\"\"", index) -> quotedEnd(index, "\"\"\"", Quoting())
                char == '"' || char == '\'' -> quotedEnd(index, char.toString(), Quoting(isSingleLine = true))
                else -> null
            }

            CodeLanguage.JAVASCRIPT, CodeLanguage.TYPESCRIPT -> when (char) {
                '"', '\'' -> quotedEnd(index, char.toString(), Quoting(isSingleLine = true))
                '`' -> quotedEnd(index, "`", Quoting(templateStart = "\${"))
                else -> null
            }

            CodeLanguage.GO -> when (char) {
                '"', '\'' -> quotedEnd(index, char.toString(), Quoting(isSingleLine = true))
                '`' -> quotedEnd(index, "`", Quoting(isEscaped = false))
                else -> null
            }

            CodeLanguage.RUST -> when {
                char == '"' -> quotedEnd(index, "\"", Quoting())
                char == '\'' && !isRustLifetime(index) -> quotedEnd(index, "'", Quoting(isSingleLine = true))
                else -> null
            }

            CodeLanguage.C, CodeLanguage.CPP -> when {
                char == '"' -> quotedEnd(index, "\"", Quoting(isSingleLine = true))
                char == '\'' && !isDigitSeparator(index) -> quotedEnd(index, "'", Quoting(isSingleLine = true))
                else -> null
            }

            CodeLanguage.CSHARP -> cSharpStringEnd(index)

            CodeLanguage.PHP -> when {
                char == '\'' -> quotedEnd(index, "'", Quoting())
                char == '"' || char == '`' -> quotedEnd(index, char.toString(), Quoting(templateStart = "{$", alternateTemplateStart = "\${"))
                text.startsWith("<<<", index) -> heredocEnd(index)
                else -> null
            }

            CodeLanguage.SWIFT -> swiftStringEnd(index)

            CodeLanguage.PYTHON, CodeLanguage.RUBY, CodeLanguage.SHELL, CodeLanguage.SQL, CodeLanguage.JSON,
            CodeLanguage.XML, CodeLanguage.HTML, CodeLanguage.SVG, CodeLanguage.YAML, CodeLanguage.TOML,
            CodeLanguage.PROPERTIES, CodeLanguage.BATCH, CodeLanguage.SCALA, CodeLanguage.GROOVY, CodeLanguage.GRADLE,
            CodeLanguage.DART, CodeLanguage.VUE, CodeLanguage.SVELTE, CodeLanguage.ASTRO, CodeLanguage.CSS,
            CodeLanguage.MARKDOWN, CodeLanguage.RESTRUCTURED_TEXT, CodeLanguage.PLAIN_TEXT, CodeLanguage.OBJECTIVE_C,
            CodeLanguage.FSHARP, CodeLanguage.VISUAL_BASIC, CodeLanguage.RAZOR, CodeLanguage.ERB,
            -> genericStringEnd(index)
        }
    }

    /** The rule folding has always used for languages without their own: three kinds of quotes, escaped by `\`. */
    private fun genericStringEnd(index: Int): Int? {
        val char = text[index]
        if (char != '"' && char != '\'' && char != '`') return null
        val triple = "$char$char$char"
        val delimiter = if (char != '`' && text.startsWith(triple, index)) triple else char.toString()
        return quotedEnd(index, delimiter, Quoting(isUnclosedReported = false))
    }

    private fun cSharpStringEnd(index: Int): Int? {
        val prefixEnd = (index until minOf(text.length, index + 3)).firstOrNull { text[it] != '$' && text[it] != '@' } ?: return null
        val prefix = text.substring(index, prefixEnd)
        val isInterpolated = '$' in prefix
        val isVerbatim = '@' in prefix
        val quote = text.getOrNull(prefixEnd)
        if (prefix.count { it == '@' } > 1 || (quote != '"' && quote != '\'')) return null
        if (text[prefixEnd] == '\'') return if (prefix.isEmpty()) quotedEnd(index, "'", Quoting(isSingleLine = true)) else null
        val quoteRun = runLength(prefixEnd, '"')
        return when {
            quoteRun >= 3 && !isVerbatim -> {
                val delimiter = "\"".repeat(quoteRun)
                quotedEnd(prefixEnd, delimiter, Quoting(isEscaped = false))
            }

            isVerbatim -> quotedEnd(
                prefixEnd,
                "\"",
                Quoting(isEscaped = false, isDoubledQuoteEscaped = true, templateStart = if (isInterpolated) "{" else null),
            )

            else -> quotedEnd(prefixEnd, "\"", Quoting(isSingleLine = true, templateStart = if (isInterpolated) "{" else null))
        }
    }

    private fun swiftStringEnd(index: Int): Int? {
        val hashes = runLength(index, '#')
        val quoteStart = index + hashes
        if (text.getOrNull(quoteStart) != '"') return null
        val isMultiLine = text.startsWith("\"\"\"", quoteStart)
        val closing = (if (isMultiLine) "\"\"\"" else "\"") + "#".repeat(hashes)
        val templateStart = if (hashes == 0) "\\(" else null
        val end = quotedEnd(
            quoteStart,
            closing,
            Quoting(isEscaped = hashes == 0, isSingleLine = !isMultiLine, templateStart = templateStart),
            openingLength = if (isMultiLine) 3 else 1,
        )
        return end
    }

    /** The end of a literal whose identifier prefix ends at [wordEnd], such as Rust `r#"…"#` or C++ `R"x(…)x"`. */
    private fun prefixedLiteralEnd(word: String, wordEnd: Int): Int? {
        val next = text.getOrNull(wordEnd)
        val isRust = language == CodeLanguage.RUST
        return when {
            isRust && word in RUST_RAW_PREFIXES && (next == '"' || next == '#') -> rustRawStringEnd(wordEnd)
            isRust && word in RUST_STRING_PREFIXES && next == '"' -> quotedEnd(wordEnd, "\"", Quoting())
            isRust && word == "b" && next == '\'' -> quotedEnd(wordEnd, "'", Quoting(isSingleLine = true))
            language == CodeLanguage.CPP && word in CPP_RAW_PREFIXES && next == '"' -> cppRawStringEnd(wordEnd)
            else -> null
        }
    }

    private fun rustRawStringEnd(start: Int): Int? {
        val hashes = runLength(start, '#')
        if (text.getOrNull(start + hashes) != '"') return null
        val closing = "\"" + "#".repeat(hashes)
        return quotedEnd(start + hashes, closing, Quoting(isEscaped = false), openingLength = 1)
    }

    private fun cppRawStringEnd(quote: Int): Int? {
        val parenthesis = text.indexOf('(', quote + 1)
        if (parenthesis < 0 || parenthesis - quote - 1 > CPP_RAW_DELIMITER_LIMIT) return null
        val delimiter = text.substring(quote + 1, parenthesis)
        if (delimiter.any { it.isWhitespace() || it == '\\' || it == ')' }) return null
        val closing = ")$delimiter\""
        val end = text.indexOf(closing, parenthesis + 1)
        if (end < 0) {
            isLastLiteralClosed = false
            return text.length
        }
        return end + closing.length
    }

    private fun heredocEnd(start: Int): Int? {
        var index = start + 3
        while (text.getOrNull(index) == ' ' || text.getOrNull(index) == '\t') index++
        val quote = text.getOrNull(index)?.takeIf { it == '"' || it == '\'' }
        if (quote != null) index++
        val nameEnd = identifierEnd(index)
        if (nameEnd == index) return null
        val name = text.substring(index, nameEnd)
        index = nameEnd
        if (quote != null) {
            if (text.getOrNull(index) != quote) return null
            index++
        }
        if (text.getOrNull(index) != '\n') return null
        var lineStart = index + 1
        while (lineStart < text.length) {
            var markerStart = lineStart
            while (text.getOrNull(markerStart) == ' ' || text.getOrNull(markerStart) == '\t') markerStart++
            val markerEnd = markerStart + name.length
            if (text.startsWith(name, markerStart) && text.getOrNull(markerEnd)?.let(::isIdentifierPart) != true) return markerEnd
            val lineEnd = text.indexOf('\n', lineStart)
            lineStart = if (lineEnd < 0) text.length else lineEnd + 1
        }
        isLastLiteralClosed = false
        return text.length
    }

    private class Quoting(
        val isEscaped: Boolean = true,
        val isSingleLine: Boolean = false,
        val isDoubledQuoteEscaped: Boolean = false,
        val templateStart: String? = null,
        val alternateTemplateStart: String? = null,
        val isUnclosedReported: Boolean = true,
    )

    /**
     * The end of the quoted text that opens at [start] with [openingLength] characters (the closing
     * [delimiter]'s length by default). A template expression is skipped as code, so its quotes and braces
     * don't end the literal.
     */
    private fun quotedEnd(start: Int, delimiter: String, quoting: Quoting, openingLength: Int = delimiter.length): Int {
        var index = start + openingLength
        var end = -1
        while (index < text.length && end < 0) {
            val templateLength = templateOpeningLength(index, quoting)
            when {
                quoting.isDoubledQuoteEscaped && text.startsWith("\"\"", index) -> index += 2
                text.startsWith(delimiter, index) -> end = closingEnd(index, delimiter)
                quoting.templateStart == "{" && text.startsWith("{{", index) -> index += 2
                templateLength > 0 -> index = skipTemplate(index, templateLength)
                quoting.isEscaped && text[index] == '\\' -> index = minOf(index + 2, text.length)
                quoting.isSingleLine && text[index] == '\n' -> end = index
                else -> index++
            }
        }
        if (end >= 0) return end
        if (!quoting.isSingleLine && quoting.isUnclosedReported) isLastLiteralClosed = false
        return text.length
    }

    /** Kotlin allows extra quotes before a raw string's closing `"""`; they belong to the content. */
    private fun closingEnd(index: Int, delimiter: String): Int {
        if (language != CodeLanguage.KOTLIN || delimiter != "\"\"\"") return index + delimiter.length
        return index + runLength(index, '"')
    }

    private fun templateOpeningLength(index: Int, quoting: Quoting): Int {
        val templateStart = quoting.templateStart ?: return 0
        return when {
            text.startsWith(templateStart, index) -> templateStart.length
            quoting.alternateTemplateStart?.let { text.startsWith(it, index) } == true -> quoting.alternateTemplateStart.length
            else -> 0
        }
    }

    /** Skips the template expression whose [openingLength]-long opening is at [index], and its closer. */
    private fun skipTemplate(index: Int, openingLength: Int): Int {
        val openingEnd = index + openingLength
        val closer = if (text[openingEnd - 1] == '(') ')' else '}'
        val stop = scanCode(openingEnd, closer, isEmitted = false)
        return minOf(stop + 1, text.length)
    }

    private fun regexEnd(start: Int): Int? {
        val next = text.getOrNull(start + 1)
        if (next == null || next == '/' || next == '*') return null
        var index = start + 1
        var isInClass = false
        while (index < text.length) {
            val char = text[index]
            when {
                char == '\n' -> return null
                char == '\\' -> index++
                char == '[' -> isInClass = true
                char == ']' -> isInClass = false
                char == '/' && !isInClass -> return identifierEnd(index + 1)
            }
            index++
        }
        return null
    }

    /** The end of the JSX element at [start], or null when the `<` doesn't open one. */
    private fun jsxElementEnd(start: Int): Int? {
        var index = start + 1
        if (text.getOrNull(index) == '>') return jsxChildrenEnd(index + 1, "")
        if (text.getOrNull(index)?.isLetter() != true) return null
        val nameEnd = jsxNameEnd(index)
        val name = text.substring(index, nameEnd)
        index = nameEnd
        while (true) {
            index = whitespaceEnd(index)
            val char = text.getOrNull(index) ?: return null
            index = when {
                text.startsWith("/>", index) -> return index + 2
                char == '>' -> return jsxChildrenEnd(index + 1, name)
                char == '{' -> jsxExpressionEnd(index) ?: return null
                isIdentifierStart(char) -> jsxAttributeEnd(jsxNameEnd(index)) ?: return null
                else -> return null
            }
        }
    }

    private fun jsxAttributeEnd(nameEnd: Int): Int? {
        val equals = whitespaceEnd(nameEnd)
        if (text.getOrNull(equals) != '=') return nameEnd
        val value = whitespaceEnd(equals + 1)
        return when (text.getOrNull(value)) {
            '"', '\'' -> text.indexOf(text[value], value + 1).takeIf { it >= 0 }?.plus(1)
            '{' -> jsxExpressionEnd(value)
            '<' -> jsxElementEnd(value)
            else -> null
        }
    }

    private fun jsxChildrenEnd(start: Int, name: String): Int? {
        var index = start
        while (index < text.length) {
            index = when {
                text.startsWith("</", index) -> return jsxClosingTagEnd(index + 2, name)
                text[index] == '<' -> jsxElementEnd(index) ?: return null
                text[index] == '{' -> jsxExpressionEnd(index) ?: return null
                else -> index + 1
            }
        }
        return null
    }

    private fun jsxClosingTagEnd(start: Int, name: String): Int? {
        val nameStart = whitespaceEnd(start)
        val nameEnd = jsxNameEnd(nameStart)
        if (text.substring(nameStart, nameEnd) != name) return null
        val end = whitespaceEnd(nameEnd)
        return if (text.getOrNull(end) == '>') end + 1 else null
    }

    private fun jsxExpressionEnd(open: Int): Int? {
        val close = scanCode(open + 1, '}', isEmitted = false)
        return if (close < text.length) close + 1 else null
    }

    private fun jsxNameEnd(start: Int): Int {
        var index = start
        while (text.getOrNull(index)?.let { isIdentifierPart(it) || it == '-' || it == '.' || it == ':' } == true) index++
        return index
    }

    /** Where code starts after the PHP opening tag at or after [start], or the end when there is none. */
    private fun phpCodeStart(start: Int): Int {
        var index = text.indexOf("<?", start)
        while (index >= 0) {
            val after = index + 2
            val tagEnd = when {
                text.regionMatches(after, "php", 0, 3, ignoreCase = true) &&
                    text.getOrNull(after + 3)?.isWhitespace() != false -> after + 3

                text.getOrNull(after) == '=' -> after + 1

                text.getOrNull(after)?.isWhitespace() == true -> after

                else -> -1
            }
            if (tagEnd >= 0) return tagEnd
            index = text.indexOf("<?", after)
        }
        return text.length
    }

    private fun isRustLifetime(apostrophe: Int): Boolean {
        val first = text.getOrNull(apostrophe + 1) ?: return false
        if (!first.isLetter() && first != '_') return false
        var index = apostrophe + 2
        while (text.getOrNull(index)?.let { it.isLetterOrDigit() || it == '_' } == true) index++
        return text.getOrNull(index) != '\''
    }

    /** True for the `'` in `1'000`, a digit separator in C23 and C++14. */
    private fun isDigitSeparator(apostrophe: Int): Boolean {
        var index = apostrophe
        while (index > 0 && isIdentifierPart(text[index - 1])) index--
        return index < apostrophe && text[index].isDigit()
    }

    private fun runLength(start: Int, char: Char): Int {
        var index = start
        while (text.getOrNull(index) == char) index++
        return index - start
    }

    private fun whitespaceEnd(start: Int): Int {
        var index = start
        while (text.getOrNull(index)?.isWhitespace() == true) index++
        return index
    }

    private fun identifierEnd(start: Int): Int {
        var index = start
        while (text.getOrNull(index)?.let(::isIdentifierPart) == true) index++
        return index
    }

    private fun isIdentifierStart(char: Char): Boolean = char.isLetter() || char == '_'

    private fun isIdentifierPart(char: Char): Boolean = char.isLetterOrDigit() || char == '_'

    /** What the code before the cursor ends with, to tell a regular expression or JSX from an operator. */
    private class ExpressionContext {
        private var last: Char? = null
        private var beforeLast: Char? = null
        private var word: String? = null

        fun noteChar(char: Char) {
            beforeLast = last
            last = char
            word = null
        }

        fun noteWord(value: String) {
            beforeLast = last
            last = value.last()
            word = value
        }

        fun noteValue() {
            beforeLast = last
            last = '0'
            word = null
        }

        /** True when an operand, not an operator, comes next. */
        fun isExpressionStart(): Boolean {
            val char = last ?: return true
            val currentWord = word
            return when {
                currentWord != null -> currentWord in EXPRESSION_KEYWORDS
                char == '>' -> beforeLast == '='
                else -> char in EXPRESSION_PUNCTUATION
            }
        }
    }

    private companion object {
        val OPENER_OF = mapOf('}' to '{', ')' to '(')
        val JSX_LANGUAGES = setOf(CodeLanguage.JAVASCRIPT, CodeLanguage.TYPESCRIPT)
        val REGEX_LANGUAGES = JSX_LANGUAGES
        val RUST_RAW_PREFIXES = setOf("r", "br", "cr")
        val RUST_STRING_PREFIXES = setOf("b", "c")
        val CPP_RAW_PREFIXES = setOf("R", "LR", "uR", "UR", "u8R")
        const val CPP_RAW_DELIMITER_LIMIT = 16
        const val EXPRESSION_PUNCTUATION = "(,=:[!&|?{};+-*%<~^"
        val EXPRESSION_KEYWORDS = setOf(
            "return", "typeof", "instanceof", "in", "of", "new", "delete", "void", "throw", "case", "do", "else",
            "yield", "await", "default",
        )
    }
}
