/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import java.util.regex.Matcher
import java.util.regex.Pattern
import kotlin.math.max
import kotlin.math.min

/**
 * Offset convention: search columns exclude a leading UTF-8 BOM, as ripgrep reports them, while
 * text decoded by Java keeps it as `U+FEFF`. Code that works on such text adds [bomShift].
 */
object WorkspaceSearchOffsets {
    const val BOM: Char = '\uFEFF'

    fun leadingBomLength(text: CharSequence): Int = if (text.isNotEmpty() && text[0] == BOM) 1 else 0

    /** Characters to add to a search column on [line] (1-based) to index into [text]. */
    fun bomShift(text: CharSequence, line: Int): Int = if (line == 1) leadingBomLength(text) else 0
}

/** Builds the Java pattern shared by the open-buffer overlay, the JVM fallback, and Replace. */
object WorkspaceSearchPatterns {
    /** @throws java.util.regex.PatternSyntaxException when [query] is not a valid Java regex. */
    fun compile(query: String, mode: SearchMode, caseSensitive: Boolean, wholeWord: Boolean): Pattern {
        val body = if (mode == SearchMode.LITERAL) Pattern.quote(query) else query
        val source = if (wholeWord) "\\b(?:$body)\\b" else body
        // ripgrep's \w, \b, \d and case folding are Unicode-aware; Java's defaults are ASCII-only.
        var flags = Pattern.UNICODE_CHARACTER_CLASS
        if (!caseSensitive) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        return Pattern.compile(source, flags)
    }

    fun compile(request: WorkspaceSearchRequest): Pattern = compile(request.query, request.mode, request.isCaseSensitive, request.isWholeWord)

    /** True when the query needs multiline search, which v1 does not support. */
    fun isMultiline(query: String, mode: SearchMode): Boolean {
        if ('\n' in query) return true
        if (mode == SearchMode.LITERAL) return false
        var index = 0
        while (index < query.length) {
            if (query[index] == '\\' && index + 1 < query.length) {
                if (query[index + 1] == 'n') return true
                index += 2
            } else {
                index++
            }
        }
        return false
    }
}

/** Expands a replacement string the same way for preview and apply. */
object WorkspaceReplacement {
    /**
     * In [SearchMode.REGEX], `$0`..`$n` insert numbered groups (the longest valid group number
     * wins, as in Java) and `$$` inserts `$`; any other `$` is literal. A group that did not
     * participate inserts nothing. In [SearchMode.LITERAL] the replacement is used as typed.
     */
    fun render(match: java.util.regex.MatchResult, replacement: String, mode: SearchMode): String {
        if (mode == SearchMode.LITERAL || '$' !in replacement) return replacement
        val out = StringBuilder(replacement.length)
        var index = 0
        while (index < replacement.length) {
            val c = replacement[index]
            val next = replacement.getOrNull(index + 1)
            index = when {
                c != '$' || next == null -> {
                    out.append(c)
                    index + 1
                }

                next == '$' -> {
                    out.append('$')
                    index + 2
                }

                !next.isAsciiDigit() || next.digitToInt() > match.groupCount() -> {
                    out.append(c)
                    index + 1
                }

                else -> appendGroup(match, replacement, index + 1, out)
            }
        }
        return out.toString()
    }

    /** Appends the longest valid group whose number starts at [digitIndex]; returns the index after it. */
    private fun appendGroup(
        match: java.util.regex.MatchResult,
        replacement: String,
        digitIndex: Int,
        out: StringBuilder,
    ): Int {
        var group = replacement[digitIndex].digitToInt()
        var end = digitIndex + 1
        while (end < replacement.length && replacement[end].isAsciiDigit()) {
            val candidate = group * 10 + replacement[end].digitToInt()
            if (candidate > match.groupCount()) break
            group = candidate
            end++
        }
        match.group(group)?.let(out::append)
        return end
    }

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
}

/** One replacement; [start] and [end] index into the text it was computed from. */
data class TextEdit(val start: Int, val end: Int, val newText: String)

/** A match found for Replace, with its search position ([line], columns) and its [edit]. */
data class PlannedEdit(
    val line: Int,
    val startColumn: Int,
    val endColumn: Int,
    val edit: TextEdit,
)

/** Pure edit computation for Replace; file access and undo live in the desktop layer. */
object WorkspaceReplaceEdits {
    /**
     * Finds every match in [text] line by line, as search does, and renders its replacement.
     * [text] may be raw file text (any line endings, leading BOM); edit offsets index into it.
     */
    fun plan(text: String, pattern: Pattern, replacement: String, mode: SearchMode): List<PlannedEdit> {
        val edits = mutableListOf<PlannedEdit>()
        forEachLineMatch(text, pattern) { line, lineStart, _, matcher ->
            edits += PlannedEdit(
                line = line,
                startColumn = matcher.start() - lineStart,
                endColumn = matcher.end() - lineStart,
                edit = TextEdit(matcher.start(), matcher.end(), WorkspaceReplacement.render(matcher, replacement, mode)),
            )
            true
        }
        return edits
    }

    /** Applies non-overlapping [edits] in one pass; offsets refer to the original [text]. */
    fun apply(text: String, edits: List<TextEdit>): String {
        if (edits.isEmpty()) return text
        val sorted = edits.sortedBy { it.start }
        sorted.zipWithNext().forEach { (a, b) -> require(a.end <= b.start) { "Overlapping edits at ${a.start} and ${b.start}" } }
        val out = StringBuilder(text.length)
        var cursor = 0
        sorted.forEach { edit ->
            require(edit.start >= cursor && edit.end <= text.length) { "Edit ${edit.start}..${edit.end} is out of range" }
            out.append(text, cursor, edit.start).append(edit.newText)
            cursor = edit.end
        }
        return out.append(text, cursor, text.length).toString()
    }

    /** The edits that turn `apply(text, edits)` back into [text]. */
    fun invert(text: String, edits: List<TextEdit>): List<TextEdit> {
        var delta = 0
        return edits.sortedBy { it.start }.map { edit ->
            val start = edit.start + delta
            delta += edit.newText.length - (edit.end - edit.start)
            TextEdit(start, start + edit.newText.length, text.substring(edit.start, edit.end))
        }
    }
}

/**
 * Runs [pattern] over each line of [text], the way ripgrep sees lines: only `\n` ends a line,
 * a `\r` before `\n` is not part of the line (`--crlf`), and a lone `\r` is ordinary text.
 * Matching starts after a leading BOM. Zero-length matches are skipped. [onMatch] receives the
 * 1-based line, the line's start and content end, and the matcher; it returns false to stop.
 */
internal inline fun forEachLineMatch(
    text: CharSequence,
    pattern: Pattern,
    onMatch: (line: Int, lineStart: Int, lineEnd: Int, matcher: Matcher) -> Boolean,
) {
    val matcher = pattern.matcher(text)
    var lineStart = WorkspaceSearchOffsets.leadingBomLength(text)
    var line = 1
    val length = text.length
    while (lineStart <= length) {
        var newline = lineStart
        while (newline < length && text[newline] != '\n') newline++
        val hasNewline = newline < length
        val lineEnd = if (hasNewline && newline > lineStart && text[newline - 1] == '\r') newline - 1 else newline
        matcher.region(lineStart, lineEnd)
        while (matcher.find()) {
            if (matcher.end() == matcher.start()) continue
            if (!onMatch(line, lineStart, lineEnd, matcher)) return
        }
        if (!hasNewline) return
        lineStart = newline + 1
        line++
    }
}

internal data class TextScanResult(
    val matches: List<SearchMatch>,
    /** More matches exist than were kept. */
    val hasOverflow: Boolean,
    val hasTimedOut: Boolean,
)

/** Thrown from [DeadlineCharSequence] when the per-file regex budget runs out. */
internal class RegexBudgetExceeded : RuntimeException(null, null, false, false)

/**
 * Wraps text for Java regex so a slow pattern can be stopped: every few thousand reads it checks
 * [deadlineNanos] and [isCancelled]. Java's regex engine has no timeout of its own.
 */
internal class DeadlineCharSequence(
    private val base: CharSequence,
    private val deadlineNanos: Long,
    private val isCancelled: () -> Boolean,
) : CharSequence {
    private var reads = 0

    override val length: Int get() = base.length

    override fun get(index: Int): Char {
        if (++reads and CHECK_INTERVAL_MASK == 0) {
            if (isCancelled()) throw kotlinx.coroutines.CancellationException("Search cancelled")
            if (System.nanoTime() - deadlineNanos > 0) throw RegexBudgetExceeded()
        }
        return base[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = base.subSequence(startIndex, endIndex)

    override fun toString(): String = base.toString()

    private companion object {
        const val CHECK_INTERVAL_MASK = 0xFFF
    }
}

/**
 * Searches [text] (a file or open buffer, BOM allowed) with [pattern] and keeps up to
 * [maxMatches] matches. With [timeoutNanos], a pattern that runs longer gives `timedOut`.
 */
internal fun scanText(
    text: String,
    pattern: Pattern,
    maxMatches: Int,
    timeoutNanos: Long?,
    isCancelled: () -> Boolean = { false },
): TextScanResult {
    val source: CharSequence = if (timeoutNanos == null) text else DeadlineCharSequence(text, System.nanoTime() + timeoutNanos, isCancelled)
    val matches = mutableListOf<SearchMatch>()
    var hasOverflow = false
    try {
        forEachLineMatch(source, pattern) { line, lineStart, lineEnd, matcher ->
            if (matches.size >= maxMatches) {
                hasOverflow = true
                false
            } else {
                matches += searchMatch(text, line, lineStart, lineEnd, matcher.start(), matcher.end())
                true
            }
        }
    } catch (_: RegexBudgetExceeded) {
        return TextScanResult(emptyList(), hasOverflow = false, hasTimedOut = true)
    }
    return TextScanResult(matches, hasOverflow, hasTimedOut = false)
}

/** Builds a [SearchMatch] from absolute offsets into [text]. */
internal fun searchMatch(
    text: CharSequence,
    line: Int,
    lineStart: Int,
    lineEnd: Int,
    matchStart: Int,
    matchEnd: Int,
): SearchMatch = SearchMatch(
    line = line,
    startColumn = matchStart - lineStart,
    endColumn = matchEnd - lineStart,
    matchedText = text.subSequence(matchStart, min(matchEnd, matchStart + SearchMatch.MAX_MATCHED_TEXT_CHARS)).toString(),
    preview = buildPreview(text, lineStart, lineEnd, matchStart, matchEnd),
)

internal const val PREVIEW_CHARS = 200
internal const val PREVIEW_CONTEXT_BEFORE = 40

/**
 * A window of about [PREVIEW_CHARS] characters around the match, with up to
 * [PREVIEW_CONTEXT_BEFORE] characters before it. Leading indentation is dropped, and the window
 * never splits a surrogate pair.
 */
internal fun buildPreview(
    text: CharSequence,
    lineStart: Int,
    lineEnd: Int,
    matchStart: Int,
    matchEnd: Int,
): SearchPreview {
    var contentStart = lineStart
    while (contentStart < matchStart && text[contentStart].isWhitespace()) contentStart++

    var start = max(contentStart, matchStart - PREVIEW_CONTEXT_BEFORE)
    var end = min(lineEnd, start + PREVIEW_CHARS)
    // Use the room left at the end of a short line for more context before the match.
    if (end - start < PREVIEW_CHARS) start = max(contentStart, end - PREVIEW_CHARS)
    if (start > lineStart && text[start].isLowSurrogate()) start--
    if (end > start && end < lineEnd && text[end - 1].isHighSurrogate()) end++

    val preview = text.subSequence(start, end).toString().replace('\r', ' ')
    return SearchPreview(
        text = preview,
        matchStart = (matchStart - start).coerceIn(0, preview.length),
        matchEnd = (min(matchEnd, end) - start).coerceIn(0, preview.length),
        isCutAtStart = start > contentStart,
        isCutAtEnd = end < lineEnd,
    )
}

/**
 * Converts UTF-8 byte offsets within [line] to UTF-16 offsets. Offsets are expected in
 * ascending order (ripgrep's submatches are), which keeps conversion linear per line.
 */
internal class Utf8ToUtf16(private val line: String) {
    private var bytes = 0
    private var chars = 0

    fun toUtf16(byteOffset: Int): Int {
        if (byteOffset < bytes) {
            bytes = 0
            chars = 0
        }
        while (bytes < byteOffset && chars < line.length) {
            val c = line[chars]
            if (c.isHighSurrogate() && chars + 1 < line.length && line[chars + 1].isLowSurrogate()) {
                bytes += 4
                chars += 2
            } else {
                bytes += when {
                    c.code < 0x80 -> 1
                    c.code < 0x800 -> 2
                    else -> 3
                }
                chars++
            }
        }
        return chars
    }
}
