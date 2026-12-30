/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.build

/**
 * Finds the i18n keys that a Kotlin source file references.
 *
 * It reads every string literal in the file, including templates and literals nested inside `${…}`, and skips
 * comments and char literals. A key counts as used when:
 * - a plain literal equals it, wherever the literal is: `stringResource("a.b")`, an enum argument, a `val`;
 * - a template that starts with text matches it, such as `"tool.call.verb.${kind}.${state}"`. Each `${…}` or
 *   `$name` stands for one key segment;
 * - a template that starts with `${…}` or `$name` followed by `.suffix` matches it, such as `"$prefix.one"`, and
 *   the part before the suffix is a key-like literal or a text-led template from the same file.
 */
class I18nKeyUsageScanner(
    private val keys: Set<String>,
) {
    fun keysUsedIn(source: String): Set<String> {
        val used = mutableSetOf<String>()
        val prefixPatterns = mutableListOf<String>()
        val suffixTemplates = mutableListOf<List<Part>>()

        for (parts in KotlinStringTemplates.parse(source)) {
            when {
                parts.none { it is Part.Interpolation } -> {
                    val text = parts.joinToString("") { (it as Part.Text).value }
                    if (text in keys) used += text
                    if (KEY_LIKE.matches(text)) prefixPatterns += Regex.escape(text)
                }

                isTextLed(parts) -> {
                    val pattern = toPattern(parts)
                    val regex = Regex(pattern)
                    keys.filterTo(used) { regex.matches(it) }
                    prefixPatterns += pattern
                }

                isSuffixTemplate(parts) -> suffixTemplates += parts
            }
        }

        if (prefixPatterns.isNotEmpty()) {
            val anyPrefix = prefixPatterns.joinToString("|", prefix = "(?:", postfix = ")")
            for (parts in suffixTemplates) {
                val regex = Regex(anyPrefix + toPattern(parts.drop(1)))
                keys.filterTo(used) { regex.matches(it) }
            }
        }
        return used
    }

    private fun isTextLed(parts: List<Part>): Boolean {
        val first = parts.first() as? Part.Text ?: return false
        return KEY_START.matches(first.value) && parts.allTextIsKeyChars()
    }

    private fun isSuffixTemplate(parts: List<Part>): Boolean {
        if (parts.first() !is Part.Interpolation) return false
        val second = parts.getOrNull(1) as? Part.Text ?: return false
        return second.value.startsWith(".") && parts.allTextIsKeyChars()
    }

    private fun List<Part>.allTextIsKeyChars() = filterIsInstance<Part.Text>().all { KEY_CHARS.matches(it.value) }

    private fun toPattern(parts: List<Part>) = parts.joinToString("") {
        when (it) {
            is Part.Text -> Regex.escape(it.value)
            Part.Interpolation -> SEGMENT
        }
    }

    private companion object {
        const val SEGMENT = "[A-Za-z0-9_-]+"
        val KEY_CHARS = Regex("[A-Za-z0-9._-]+")
        val KEY_LIKE = Regex("[a-z][A-Za-z0-9_-]*(\\.[A-Za-z0-9_-]+)+")
        val KEY_START = Regex("[a-z][A-Za-z0-9_-]*\\.[A-Za-z0-9._-]*")
    }
}

internal sealed interface Part {
    data class Text(
        val value: String,
    ) : Part

    data object Interpolation : Part
}

/** Extracts every string literal of a Kotlin source file as text and interpolation parts. */
internal class KotlinStringTemplates private constructor(
    private val src: String,
) {
    private val templates = mutableListOf<List<Part>>()
    private var pos = 0

    /** Scans code to the end of the source or, inside `${…}`, past the `}` that closes it. */
    private fun scanCode(insideTemplate: Boolean) {
        var depth = 0
        while (pos < src.length) {
            val c = src[pos]
            when {
                src.startsWith("//", pos) -> pos = src.indexOf('\n', pos).let { if (it < 0) src.length else it }

                src.startsWith("/*", pos) -> skipBlockComment()

                src.startsWith("\"\"\"", pos) -> {
                    pos += 3
                    readString(raw = true)
                }

                c == '"' -> {
                    pos++
                    readString(raw = false)
                }

                c == '\'' -> skipCharLiteral()

                c == '`' -> pos = src.indexOf('`', pos + 1).let { if (it < 0) src.length else it + 1 }

                c == '{' -> {
                    depth++
                    pos++
                }

                c == '}' -> {
                    pos++
                    if (depth > 0) {
                        depth--
                    } else if (insideTemplate) {
                        return
                    }
                }

                else -> pos++
            }
        }
    }

    private fun skipBlockComment() {
        var depth = 0
        while (pos < src.length) {
            when {
                src.startsWith("/*", pos) -> {
                    depth++
                    pos += 2
                }

                src.startsWith("*/", pos) -> {
                    pos += 2
                    if (--depth == 0) return
                }

                else -> pos++
            }
        }
    }

    private fun skipCharLiteral() {
        val start = pos
        pos++
        if (src.getOrNull(pos) == '\\') pos += 2 else pos++
        val end = src.indexOf('\'', pos)
        pos = if (end in pos..pos + MAX_ESCAPE_TAIL) end + 1 else start + 1
    }

    private fun readString(raw: Boolean) {
        val parts = mutableListOf<Part>()
        val text = StringBuilder()

        fun flush() {
            if (text.isNotEmpty()) parts += Part.Text(text.toString())
            text.clear()
        }

        while (pos < src.length) {
            val c = src[pos]
            val next = src.getOrNull(pos + 1)
            when {
                raw && src.startsWith("\"\"\"", pos) -> {
                    // A raw string can end in more than three quotes; all but the last three are content.
                    while (src.startsWith("\"\"\"\"", pos)) {
                        text.append('"')
                        pos++
                    }
                    pos += 3
                    break
                }

                !raw && c == '"' -> {
                    pos++
                    break
                }

                !raw && c == '\n' -> break

                !raw && c == '\\' -> readEscape(text)

                c == '$' && next == '{' -> {
                    flush()
                    parts += Part.Interpolation
                    pos += 2
                    scanCode(insideTemplate = true)
                }

                c == '$' && next != null && (next.isLetter() || next == '_') -> {
                    flush()
                    parts += Part.Interpolation
                    pos++
                    while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_')) pos++
                }

                else -> {
                    text.append(c)
                    pos++
                }
            }
        }
        flush()
        templates += parts
    }

    private fun readEscape(text: StringBuilder) {
        val escaped = src.getOrNull(pos + 1)
        if (escaped == 'u') {
            text.append(src.substring(pos + 2, minOf(pos + 6, src.length)).toIntOrNull(16)?.toChar() ?: '\u0000')
            pos += 6
            return
        }
        text.append(
            when (escaped) {
                'n' -> '\n'
                't' -> '\t'
                'r' -> '\r'
                'b' -> '\b'
                null -> '\u0000'
                else -> escaped
            },
        )
        pos += 2
    }

    companion object {
        private const val MAX_ESCAPE_TAIL = 4

        fun parse(source: String): List<List<Part>> = KotlinStringTemplates(source).run {
            scanCode(insideTemplate = false)
            templates
        }
    }
}
