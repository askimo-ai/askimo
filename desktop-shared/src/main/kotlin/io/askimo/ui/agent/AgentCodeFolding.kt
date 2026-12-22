/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

internal data class EditorFoldRegion(
    val id: String,
    val startLine: Int,
    val endLine: Int,
    val startOffset: Int,
    val replaceStartOffset: Int,
    val hiddenStartOffset: Int,
    val hiddenEndOffset: Int,
    // Bracket folds stop hiding at the closing delimiter so the collapsed line reads `{ ⋯ }`.
    val keepsClosingDelimiter: Boolean = false,
)

internal interface EditorFoldOffsetMapping {
    fun originalToTransformed(offset: Int): Int

    fun transformedToOriginal(offset: Int): Int

    companion object {
        val Identity: EditorFoldOffsetMapping = object : EditorFoldOffsetMapping {
            override fun originalToTransformed(offset: Int): Int = offset

            override fun transformedToOriginal(offset: Int): Int = offset
        }
    }
}

/** Source range `[start, end)` shown as [text] while the region is collapsed. */
internal data class EditorFoldReplacement(
    val regionId: String,
    val start: Int,
    val end: Int,
    val text: String,
    val keepsClosingDelimiter: Boolean,
)

internal data class EditorFoldingTransformation(
    val sourceText: String,
    val text: AnnotatedString,
    val offsetMapping: EditorFoldOffsetMapping,
    val replacements: List<EditorFoldReplacement>,
    val visibleRegions: List<EditorFoldRegion>,
    val placeholderOffsets: Map<String, Int>,
)

internal data class EditorFoldEditImpact(
    val revertEdit: Boolean,
    val regionIdsToExpand: Set<String>,
)

private data class FoldOpener(val char: Char, val line: Int)

private data class BracketFold(val startLine: Int, val endLine: Int, val opener: Char, val closeOffset: Int)

private val braceLanguages = setOf(
    "c",
    "cpp",
    "csharp",
    "go",
    "java",
    "javascript",
    "json",
    "kotlin",
    "php",
    "python",
    "rs",
    "shell",
    "swift",
    "typescript",
)

internal fun findEditorFoldRegions(text: String, language: String): List<EditorFoldRegion> {
    if (text.isEmpty()) return emptyList()

    val starts = lineStartOffsets(text)
    val normalizedLanguage = normalizeFoldLanguage(language)
    val regions = mutableListOf<EditorFoldRegion>()
    val idOccurrences = mutableMapOf<String, Int>()

    fun addRegion(startLine: Int, endLine: Int, kind: String, discriminator: String, closeOffset: Int? = null) {
        if (startLine !in starts.indices || endLine !in starts.indices || endLine <= startLine) return
        val hiddenStart = starts[startLine + 1]
        val hiddenEnd = closeOffset ?: starts.getOrElse(endLine + 1) { text.length }

        var replaceStart = hiddenStart - 1
        if (replaceStart > 0 && text[replaceStart - 1] == '\r') replaceStart--
        if (replaceStart >= hiddenEnd) return
        val header = text.substring(starts[startLine], lineContentEnd(text, starts, startLine)).trim()
        val occurrenceKey = "$kind|$discriminator|$header"
        val occurrence = idOccurrences.getOrDefault(occurrenceKey, 0)
        idOccurrences[occurrenceKey] = occurrence + 1
        regions += EditorFoldRegion(
            id = "$normalizedLanguage|$occurrenceKey|$occurrence",
            startLine = startLine,
            endLine = endLine,
            startOffset = starts[startLine],
            replaceStartOffset = replaceStart,
            hiddenStartOffset = hiddenStart,
            hiddenEndOffset = hiddenEnd,
            keepsClosingDelimiter = closeOffset != null,
        )
    }

    if (normalizedLanguage in braceLanguages) {
        findBracketFoldRegions(text, normalizedLanguage, starts).forEach { fold ->
            addRegion(fold.startLine, fold.endLine, "bracket", fold.opener.toString(), fold.closeOffset)
        }
    }
    if (normalizedLanguage == "python" || normalizedLanguage == "yaml") {
        findIndentFoldRegions(text, normalizedLanguage, starts).forEach { (startLine, endLine) ->
            addRegion(startLine, endLine, "indent", ":")
        }
    }

    return regions.distinctBy(EditorFoldRegion::id).sortedWith(
        compareBy<EditorFoldRegion> { it.startLine }.thenByDescending { it.endLine },
    )
}

private fun findBracketFoldRegions(
    text: String,
    language: String,
    lineStarts: IntArray,
): List<BracketFold> {
    val lineComment = when (language) {
        "json" -> null
        "python", "yaml", "ruby", "shell", "toml" -> "#"
        "sql" -> "--"
        else -> "//"
    }
    val supportsBlockComments = language !in setOf("json", "python", "yaml", "ruby", "shell", "toml", "sql")
    val stack = mutableListOf<FoldOpener>()
    val regions = mutableListOf<BracketFold>()
    var index = 0

    while (index < text.length) {
        if (lineComment != null && text.startsWith(lineComment, index)) {
            index = text.indexOf('\n', index).let { if (it < 0) text.length else it }
            continue
        }
        if (supportsBlockComments && text.startsWith("/*", index)) {
            index = skipBlockComment(text, index, language)
            continue
        }

        val char = text[index]
        if (language == "rs" && char == '\'' && isRustLifetime(text, index)) {
            index++
            continue
        }
        if (char == '"' || char == '\'' || char == '`') {
            val delimiter = when {
                char != '`' && text.startsWith("$char$char$char", index) -> "$char$char$char"
                else -> char.toString()
            }
            index = skipQuotedText(text, index, delimiter)
            continue
        }

        when (char) {
            '{', '[' -> stack += FoldOpener(char, logicalLineAt(lineStarts, index))

            '}', ']' -> {
                val expected = if (char == '}') '{' else '['
                if (stack.lastOrNull()?.char == expected) {
                    val opener = stack.removeAt(stack.lastIndex)
                    val endLine = logicalLineAt(lineStarts, index)
                    if (endLine > opener.line) regions += BracketFold(opener.line, endLine, opener.char, index)
                }
            }
        }
        index++
    }
    return regions
}

private fun isRustLifetime(text: String, apostropheIndex: Int): Boolean {
    val first = text.getOrNull(apostropheIndex + 1) ?: return false
    if (!first.isLetter() && first != '_') return false
    var index = apostropheIndex + 2
    while (text.getOrNull(index)?.let { it.isLetterOrDigit() || it == '_' } == true) index++
    return text.getOrNull(index) != '\''
}

private fun skipBlockComment(text: String, start: Int, language: String): Int {
    val supportsNestedComments = language == "kotlin" || language == "rs"
    var depth = 1
    var index = start + 2
    while (index < text.length) {
        when {
            supportsNestedComments && text.startsWith("/*", index) -> {
                depth++
                index += 2
            }

            text.startsWith("*/", index) -> {
                depth--
                index += 2
                if (depth == 0) return index
            }

            else -> index++
        }
    }
    return text.length
}

private fun skipQuotedText(
    text: String,
    openingIndex: Int,
    delimiter: String,
    doubledSingleQuoteEscapes: Boolean = false,
): Int {
    var index = openingIndex + delimiter.length
    while (index < text.length) {
        if (text.startsWith(delimiter, index)) {
            if (doubledSingleQuoteEscapes && delimiter == "'" && text.getOrNull(index + 1) == '\'') {
                index += 2
            } else {
                return index + delimiter.length
            }
        } else if (text[index] == '\\') {
            index = (index + 2).coerceAtMost(text.length)
        } else {
            index++
        }
    }
    return text.length
}

private fun findIndentFoldRegions(
    text: String,
    language: String,
    lineStarts: IntArray,
): List<Pair<Int, Int>> {
    val lines = lineStarts.indices.map { line ->
        text.substring(lineStarts[line], lineContentEnd(text, lineStarts, line))
    }
    val codeLines = indentationCodeLines(lines, language)
    val regions = mutableListOf<Pair<Int, Int>>()
    lines.forEachIndexed { index, line ->
        val content = codeLines[index].trimEnd()
        val isBlockHeader = when (language) {
            "python" -> content.endsWith(':')

            else -> content.endsWith(':') ||
                content.trimStart().startsWith("- ") ||
                content.matches(Regex(""".*:\s*[|>][+-]?[1-9]?[+-]?\s*"""))
        }
        if (!isBlockHeader || content.isBlank()) return@forEachIndexed

        val indentation = indentationWidth(line)
        val firstChild = (index + 1 until lines.size).firstOrNull { lines[it].isNotBlank() }
            ?: return@forEachIndexed
        if (indentationWidth(lines[firstChild]) <= indentation) return@forEachIndexed

        var endLine = firstChild
        for (next in firstChild + 1 until lines.size) {
            if (lines[next].isNotBlank() && indentationWidth(lines[next]) <= indentation) break
            if (lines[next].isNotBlank()) endLine = next
        }
        if (endLine > index) regions += index to endLine
    }
    return regions
}

private fun indentationCodeLines(lines: List<String>, language: String): List<String> {
    var multilineDelimiter: String? = null
    return lines.map { line ->
        val code = StringBuilder()
        var index = 0
        while (index < line.length) {
            val multiline = multilineDelimiter
            if (multiline != null) {
                val closingIndex = line.indexOf(multiline, index)
                if (closingIndex < 0) {
                    code.append(" ".repeat(line.length - index))
                    index = line.length
                } else {
                    val skipped = closingIndex + multiline.length - index
                    code.append(" ".repeat(skipped))
                    index = closingIndex + multiline.length
                    multilineDelimiter = null
                }
                continue
            }

            val char = line[index]
            if (char == '#') break
            if (char == '"' || char == '\'') {
                val triple = "$char$char$char"
                if (language == "python" && line.startsWith(triple, index)) {
                    val closingIndex = line.indexOf(triple, index + triple.length)
                    if (closingIndex < 0) {
                        multilineDelimiter = triple
                        code.append(" ".repeat(line.length - index))
                        index = line.length
                    } else {
                        val skipped = closingIndex + triple.length - index
                        code.append(" ".repeat(skipped))
                        index = closingIndex + triple.length
                    }
                } else {
                    val end = skipQuotedText(
                        text = line,
                        openingIndex = index,
                        delimiter = char.toString(),
                        doubledSingleQuoteEscapes = language == "yaml",
                    )
                    code.append(" ".repeat(end - index))
                    index = end
                }
            } else {
                code.append(char)
                index++
            }
        }
        code.toString()
    }
}

private fun indentationWidth(line: String): Int {
    var width = 0
    for (char in line) {
        when (char) {
            ' ' -> width++
            '\t' -> width += 4 - width % 4
            else -> return width
        }
    }
    return width
}

private fun lineContentEnd(text: String, lineStarts: IntArray, line: Int): Int {
    val nextStart = lineStarts.getOrElse(line + 1) { text.length }
    var end = if (nextStart > lineStarts[line] && text[nextStart - 1] == '\n') nextStart - 1 else nextStart
    if (end > lineStarts[line] && text[end - 1] == '\r') end--
    return end
}

private fun normalizeFoldLanguage(language: String): String = when (language.lowercase()) {
    "kt", "kts" -> "kotlin"
    "py", "python3" -> "python"
    "js", "jsx", "node" -> "javascript"
    "ts", "tsx" -> "typescript"
    "cc", "cxx", "h", "hh", "hpp" -> "cpp"
    "cjs", "mjs" -> "javascript"
    "cts", "mts" -> "typescript"
    "c#", "cs" -> "csharp"
    "golang" -> "go"
    "rust" -> "rs"
    "yml" -> "yaml"
    "bash", "sh", "zsh", "fish" -> "shell"
    else -> language.lowercase()
}

/**
 * Collapsed regions with a selection endpoint inside their hidden text. Endpoints on the fold edges
 * stay visible, so a selection that spans a whole collapsed block keeps it collapsed.
 */
internal fun foldedRegionsContainingSelection(
    regions: List<EditorFoldRegion>,
    foldedRegionIds: Set<String>,
    selection: TextRange,
): Set<String> = regions.asSequence()
    .filter { it.id in foldedRegionIds }
    .filter { region ->
        listOf(selection.start, selection.end).any { offset ->
            offset > region.replaceStartOffset && offset < region.hiddenEndOffset
        }
    }
    .map(EditorFoldRegion::id)
    .toSet()

/**
 * Decides how a user edit interacts with collapsed folds. The text field treats each placeholder as
 * one unit, so a single Backspace next to `⋯` would delete the whole hidden block; such edits are
 * reverted and the fold is expanded instead. Edits that only touch a fold edge are kept, but the fold
 * opens so the new text is not hidden.
 */
internal fun foldEditImpact(
    replacements: List<EditorFoldReplacement>,
    originalSelection: TextRange,
    changedRanges: List<TextRange>,
): EditorFoldEditImpact {
    val hiddenTextEdits = mutableSetOf<String>()
    val edgeEdits = mutableSetOf<String>()
    replacements.forEach { replacement ->
        val touchesHiddenText = changedRanges.any { range ->
            if (range.collapsed) {
                range.min > replacement.start && range.min < replacement.end
            } else {
                range.min < replacement.end && range.max > replacement.start
            }
        }
        val selectionCoversFold = originalSelection.min <= replacement.start && originalSelection.max >= replacement.end
        when {
            touchesHiddenText && !selectionCoversFold -> hiddenTextEdits += replacement.regionId

            touchesHiddenText -> Unit

            changedRanges.any { range ->
                range.max == replacement.start || (replacement.keepsClosingDelimiter && range.min == replacement.end)
            } -> edgeEdits += replacement.regionId
        }
    }
    return if (hiddenTextEdits.isNotEmpty()) {
        EditorFoldEditImpact(revertEdit = true, regionIdsToExpand = hiddenTextEdits)
    } else {
        EditorFoldEditImpact(revertEdit = false, regionIdsToExpand = edgeEdits)
    }
}

/**
 * Applies the folds and styles of [current] to the text field output. [current] is read on every
 * transform, so one instance can stay attached while the folding plan changes. Text that no longer
 * matches the plan (between an edit and the next recomposition) is shown untransformed.
 */
internal fun editorFoldOutputTransformation(current: () -> EditorFoldingTransformation): OutputTransformation = OutputTransformation {
    val folding = current()
    if (folding.replacements.isEmpty() && folding.text.spanStyles.isEmpty()) return@OutputTransformation
    if (!asCharSequence().contentEquals(folding.sourceText)) return@OutputTransformation
    folding.replacements.asReversed().forEach { replace(it.start, it.end, it.text) }
    if (length != folding.text.length) return@OutputTransformation
    folding.text.spanStyles.forEach { span ->
        if (span.start < span.end) addStyle(span.item, span.start, span.end)
    }
}

internal fun foldEditorText(
    source: AnnotatedString,
    regions: List<EditorFoldRegion>,
    foldedRegionIds: Set<String>,
    placeholderStyle: SpanStyle,
): EditorFoldingTransformation {
    val collapsed = regions.filter { it.id in foldedRegionIds }

    // Line-based nesting: a block opening on a collapsed bracket's closing line (e.g. `} else {`)
    // shares the collapsed visual line, so it cannot be shown or toggled separately.
    fun EditorFoldRegion.isNestedIn(outer: EditorFoldRegion): Boolean = outer.id != id && startLine > outer.startLine && startLine <= outer.endLine
    val outerCollapsed = collapsed.filterNot { candidate ->
        collapsed.any { outer -> candidate.isNestedIn(outer) }
    }.sortedBy(EditorFoldRegion::replaceStartOffset)
    val visibleRegions = regions.filterNot { candidate ->
        outerCollapsed.any { outer -> candidate.isNestedIn(outer) }
    }.groupBy(EditorFoldRegion::startLine)
        .values
        .map { sameLine -> sameLine.maxBy(EditorFoldRegion::endLine) }
        .sortedBy(EditorFoldRegion::startLine)

    if (outerCollapsed.isEmpty()) {
        return EditorFoldingTransformation(
            sourceText = source.text,
            text = source,
            offsetMapping = EditorFoldOffsetMapping.Identity,
            replacements = emptyList(),
            visibleRegions = visibleRegions,
            placeholderOffsets = emptyMap(),
        )
    }

    val originalToTransformed = IntArray(source.length + 1)
    val transformedToOriginal = mutableListOf<Int>()
    val placeholderOffsets = mutableMapOf<String, Int>()
    val replacements = mutableListOf<EditorFoldReplacement>()
    val output = buildAnnotatedString {
        fun setReverse(index: Int, sourceOffset: Int) {
            while (transformedToOriginal.size <= index) transformedToOriginal += sourceOffset
            transformedToOriginal[index] = sourceOffset
        }

        fun appendSourceRange(start: Int, end: Int) {
            val outputStart = length
            for (offset in start..end) {
                originalToTransformed[offset] = outputStart + offset - start
                setReverse(outputStart + offset - start, offset)
            }
            append(source.subSequence(start, end))
        }

        var sourceOffset = 0
        outerCollapsed.forEach { region ->
            val replaceStart = region.replaceStartOffset.coerceIn(sourceOffset, source.length)
            val replaceEnd = region.hiddenEndOffset.coerceIn(replaceStart, source.length)
            if (replaceStart < sourceOffset || replaceEnd <= replaceStart) return@forEach
            appendSourceRange(sourceOffset, replaceStart)

            val outputStart = length
            val markerOffset = outputStart + 1
            placeholderOffsets[region.id] = markerOffset
            for (offset in replaceStart until replaceEnd) {
                originalToTransformed[offset] = markerOffset
            }
            setReverse(outputStart, replaceStart)
            val placeholder = if (region.keepsClosingDelimiter) " ⋯ " else " ⋯"
            withStyle(placeholderStyle) {
                append(placeholder)
            }
            setReverse(outputStart + 1, region.hiddenStartOffset)
            setReverse(outputStart + 2, region.hiddenStartOffset)
            val hasLineBreak = !region.keepsClosingDelimiter &&
                replaceEnd > replaceStart &&
                source.text[replaceEnd - 1] == '\n'
            if (hasLineBreak) {
                append('\n')
            }
            replacements += EditorFoldReplacement(
                regionId = region.id,
                start = replaceStart,
                end = replaceEnd,
                text = if (hasLineBreak) "$placeholder\n" else placeholder,
                keepsClosingDelimiter = region.keepsClosingDelimiter,
            )
            setReverse(length, replaceEnd)
            originalToTransformed[replaceEnd] = length
            sourceOffset = replaceEnd
        }
        appendSourceRange(sourceOffset, source.length)
    }

    val mapping = object : EditorFoldOffsetMapping {
        override fun originalToTransformed(offset: Int): Int = originalToTransformed[offset.coerceIn(0, originalToTransformed.lastIndex)]

        override fun transformedToOriginal(offset: Int): Int = transformedToOriginal.getOrElse(offset.coerceIn(0, output.length)) { source.length }
    }
    return EditorFoldingTransformation(
        sourceText = source.text,
        text = output,
        offsetMapping = mapping,
        replacements = replacements,
        visibleRegions = visibleRegions,
        placeholderOffsets = placeholderOffsets,
    )
}
