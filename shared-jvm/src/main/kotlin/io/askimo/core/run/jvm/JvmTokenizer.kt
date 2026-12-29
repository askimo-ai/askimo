/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

internal enum class JvmTokenType {
    IDENT,
    STRING,
    LITERAL,
    NUMBER,
    SYMBOL,
}

/**
 * One token of Java or Kotlin source. [text] is a string's content without its quotes, and a Kotlin backtick
 * name's content without its backticks ([isQuoted]). [isLineStart] is true when a line break precedes the token.
 */
internal data class JvmToken(
    val type: JvmTokenType,
    val text: String,
    val start: Int,
    val end: Int,
    val isLineStart: Boolean,
    val isQuoted: Boolean = false,
) {
    fun isSymbol(symbol: Char): Boolean = type == JvmTokenType.SYMBOL && text[0] == symbol

    fun isWord(word: String): Boolean = type == JvmTokenType.IDENT && !isQuoted && text == word
}

/**
 * Splits Java or Kotlin source into tokens, dropping comments and whitespace. Strings, text blocks and Kotlin
 * raw strings with templates become one token each, so braces inside them never count. Never fails: broken or
 * unfinished code still gives tokens.
 */
internal class JvmTokenizer(
    private val text: String,
    private val isKotlin: Boolean,
) {
    private var pos = 0
    private var hasLineBreak = true
    private val tokens = ArrayList<JvmToken>()

    fun tokenize(): List<JvmToken> {
        while (pos < text.length) {
            val c = text[pos]
            when {
                c == '\n' -> {
                    hasLineBreak = true
                    pos++
                }

                c.isWhitespace() -> pos++

                text.startsWith("//", pos) -> skipLineComment()

                text.startsWith("/*", pos) -> skipBlockComment()

                c == '"' -> readString()

                c == '\'' -> readCharLiteral()

                c == '`' && isKotlin -> readBacktickName()

                Character.isJavaIdentifierStart(c) -> readIdentifier()

                c.isDigit() -> readNumber()

                else -> add(JvmTokenType.SYMBOL, pos, pos + 1, c.toString())
            }
        }
        return tokens
    }

    private fun add(type: JvmTokenType, start: Int, end: Int, value: String, isQuoted: Boolean = false) {
        tokens += JvmToken(type, value, start, end, hasLineBreak, isQuoted)
        hasLineBreak = false
        pos = end
    }

    private fun skipLineComment() {
        while (pos < text.length && text[pos] != '\n') pos++
    }

    /** Kotlin block comments nest; Java ones end at the first `*` `/`. */
    private fun skipBlockComment() {
        pos += 2
        var depth = 1
        while (pos < text.length) {
            when {
                text.startsWith("*/", pos) -> {
                    pos += 2
                    depth--
                    if (depth == 0) return
                }

                isKotlin && text.startsWith("/*", pos) -> {
                    pos += 2
                    depth++
                }

                else -> {
                    if (text[pos] == '\n') hasLineBreak = true
                    pos++
                }
            }
        }
    }

    private fun readString() {
        val start = pos
        val contentStart: Int
        val contentEnd: Int
        if (text.startsWith(TRIPLE_QUOTE, pos)) {
            pos += TRIPLE_QUOTE.length
            contentStart = pos
            contentEnd = skipTripleQuoted()
        } else {
            pos++
            contentStart = pos
            contentEnd = skipQuoted('"')
        }
        add(JvmTokenType.STRING, start, pos, text.substring(contentStart, contentEnd))
    }

    private fun readCharLiteral() {
        val start = pos
        pos++
        val contentEnd = skipQuoted('\'')
        add(JvmTokenType.LITERAL, start, pos, text.substring(start + 1, contentEnd))
    }

    /** Moves past a one-line quoted literal whose opening quote is already consumed; returns where its content ends. */
    private fun skipQuoted(quote: Char): Int {
        while (pos < text.length) {
            val c = text[pos]
            when {
                c == '\\' -> pos = minOf(pos + 2, text.length)

                c == quote -> {
                    pos++
                    return pos - 1
                }

                c == '\n' -> return pos

                isKotlin && quote == '"' && text.startsWith("\${", pos) -> skipTemplate()

                else -> pos++
            }
        }
        return pos
    }

    /** Moves past a Java text block or a Kotlin raw string; returns where its content ends. */
    private fun skipTripleQuoted(): Int {
        while (pos < text.length) {
            when {
                !isKotlin && text[pos] == '\\' -> pos = minOf(pos + 2, text.length)

                text.startsWith(TRIPLE_QUOTE, pos) -> {
                    // A Kotlin raw string may end with extra quotes, which belong to its content.
                    while (isKotlin && pos + TRIPLE_QUOTE.length < text.length && text[pos + TRIPLE_QUOTE.length] == '"') pos++
                    val end = pos
                    pos += TRIPLE_QUOTE.length
                    return end
                }

                isKotlin && text.startsWith("\${", pos) -> skipTemplate()

                else -> pos++
            }
        }
        return pos
    }

    /** Moves past a Kotlin `${…}` template, which may hold strings with templates of their own. */
    private fun skipTemplate() {
        pos += 2
        var depth = 1
        while (pos < text.length) {
            val c = text[pos]
            when {
                text.startsWith(TRIPLE_QUOTE, pos) -> {
                    pos += TRIPLE_QUOTE.length
                    skipTripleQuoted()
                }

                c == '"' || c == '\'' -> {
                    pos++
                    skipQuoted(c)
                }

                c == '{' -> {
                    depth++
                    pos++
                }

                c == '}' -> {
                    pos++
                    depth--
                    if (depth == 0) return
                }

                else -> pos++
            }
        }
    }

    private fun readBacktickName() {
        val start = pos
        pos++
        while (pos < text.length && text[pos] != '`' && text[pos] != '\n') pos++
        val content = text.substring(start + 1, pos)
        val end = if (pos < text.length && text[pos] == '`') pos + 1 else pos
        add(JvmTokenType.IDENT, start, end, content, isQuoted = true)
    }

    private fun readIdentifier() {
        val start = pos
        var end = pos + 1
        while (end < text.length && Character.isJavaIdentifierPart(text[end])) end++
        add(JvmTokenType.IDENT, start, end, text.substring(start, end))
    }

    private fun readNumber() {
        val start = pos
        var end = pos + 1
        while (end < text.length && isNumberPart(end)) end++
        add(JvmTokenType.NUMBER, start, end, text.substring(start, end))
    }

    private fun isNumberPart(index: Int): Boolean {
        val c = text[index]
        return c.isLetterOrDigit() || c == '_' || (c == '.' && index + 1 < text.length && text[index + 1].isDigit())
    }

    private companion object {
        const val TRIPLE_QUOTE = "\"\"\""
    }
}
