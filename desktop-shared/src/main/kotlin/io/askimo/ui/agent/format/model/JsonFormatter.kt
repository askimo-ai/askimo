/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

private const val JSON_INDENT_FALLBACK = 2
private const val DETAIL_LIMIT = 20
private const val UNICODE_ESCAPE_DIGITS = 4
private const val BYTE_ORDER_MARK = '\uFEFF'
private val JSON_NUMBER = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")

/**
 * Pretty-prints [text] as JSON with comments: one value per line, indented with the unit the file already
 * uses (2 spaces by default), `": "` after keys. Tokens, comments and trailing commas are kept as they are;
 * runs of blank lines become one. Returns the text unchanged when it holds no JSON value.
 */
internal fun formatJson(text: String): FormatterOutput {
    val start = if (text.firstOrNull() == BYTE_ORDER_MARK) 1 else 0
    val tokenizer = JsonTokenizer(text, start)
    val problem = tokenizer.tokenize()
    val tokens = tokenizer.tokens
    return when {
        problem != null -> FormatterOutput.Failed(problem)

        tokens.all { it.isComment } -> FormatterOutput.Text(text)

        else -> JsonValidator(text).validate(tokens)?.let { FormatterOutput.Failed(it) }
            ?: FormatterOutput.Text(JsonPrinter(text, tokens, jsonIndentUnit(text, tokens)).print(text.substring(0, start)))
    }
}

private enum class JsonTokenKind { OPEN, CLOSE, COLON, COMMA, STRING, LITERAL, LINE_COMMENT, BLOCK_COMMENT }

private data class JsonToken(val kind: JsonTokenKind, val start: Int, val end: Int, val newlinesBefore: Int) {
    val isComment: Boolean get() = kind == JsonTokenKind.LINE_COMMENT || kind == JsonTokenKind.BLOCK_COMMENT
}

private class JsonTokenizer(private val text: String, private var index: Int) {
    val tokens = mutableListOf<JsonToken>()

    /** Reads every token, or stops at the first problem and returns it. */
    fun tokenize(): FormatProblemAt? {
        var problem: FormatProblemAt? = null
        while (problem == null && index < text.length) {
            var newlines = 0
            while (index < text.length && text[index].isWhitespace()) {
                if (text[index] == '\n') newlines++
                index++
            }
            if (index < text.length) problem = readToken(newlines)
        }
        return problem
    }

    private fun readToken(newlines: Int): FormatProblemAt? {
        val start = index
        val char = text[index]
        val single = when (char) {
            '{', '[' -> JsonTokenKind.OPEN
            '}', ']' -> JsonTokenKind.CLOSE
            ':' -> JsonTokenKind.COLON
            ',' -> JsonTokenKind.COMMA
            else -> null
        }
        val problem = when {
            single != null -> {
                index++
                null
            }

            char == '"' -> readString()

            text.startsWith("//", index) -> readLineComment()

            text.startsWith("/*", index) -> readBlockComment()

            else -> readWord()
        }
        if (problem == null) {
            val kind = single ?: when {
                char == '"' -> JsonTokenKind.STRING
                text.startsWith("//", start) -> JsonTokenKind.LINE_COMMENT
                text.startsWith("/*", start) -> JsonTokenKind.BLOCK_COMMENT
                else -> JsonTokenKind.LITERAL
            }
            tokens += JsonToken(kind, start, index, newlines)
        }
        return problem
    }

    private fun readString(): FormatProblemAt? {
        val start = index
        index++
        var problem: FormatProblemAt? = null
        var isClosed = false
        while (problem == null && !isClosed) {
            val char = text.getOrNull(index)
            when {
                char == null || char == '\n' -> problem = FormatProblemAt(start, FormatProblemKind.UNCLOSED_STRING)
                char == '"' -> isClosed = true
                char == '\\' -> problem = readEscape()
                else -> index++
            }
        }
        if (isClosed) index++
        return problem
    }

    private fun readEscape(): FormatProblemAt? {
        val start = index
        val escaped = text.getOrNull(index + 1)
        val length = when {
            escaped != null && escaped in "\"\\/bfnrt" -> 2

            escaped == 'u' && (0 until UNICODE_ESCAPE_DIGITS).all { text.getOrNull(index + 2 + it)?.isHexDigit() == true } ->
                2 + UNICODE_ESCAPE_DIGITS

            else -> return FormatProblemAt(start, FormatProblemKind.INVALID_ESCAPE, text.substring(start, minOf(start + 2, text.length)))
        }
        index += length
        return null
    }

    private fun readLineComment(): FormatProblemAt? {
        index = text.indexOf('\n', index).let { if (it < 0) text.length else it }
        return null
    }

    private fun readBlockComment(): FormatProblemAt? {
        val end = text.indexOf("*/", index + 2)
        if (end < 0) return FormatProblemAt(index, FormatProblemKind.UNCLOSED_COMMENT)
        index = end + 2
        return null
    }

    private fun readWord(): FormatProblemAt? {
        val start = index
        while (index < text.length && !text[index].isWhitespace() && text[index] !in "{}[]:,\"/") index++
        if (index == start) index++
        val word = text.substring(start, index)
        val isNumberLike = word.first().isDigit() || word.first() in "-+." || word.removePrefix("-") in setOf("NaN", "Infinity")
        return when {
            word == "true" || word == "false" || word == "null" -> null
            isNumberLike && JSON_NUMBER.matches(word) -> null
            isNumberLike -> FormatProblemAt(start, FormatProblemKind.INVALID_NUMBER, word.truncated())
            else -> FormatProblemAt(start, FormatProblemKind.UNEXPECTED, word.truncated())
        }
    }

    private fun Char.isHexDigit(): Boolean = isDigit() || this in 'a'..'f' || this in 'A'..'F'
}

private fun String.truncated(): String = if (length > DETAIL_LIMIT) take(DETAIL_LIMIT) + "…" else this

private enum class JsonExpectation { ROOT, VALUE, VALUE_OR_ARRAY_END, KEY_OR_OBJECT_END, COLON, COMMA_OR_END, DONE }

private fun closerOf(opener: Char): Char = if (opener == '[') ']' else '}'

private class JsonValidator(private val text: String) {
    private val stack = ArrayDeque<Char>()
    private var expectation = JsonExpectation.ROOT

    /** The first token that breaks JSON's grammar, allowing comments and trailing commas, or null when valid. */
    fun validate(tokens: List<JsonToken>): FormatProblemAt? {
        for (token in tokens) {
            if (token.isComment) continue
            val next = nextExpectation(token)
                ?: return FormatProblemAt(token.start, FormatProblemKind.UNEXPECTED, text.substring(token.start, token.end).truncated())
            expectation = next
        }
        return if (expectation != JsonExpectation.DONE) FormatProblemAt(text.length, FormatProblemKind.UNEXPECTED_END) else null
    }

    private fun nextExpectation(token: JsonToken): JsonExpectation? = when (expectation) {
        JsonExpectation.ROOT, JsonExpectation.VALUE, JsonExpectation.VALUE_OR_ARRAY_END -> readValue(token)
        JsonExpectation.KEY_OR_OBJECT_END -> readObjectKey(token)
        JsonExpectation.COLON -> if (token.kind == JsonTokenKind.COLON) JsonExpectation.VALUE else null
        JsonExpectation.COMMA_OR_END -> readCommaOrEnd(token)
        JsonExpectation.DONE -> null
    }

    private fun readValue(token: JsonToken): JsonExpectation? {
        val char = text[token.start]
        return when {
            token.kind == JsonTokenKind.OPEN -> {
                stack.addLast(char)
                if (char == '[') JsonExpectation.VALUE_OR_ARRAY_END else JsonExpectation.KEY_OR_OBJECT_END
            }

            token.kind == JsonTokenKind.STRING || token.kind == JsonTokenKind.LITERAL -> afterValue()

            expectation == JsonExpectation.VALUE_OR_ARRAY_END && char == ']' -> closeContainer()

            else -> null
        }
    }

    private fun readObjectKey(token: JsonToken): JsonExpectation? = when {
        token.kind == JsonTokenKind.STRING -> JsonExpectation.COLON
        text[token.start] == '}' -> closeContainer()
        else -> null
    }

    private fun readCommaOrEnd(token: JsonToken): JsonExpectation? = when {
        token.kind == JsonTokenKind.COMMA ->
            if (stack.last() == '[') JsonExpectation.VALUE_OR_ARRAY_END else JsonExpectation.KEY_OR_OBJECT_END

        token.kind == JsonTokenKind.CLOSE && text[token.start] == closerOf(stack.last()) -> closeContainer()

        else -> null
    }

    private fun closeContainer(): JsonExpectation {
        stack.removeLast()
        return afterValue()
    }

    private fun afterValue(): JsonExpectation = if (stack.isEmpty()) JsonExpectation.DONE else JsonExpectation.COMMA_OR_END
}

/** The file's own indent unit, from lines that don't start inside a block comment. */
private fun jsonIndentUnit(text: String, tokens: List<JsonToken>): IndentUnit {
    val lines = text.split('\n')
    val lineStarts = lines.runningFold(0) { start, line -> start + line.length + 1 }
    val blockComments = tokens.filter { it.kind == JsonTokenKind.BLOCK_COMMENT }
    return detectIndentUnit(lines, IndentUnit.spaces(JSON_INDENT_FALLBACK)) { line ->
        blockComments.any { lineStarts[line] in it.start + 1 until it.end }
    }
}

private class JsonPrinter(private val text: String, private val tokens: List<JsonToken>, private val unit: IndentUnit) {
    private val out = StringBuilder()
    private var depth = 0

    private enum class Separator { NONE, SPACE, BREAK }

    fun print(prefix: String): String {
        out.append(prefix)
        var previous: JsonToken? = null
        var lastValueToken: JsonToken? = null
        var isPreviousOnOwnLine = false
        for (token in tokens) {
            if (token.kind == JsonTokenKind.CLOSE) depth--
            val separator = separatorBefore(token, previous, lastValueToken, isPreviousOnOwnLine)
            when (separator) {
                Separator.NONE -> Unit

                Separator.SPACE -> out.append(' ')

                Separator.BREAK -> {
                    val isBlankLineKept = token.newlinesBefore >= 2 &&
                        previous?.kind != JsonTokenKind.OPEN &&
                        token.kind != JsonTokenKind.CLOSE
                    if (isBlankLineKept) out.append('\n')
                    out.append('\n').append(unit.text.repeat(depth))
                }
            }
            appendToken(token)
            if (token.kind == JsonTokenKind.OPEN) depth++
            isPreviousOnOwnLine = previous == null || separator == Separator.BREAK
            previous = token
            if (!token.isComment) lastValueToken = token
        }
        if (text.endsWith('\n')) out.append('\n')
        return out.toString()
    }

    private fun separatorBefore(
        token: JsonToken,
        previous: JsonToken?,
        lastValueToken: JsonToken?,
        isPreviousOnOwnLine: Boolean,
    ): Separator = when {
        previous == null -> Separator.NONE
        token.isComment -> if (token.newlinesBefore == 0 && previous.kind != JsonTokenKind.LINE_COMMENT) Separator.SPACE else Separator.BREAK
        previous.kind == JsonTokenKind.LINE_COMMENT -> Separator.BREAK
        token.kind == JsonTokenKind.CLOSE -> if (previous.kind == JsonTokenKind.OPEN) Separator.NONE else Separator.BREAK
        token.kind == JsonTokenKind.COMMA || token.kind == JsonTokenKind.COLON -> Separator.NONE
        previous.kind == JsonTokenKind.BLOCK_COMMENT && isPreviousOnOwnLine && token.newlinesBefore == 0 -> Separator.SPACE
        lastValueToken?.kind == JsonTokenKind.COLON -> Separator.SPACE
        else -> Separator.BREAK
    }

    private fun appendToken(token: JsonToken) {
        val tokenText = text.substring(token.start, token.end)
        when (token.kind) {
            JsonTokenKind.LINE_COMMENT -> out.append(tokenText.trimEnd())

            JsonTokenKind.BLOCK_COMMENT -> out.append(reindentBlockComment(token, tokenText))

            JsonTokenKind.OPEN, JsonTokenKind.CLOSE, JsonTokenKind.COLON, JsonTokenKind.COMMA, JsonTokenKind.STRING,
            JsonTokenKind.LITERAL,
            -> out.append(tokenText)
        }
    }

    /** Moves a block comment's later lines by as much as its first line moved. */
    private fun reindentBlockComment(token: JsonToken, tokenText: String): String {
        if ('\n' !in tokenText) return tokenText
        val oldIndent = leadingWhitespace(text, text.lastIndexOf('\n', token.start - 1) + 1)
        val newIndent = leadingWhitespace(out, out.lastIndexOf("\n") + 1)
        return reindentFollowingLines(tokenText, oldIndent, newIndent)
    }
}

private fun leadingWhitespace(text: CharSequence, start: Int): String {
    var end = start
    while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
    return text.substring(start, end)
}

/**
 * Re-indents every line of [block] after the first: a line starting with [oldIndent] gets [newIndent] instead,
 * a blank line becomes empty, and any other line is kept.
 */
internal fun reindentFollowingLines(block: String, oldIndent: String, newIndent: String): String {
    val lines = block.split('\n')
    return lines.mapIndexed { index, line ->
        when {
            index == 0 -> line
            line.isBlank() -> ""
            line.startsWith(oldIndent) -> newIndent + line.removePrefix(oldIndent)
            else -> line
        }
    }.joinToString("\n")
}
