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
import io.askimo.core.language.CodeLanguage
import io.askimo.core.language.FoldStyle

internal data class EditorFoldRegion(
    val id: String,
    val startLine: Int,
    val endLine: Int,
    val startOffset: Int,
    val replaceStartOffset: Int,
    val hiddenStartOffset: Int,
    val hiddenEndOffset: Int,
    // Bracket folds stop hiding at the closing delimiter so the collapsed line reads `{ ⋯ }`.
    val shouldKeepClosingDelimiter: Boolean = false,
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
    val shouldKeepClosingDelimiter: Boolean,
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
    val isRevertEdit: Boolean,
    val regionIdsToExpand: Set<String>,
)

private data class FoldOpener(val char: Char, val line: Int)

private data class BracketFold(val startLine: Int, val endLine: Int, val opener: Char, val closeOffset: Int)

/** Foldable regions of [text], using the fold styles and comment syntax of [language]. */
internal fun findEditorFoldRegions(text: String, language: CodeLanguage?): List<EditorFoldRegion> {
    if (text.isEmpty() || language == null || language.folding.isEmpty()) return emptyList()

    val starts = lineStartOffsets(text)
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
            id = "${language.id}|$occurrenceKey|$occurrence",
            startLine = startLine,
            endLine = endLine,
            startOffset = starts[startLine],
            replaceStartOffset = replaceStart,
            hiddenStartOffset = hiddenStart,
            hiddenEndOffset = hiddenEnd,
            shouldKeepClosingDelimiter = closeOffset != null,
        )
    }

    if (FoldStyle.BRACKETS in language.folding) {
        findBracketFoldRegions(text, language, starts).forEach { fold ->
            addRegion(fold.startLine, fold.endLine, "bracket", fold.opener.toString(), fold.closeOffset)
        }
    }
    if (FoldStyle.INDENTATION in language.folding) {
        findIndentFoldRegions(text, language, starts).forEach { (startLine, endLine) ->
            addRegion(startLine, endLine, "indent", ":")
        }
    }

    return regions.distinctBy(EditorFoldRegion::id).sortedWith(
        compareBy<EditorFoldRegion> { it.startLine }.thenByDescending { it.endLine },
    )
}

private fun findBracketFoldRegions(
    text: String,
    language: CodeLanguage,
    lineStarts: IntArray,
): List<BracketFold> {
    val comments = language.comments
    val lineComment = comments?.line
    val blockStart = comments?.blockStart
    val blockEnd = comments?.blockEnd
    val stack = mutableListOf<FoldOpener>()
    val regions = mutableListOf<BracketFold>()
    var index = 0

    while (index < text.length) {
        val char = text[index]
        index = when {
            lineComment != null && text.startsWith(lineComment, index) ->
                text.indexOf('\n', index).let { if (it < 0) text.length else it }

            blockStart != null && blockEnd != null && text.startsWith(blockStart, index) ->
                skipBlockComment(text, index, blockStart, blockEnd, comments.areNestedBlocksSupported)

            language == CodeLanguage.RUST && char == '\'' && isRustLifetime(text, index) -> index + 1

            char == '"' || char == '\'' || char == '`' -> {
                val delimiter = when {
                    char != '`' && text.startsWith("$char$char$char", index) -> "$char$char$char"
                    else -> char.toString()
                }
                skipQuotedText(text, index, delimiter)
            }

            else -> {
                trackBracket(char, index, lineStarts, stack, regions)
                index + 1
            }
        }
    }
    return regions
}

private fun trackBracket(
    char: Char,
    index: Int,
    lineStarts: IntArray,
    stack: MutableList<FoldOpener>,
    regions: MutableList<BracketFold>,
) {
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
}

private fun isRustLifetime(text: String, apostropheIndex: Int): Boolean {
    val first = text.getOrNull(apostropheIndex + 1) ?: return false
    if (!first.isLetter() && first != '_') return false
    var index = apostropheIndex + 2
    while (text.getOrNull(index)?.let { it.isLetterOrDigit() || it == '_' } == true) index++
    return text.getOrNull(index) != '\''
}

private fun skipBlockComment(text: String, start: Int, blockStart: String, blockEnd: String, nested: Boolean): Int {
    var depth = 1
    var index = start + blockStart.length
    while (index < text.length) {
        when {
            nested && text.startsWith(blockStart, index) -> {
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
    language: CodeLanguage,
    lineStarts: IntArray,
): List<Pair<Int, Int>> {
    val lines = lineStarts.indices.map { line ->
        text.substring(lineStarts[line], lineContentEnd(text, lineStarts, line))
    }
    val codeLines = indentationCodeLines(lines, language)
    val regions = mutableListOf<Pair<Int, Int>>()
    for (index in lines.indices) {
        val endLine = indentBlockEndLine(lines, codeLines[index].trimEnd(), index, language)
        if (endLine != null && endLine > index) regions += index to endLine
    }
    return regions
}

/** The last line of the indented block opened by line [index], or null when it opens no block. */
private fun indentBlockEndLine(
    lines: List<String>,
    content: String,
    index: Int,
    language: CodeLanguage,
): Int? {
    val isBlockHeader = if (language == CodeLanguage.PYTHON) {
        content.endsWith(':')
    } else {
        content.endsWith(':') ||
            content.trimStart().startsWith("- ") ||
            content.matches(Regex(""".*:\s*[|>][+-]?[1-9]?[+-]?\s*"""))
    }
    if (!isBlockHeader || content.isBlank()) return null

    val indentation = indentationWidth(lines[index])
    val firstChild = (index + 1 until lines.size).firstOrNull { lines[it].isNotBlank() }
        ?: return null
    if (indentationWidth(lines[firstChild]) <= indentation) return null

    var endLine = firstChild
    for (next in firstChild + 1 until lines.size) {
        if (lines[next].isNotBlank() && indentationWidth(lines[next]) <= indentation) break
        if (lines[next].isNotBlank()) endLine = next
    }
    return endLine
}

private fun indentationCodeLines(lines: List<String>, language: CodeLanguage): List<String> {
    val lineComment = language.comments?.line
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
            if (lineComment != null && line.startsWith(lineComment, index)) break
            if (char == '"' || char == '\'') {
                val triple = "$char$char$char"
                if (language == CodeLanguage.PYTHON && line.startsWith(triple, index)) {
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
                        doubledSingleQuoteEscapes = language == CodeLanguage.YAML,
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
        val isHiddenTextTouched = changedRanges.any { range ->
            if (range.collapsed) {
                range.min > replacement.start && range.min < replacement.end
            } else {
                range.min < replacement.end && range.max > replacement.start
            }
        }
        val isFoldCoveredBySelection = originalSelection.min <= replacement.start && originalSelection.max >= replacement.end
        when {
            isHiddenTextTouched && !isFoldCoveredBySelection -> hiddenTextEdits += replacement.regionId

            isHiddenTextTouched -> Unit

            changedRanges.any { range ->
                range.max == replacement.start || (replacement.shouldKeepClosingDelimiter && range.min == replacement.end)
            } -> edgeEdits += replacement.regionId
        }
    }
    return if (hiddenTextEdits.isNotEmpty()) {
        EditorFoldEditImpact(isRevertEdit = true, regionIdsToExpand = hiddenTextEdits)
    } else {
        EditorFoldEditImpact(isRevertEdit = false, regionIdsToExpand = edgeEdits)
    }
}

/**
 * Applies the folds and styles of [current] to the text field output. [current] is read on every
 * transform, so one instance can stay attached while the folding plan changes. Text that no longer
 * matches the plan (between an edit and the next recomposition) is shown untransformed.
 */
internal fun editorFoldOutputTransformation(current: () -> EditorFoldingTransformation): OutputTransformation = OutputTransformation {
    val folding = current()
    val hasFolding = folding.replacements.isNotEmpty() || folding.text.spanStyles.isNotEmpty()
    if (hasFolding && asCharSequence().contentEquals(folding.sourceText)) {
        folding.replacements.asReversed().forEach { replace(it.start, it.end, it.text) }
        if (length == folding.text.length) {
            folding.text.spanStyles.forEach { span ->
                if (span.start < span.end) addStyle(span.item, span.start, span.end)
            }
        }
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
        for (region in outerCollapsed) {
            val replaceStart = region.replaceStartOffset.coerceIn(sourceOffset, source.length)
            val replaceEnd = region.hiddenEndOffset.coerceIn(replaceStart, source.length)
            if (replaceStart < sourceOffset || replaceEnd <= replaceStart) continue
            appendSourceRange(sourceOffset, replaceStart)

            val outputStart = length
            val markerOffset = outputStart + 1
            placeholderOffsets[region.id] = markerOffset
            for (offset in replaceStart until replaceEnd) {
                originalToTransformed[offset] = markerOffset
            }
            setReverse(outputStart, replaceStart)
            val placeholder = if (region.shouldKeepClosingDelimiter) " ⋯ " else " ⋯"
            withStyle(placeholderStyle) {
                append(placeholder)
            }
            setReverse(outputStart + 1, region.hiddenStartOffset)
            setReverse(outputStart + 2, region.hiddenStartOffset)
            val hasLineBreak = !region.shouldKeepClosingDelimiter &&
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
                shouldKeepClosingDelimiter = region.shouldKeepClosingDelimiter,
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
