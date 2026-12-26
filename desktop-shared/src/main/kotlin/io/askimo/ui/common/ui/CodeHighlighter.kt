/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import io.askimo.core.language.CodeLanguage
import io.askimo.core.language.CommentSyntax
import io.askimo.core.language.Highlighting

/**
 * Lightweight syntax highlighter for code blocks.
 * Keywords, comment syntax, and the special highlighters come from [CodeLanguage].
 */
object CodeHighlighter {
    data class Theme(
        val keyword: Color,
        val string: Color,
        val comment: Color,
        val number: Color,
        val function: Color,
        val type: Color,
        val operator: Color,
        val punctuation: Color,
    )

    fun darkTheme() = Theme(
        keyword = Color(0xFFCC7832),
        string = Color(0xFF6A8759),
        comment = Color(0xFF808080),
        number = Color(0xFF6897BB),
        function = Color(0xFFFFC66D),
        type = Color(0xFFB5CEA8),
        operator = Color(0xFFA9B7C6),
        punctuation = Color(0xFFA9B7C6),
    )

    fun lightTheme() = Theme(
        keyword = Color(0xFFAF00DB), // Purple - vibrant and visible
        string = Color(0xFF008000), // Green - classic and readable
        comment = Color(0xFF707070), // Medium gray - not too light
        number = Color(0xFF0000FF), // Blue - strong contrast
        function = Color(0xFF795E26), // Brown - warm and distinct
        type = Color(0xFF0070C1), // Medium blue - clear distinction
        operator = Color(0xFF000000), // Black - maximum readability
        punctuation = Color(0xFF000000), // Black - maximum readability
    )

    private val yamlKeywords = setOf("true", "false", "null", "yes", "no", "on", "off", "~")
    private val yamlKeyPattern =
        Regex("""^(\s*(?:-\s+)*)("(?:[^"\\]|\\.)*"|'(?:[^']|'')*'|[^\s#'"\[\]{},:](?:[^:#]|:(?=\S))*?)\s*:(?=\s|$)""")
    private val yamlListMarkerPattern = Regex("""^\s*(?:-(?:\s+|$))+""")
    private val yamlBlockScalarPattern = Regex("""[|>][-+1-9]*""")
    private val yamlNumberPattern = Regex(
        """[-+]?(?:\d[\d_]*(?:\.\d*)?(?:[eE][-+]?\d+)?|\.\d+(?:[eE][-+]?\d+)?|0x[\da-f_]+|0o[0-7_]+|\.inf|\.nan)""",
        RegexOption.IGNORE_CASE,
    )
    private val yamlFlowTokenPattern =
        Regex(""""(?:[^"\\]|\\.)*"|'(?:[^']|'')*'|[^\s\[\]{},:'"](?:[^\[\]{},:]*[^\s\[\]{},:])?""")

    private const val PROPERTIES_KEY_TERMINATORS = "=: \t\u000C"
    private val propertiesPlaceholderPattern = Regex("\\$\\{[^}]*\\}")

    private val batchKeywords = setOf(
        "echo", "set", "setlocal", "endlocal", "if", "else", "not", "exist", "defined", "errorlevel",
        "equ", "neq", "lss", "leq", "gtr", "geq", "for", "in", "do", "goto", "call", "exit", "shift",
        "pause", "cls", "cd", "chdir", "pushd", "popd", "start", "title", "choice", "type", "copy",
        "del", "move", "mkdir", "md", "rmdir", "rd", "ren", "enabledelayedexpansion", "enableextensions",
    )
    private val batchCommentPattern = Regex("""^(?:@?rem(?:\s|$)|::)""", RegexOption.IGNORE_CASE)
    private val batchStringPattern = Regex(""""[^"]*"?""")
    private val batchVariablePattern =
        Regex("""%%(?:~[fdpnxsatz]*[a-zA-Z]|[a-zA-Z])|%~[fdpnxsatz]*[0-9]|%[^%\s]+%|%[0-9*]|![^!\s]+!""")
    private val batchLabelReferencePattern = Regex("""(?<=\s):[a-zA-Z_][\w.-]*""")
    private val batchWordPattern = Regex("""\b\w+\b""")

    /** Highlights [code] as the language named by [language], such as a Markdown fence or an extension. */
    @Suppress("HardcodedTypography") // Default for non-Compose callers such as tests; UI passes LocalCodeFontFamily.
    fun highlight(code: String, language: String?, theme: Theme, codeFontFamily: FontFamily = FontFamily.Monospace): AnnotatedString = highlight(code, CodeLanguage.resolve(language), theme, codeFontFamily)

    /** Highlights [code] as [language]; plain text when it is null or has no highlighting. */
    @Suppress("HardcodedTypography") // Default for non-Compose callers such as tests; UI passes LocalCodeFontFamily.
    fun highlight(code: String, language: CodeLanguage?, theme: Theme, codeFontFamily: FontFamily = FontFamily.Monospace): AnnotatedString = when (val highlighting = language?.highlighting) {
        is Highlighting.Keywords -> highlightCode(code, highlighting.words, language.comments, theme, codeFontFamily)

        Highlighting.Json -> highlightJSON(code, theme, codeFontFamily)

        Highlighting.Markup -> highlightXML(code, theme, codeFontFamily)

        Highlighting.Yaml -> highlightYaml(code, theme, codeFontFamily)

        Highlighting.Properties -> highlightProperties(code, theme, codeFontFamily)

        Highlighting.Batch -> highlightBatch(code, theme, codeFontFamily)

        null -> buildAnnotatedString {
            withStyle(SpanStyle(fontFamily = codeFontFamily)) {
                append(code)
            }
        }
    }

    private fun highlightCode(
        code: String,
        keywords: Set<String>,
        comments: CommentSyntax?,
        theme: Theme,
        codeFontFamily: FontFamily,
    ): AnnotatedString = buildAnnotatedString {
        val lines = code.split("\n")
        val blockStart = comments?.blockStart
        val blockEnd = comments?.blockEnd
        val lineComment = comments?.line
        var isInMultiLineComment = false

        for ((index, line) in lines.withIndex()) {
            if (index > 0) append("\n")

            // Check for multi-line comment start/end
            if (blockStart != null && line.trim().startsWith(blockStart)) isInMultiLineComment = true
            if (isInMultiLineComment) {
                withStyle(SpanStyle(color = theme.comment, fontFamily = codeFontFamily)) {
                    append(line)
                }
                if (blockEnd != null && line.trim().endsWith(blockEnd)) isInMultiLineComment = false
                continue
            }

            // Single-line comment
            val commentIndex = lineComment?.let { line.indexOf(it) } ?: -1
            val codeBeforeComment = if (commentIndex >= 0) line.substring(0, commentIndex) else line
            val comment = if (commentIndex >= 0) line.substring(commentIndex) else null

            // Process code
            if (codeBeforeComment.isNotEmpty()) {
                highlightLine(codeBeforeComment, keywords, theme, codeFontFamily)
            }

            // Process comment
            if (comment != null) {
                withStyle(SpanStyle(color = theme.comment, fontFamily = codeFontFamily)) {
                    append(comment)
                }
            }
        }
    }

    private fun AnnotatedString.Builder.highlightLine(
        line: String,
        keywords: Set<String>,
        theme: Theme,
        codeFontFamily: FontFamily,
    ) {
        // Regex patterns
        val annotationPattern = """@[a-zA-Z_][\w.]*""".toRegex()
        val stringPattern = """"(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'""".toRegex()
        val numberPattern = """\b\d+\.?\d*[fFlL]?\b""".toRegex()
        val wordPattern = """\b[a-zA-Z_]\w*\b""".toRegex()

        val tokens = mutableListOf<Triple<IntRange, String, SpanStyle>>()

        // Find strings
        stringPattern.findAll(line).forEach { match ->
            tokens.add(
                Triple(
                    match.range,
                    "string",
                    SpanStyle(color = theme.string, fontFamily = codeFontFamily),
                ),
            )
        }

        // Find annotations/decorators (e.g., @RestController, @RequestMapping)
        annotationPattern.findAll(line).forEach { match ->
            tokens.add(
                Triple(
                    match.range,
                    "annotation",
                    SpanStyle(
                        color = theme.type,
                        fontWeight = FontWeight.Bold,
                        fontFamily = codeFontFamily,
                    ),
                ),
            )
        }

        // Find numbers
        numberPattern.findAll(line).forEach { match ->
            tokens.add(
                Triple(
                    match.range,
                    "number",
                    SpanStyle(color = theme.number, fontFamily = codeFontFamily),
                ),
            )
        }

        // Find keywords and functions
        wordPattern.findAll(line).forEach { match ->
            val word = match.value
            when {
                word in keywords -> tokens.add(
                    Triple(
                        match.range,
                        "keyword",
                        SpanStyle(
                            color = theme.keyword,
                            fontWeight = FontWeight.Bold,
                            fontFamily = codeFontFamily,
                        ),
                    ),
                )

                // Check if it's followed by '(' - likely a function
                match.range.last + 1 < line.length && line[match.range.last + 1] == '(' ->
                    tokens.add(
                        Triple(
                            match.range,
                            "function",
                            SpanStyle(color = theme.function, fontFamily = codeFontFamily),
                        ),
                    )
            }
        }

        // Sort and remove overlaps
        val sortedTokens = tokens.sortedBy { it.first.first }
        val nonOverlapping = mutableListOf<Triple<IntRange, String, SpanStyle>>()
        var lastEnd = -1

        sortedTokens.forEach { token ->
            if (token.first.first > lastEnd) {
                nonOverlapping.add(token)
                lastEnd = token.first.last
            }
        }

        // Build annotated string
        var currentIndex = 0
        for (token in nonOverlapping) {
            val range = token.first
            val style = token.third
            // Append text before token
            if (currentIndex < range.first) {
                withStyle(SpanStyle(fontFamily = codeFontFamily)) {
                    append(line.substring(currentIndex, range.first))
                }
            }
            // Append styled token
            withStyle(style) {
                append(line.substring(range))
            }
            currentIndex = range.last + 1
        }

        // Append remaining text
        if (currentIndex < line.length) {
            withStyle(SpanStyle(fontFamily = codeFontFamily)) {
                append(line.substring(currentIndex))
            }
        }
    }

    private fun highlightJSON(code: String, theme: Theme, codeFontFamily: FontFamily): AnnotatedString = buildAnnotatedString {
        val stringPattern = """"[^"\\]*(?:\\.[^"\\]*)*"""".toRegex()
        val numberPattern = """-?\d+\.?\d*([eE][+-]?\d+)?""".toRegex()
        val boolNullPattern = """\b(true|false|null)\b""".toRegex()

        val tokens = collectTokens(
            source = code,
            stringPattern to SpanStyle(color = theme.string, fontFamily = codeFontFamily),
            boolNullPattern to SpanStyle(
                color = theme.keyword,
                fontWeight = FontWeight.Bold,
                fontFamily = codeFontFamily,
            ),
            numberPattern to SpanStyle(color = theme.number, fontFamily = codeFontFamily),
        )

        appendStyledRanges(code, tokens, codeFontFamily)
    }

    private fun highlightXML(code: String, theme: Theme, codeFontFamily: FontFamily): AnnotatedString = buildAnnotatedString {
        val tagPattern = """</?[\w:.-]+|/?>""".toRegex()
        val attrPattern = """\b[\w:.-]+(?==)""".toRegex()
        val stringPattern = """"[^"]*"|'[^']*'""".toRegex()
        val commentPattern = """<!--.*?-->""".toRegex()

        val tokens = collectTokens(
            source = code,
            commentPattern to SpanStyle(color = theme.comment, fontFamily = codeFontFamily),
            tagPattern to SpanStyle(
                color = theme.keyword,
                fontWeight = FontWeight.Bold,
                fontFamily = codeFontFamily,
            ),
            attrPattern to SpanStyle(color = theme.function, fontFamily = codeFontFamily),
            stringPattern to SpanStyle(color = theme.string, fontFamily = codeFontFamily),
        )

        appendStyledRanges(code, tokens, codeFontFamily)
    }

    private class SyntaxTokens(theme: Theme, fontFamily: FontFamily) {
        val ranges = mutableListOf<Pair<IntRange, SpanStyle>>()
        val key = SpanStyle(color = theme.function, fontFamily = fontFamily)
        val string = SpanStyle(color = theme.string, fontFamily = fontFamily)
        val number = SpanStyle(color = theme.number, fontFamily = fontFamily)
        val keyword = SpanStyle(color = theme.keyword, fontWeight = FontWeight.Bold, fontFamily = fontFamily)
        val comment = SpanStyle(color = theme.comment, fontFamily = fontFamily)
        val meta = SpanStyle(color = theme.type, fontFamily = fontFamily)

        fun add(start: Int, end: Int, style: SpanStyle) {
            if (end > start) ranges += (start until end) to style
        }

        fun add(offset: Int, range: IntRange, style: SpanStyle) = add(offset + range.first, offset + range.last + 1, style)
    }

    private fun String.indentWidth(): Int = indexOfFirst { !it.isWhitespace() }.let { if (it < 0) length else it }

    private fun String.skipWhitespace(from: Int, to: Int): Int {
        var index = from
        while (index < to && this[index].isWhitespace()) index++
        return index
    }

    private fun highlightYaml(code: String, theme: Theme, codeFontFamily: FontFamily): AnnotatedString = buildAnnotatedString {
        val tokens = SyntaxTokens(theme, codeFontFamily)
        var lineStart = 0
        var blockScalarIndent: Int? = null
        code.split("\n").forEach { rawLine ->
            val line = rawLine.removeSuffix("\r")
            val indent = line.indentWidth()
            val blockIndent = blockScalarIndent
            if (blockIndent != null && (line.isBlank() || indent > blockIndent)) {
                tokens.add(lineStart + indent, lineStart + line.length, tokens.string)
            } else {
                blockScalarIndent = if (highlightYamlLine(tokens, line, lineStart, indent)) indent else null
            }
            lineStart += rawLine.length + 1
        }
        appendStyledRanges(code, tokens.ranges, codeFontFamily)
    }

    private fun highlightYamlLine(tokens: SyntaxTokens, line: String, lineStart: Int, indent: Int): Boolean {
        val trimmed = line.trimEnd()
        return when {
            indent == line.length -> false

            line[indent] == '#' -> {
                tokens.add(lineStart + indent, lineStart + line.length, tokens.comment)
                false
            }

            indent == 0 && (trimmed == "---" || trimmed == "..." || trimmed.startsWith("%")) -> {
                tokens.add(lineStart, lineStart + trimmed.length, tokens.keyword)
                false
            }

            else -> highlightYamlEntry(tokens, line, lineStart, indent)
        }
    }

    private fun highlightYamlEntry(tokens: SyntaxTokens, line: String, lineStart: Int, indent: Int): Boolean {
        val contentEnd = yamlCommentStart(line, indent) ?: line.length
        tokens.add(lineStart + contentEnd, lineStart + line.length, tokens.comment)
        val content = line.substring(0, contentEnd)
        val keyMatch = yamlKeyPattern.find(content)
        keyMatch?.groups?.get(2)?.let { tokens.add(lineStart, it.range, tokens.key) }
        val valueStart = keyMatch?.let { it.range.last + 1 }
            ?: yamlListMarkerPattern.find(content)?.let { it.range.last + 1 }
            ?: indent
        return highlightYamlValue(tokens, line, lineStart, valueStart, contentEnd)
    }

    private fun highlightYamlValue(tokens: SyntaxTokens, line: String, lineStart: Int, from: Int, to: Int): Boolean {
        var start = line.skipWhitespace(from, to)
        var end = to
        while (end > start && line[end - 1].isWhitespace()) end--
        while (start < end && line[start] in "&*!") {
            val tokenEnd = (start until end).firstOrNull { line[it].isWhitespace() } ?: end
            tokens.add(lineStart + start, lineStart + tokenEnd, tokens.meta)
            start = line.skipWhitespace(tokenEnd, end)
        }
        val value = line.substring(start, end)
        val isBlockScalar = yamlBlockScalarPattern.matches(value)
        when {
            value.isEmpty() -> Unit
            value[0] == '[' || value[0] == '{' -> addYamlFlowTokens(tokens, value, lineStart + start)
            isBlockScalar -> tokens.add(lineStart + start, lineStart + end, tokens.keyword)
            else -> tokens.add(lineStart + start, lineStart + end, yamlScalarStyle(tokens, value))
        }
        return isBlockScalar
    }

    private fun addYamlFlowTokens(tokens: SyntaxTokens, value: String, offset: Int) {
        yamlFlowTokenPattern.findAll(value).forEach { match ->
            tokens.add(offset, match.range, yamlScalarStyle(tokens, match.value))
        }
    }

    private fun yamlScalarStyle(tokens: SyntaxTokens, value: String): SpanStyle = when {
        yamlNumberPattern.matches(value) -> tokens.number
        value.lowercase() in yamlKeywords -> tokens.keyword
        else -> tokens.string
    }

    private fun yamlCommentStart(line: String, from: Int): Int? {
        var quote: Char? = null
        var i = from
        while (i < line.length) {
            val c = line[i]
            val previous = line.getOrNull(i - 1)
            when {
                quote == '"' && c == '\\' -> i++

                quote != null && c == quote -> {
                    if (quote == '\'' && line.getOrNull(i + 1) == '\'') {
                        i++
                    } else {
                        quote = null
                    }
                }

                quote == null && (c == '"' || c == '\'') &&
                    (previous == null || previous.isWhitespace() || previous in "[{,") -> quote = c

                quote == null && c == '#' && (previous == null || previous.isWhitespace()) -> return i
            }
            i++
        }
        return null
    }

    private fun highlightProperties(code: String, theme: Theme, codeFontFamily: FontFamily): AnnotatedString = buildAnnotatedString {
        val tokens = SyntaxTokens(theme, codeFontFamily)
        var lineStart = 0
        var isContinuingValue = false
        code.split("\n").forEach { rawLine ->
            val line = rawLine.removeSuffix("\r")
            val indent = line.indentWidth()
            val isComment = !isContinuingValue && indent < line.length && line[indent] in "#!"
            when {
                isComment -> tokens.add(lineStart + indent, lineStart + line.length, tokens.comment)
                isContinuingValue -> addPropertiesValue(tokens, line, lineStart, indent)
                else -> highlightPropertiesEntry(tokens, line, lineStart, indent)
            }
            isContinuingValue = !isComment && line.takeLastWhile { it == '\\' }.length % 2 == 1
            lineStart += rawLine.length + 1
        }
        appendStyledRanges(code, tokens.ranges, codeFontFamily)
    }

    private fun highlightPropertiesEntry(tokens: SyntaxTokens, line: String, lineStart: Int, indent: Int) {
        var keyEnd = indent
        while (keyEnd < line.length && line[keyEnd] !in PROPERTIES_KEY_TERMINATORS) {
            keyEnd += if (line[keyEnd] == '\\') 2 else 1
        }
        keyEnd = minOf(keyEnd, line.length)
        tokens.add(lineStart + indent, lineStart + keyEnd, tokens.key)
        var valueStart = line.skipWhitespace(keyEnd, line.length)
        if (valueStart < line.length && line[valueStart] in "=:") valueStart++
        addPropertiesValue(tokens, line, lineStart, line.skipWhitespace(valueStart, line.length))
    }

    private fun addPropertiesValue(tokens: SyntaxTokens, line: String, lineStart: Int, from: Int) {
        var cursor = from
        propertiesPlaceholderPattern.findAll(line, from).forEach { match ->
            tokens.add(lineStart + cursor, lineStart + match.range.first, tokens.string)
            tokens.add(lineStart, match.range, tokens.meta)
            cursor = match.range.last + 1
        }
        tokens.add(lineStart + cursor, lineStart + line.length, tokens.string)
    }

    private fun highlightBatch(code: String, theme: Theme, codeFontFamily: FontFamily): AnnotatedString = buildAnnotatedString {
        val tokens = SyntaxTokens(theme, codeFontFamily)
        var lineStart = 0
        code.split("\n").forEach { rawLine ->
            val line = rawLine.removeSuffix("\r")
            val indent = line.indentWidth()
            val command = line.substring(indent)
            when {
                batchCommentPattern.containsMatchIn(command) ->
                    tokens.add(lineStart + indent, lineStart + line.length, tokens.comment)

                command.startsWith(":") ->
                    tokens.add(lineStart + indent, lineStart + line.trimEnd().length, tokens.key)

                else -> addBatchTokens(tokens, line, lineStart)
            }
            lineStart += rawLine.length + 1
        }
        appendStyledRanges(code, tokens.ranges, codeFontFamily)
    }

    private fun addBatchTokens(tokens: SyntaxTokens, line: String, lineStart: Int) {
        batchStringPattern.findAll(line).forEach { tokens.add(lineStart, it.range, tokens.string) }
        batchVariablePattern.findAll(line).forEach { tokens.add(lineStart, it.range, tokens.meta) }
        batchLabelReferencePattern.findAll(line).forEach { tokens.add(lineStart, it.range, tokens.key) }
        batchWordPattern.findAll(line).forEach { match ->
            when {
                match.value.lowercase() in batchKeywords -> tokens.add(lineStart, match.range, tokens.keyword)
                match.value.all(Char::isDigit) -> tokens.add(lineStart, match.range, tokens.number)
            }
        }
    }

    /**
     * Appends [source] with syntax tokens applied, keeping only the first non-overlapping token
     * at each position and preserving plain text between token ranges.
     */
    private fun AnnotatedString.Builder.appendStyledRanges(
        source: String,
        tokens: List<Pair<IntRange, SpanStyle>>,
        defaultFontFamily: FontFamily,
    ) {
        val sorted = tokens.sortedBy { it.first.first }
        val nonOverlapping = mutableListOf<Pair<IntRange, SpanStyle>>()
        var lastEnd = -1

        sorted.forEach { token ->
            if (token.first.first > lastEnd) {
                nonOverlapping.add(token)
                lastEnd = token.first.last
            }
        }

        var currentIndex = 0
        for (token in nonOverlapping) {
            val range = token.first
            val style = token.second
            if (currentIndex < range.first) {
                withStyle(SpanStyle(fontFamily = defaultFontFamily)) {
                    append(source.substring(currentIndex, range.first))
                }
            }
            withStyle(style) {
                append(source.substring(range))
            }
            currentIndex = range.last + 1
        }

        if (currentIndex < source.length) {
            withStyle(SpanStyle(fontFamily = defaultFontFamily)) {
                append(source.substring(currentIndex))
            }
        }
    }

    private fun MutableList<Pair<IntRange, SpanStyle>>.addMatches(
        pattern: Regex,
        source: String,
        style: SpanStyle,
    ) {
        pattern.findAll(source).forEach { match ->
            add(match.range to style)
        }
    }

    private fun collectTokens(
        source: String,
        vararg patternStyles: Pair<Regex, SpanStyle>,
    ): MutableList<Pair<IntRange, SpanStyle>> = mutableListOf<Pair<IntRange, SpanStyle>>().also { tokens ->
        for (patternStyle in patternStyles) {
            val pattern = patternStyle.first
            val style = patternStyle.second
            tokens.addMatches(pattern, source, style)
        }
    }
}
