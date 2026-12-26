/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceSearchTextTest {

    private fun scan(text: String, query: String, mode: SearchMode = SearchMode.LITERAL, caseSensitive: Boolean = false, wholeWord: Boolean = false) = scanText(text, WorkspaceSearchPatterns.compile(query, mode, caseSensitive, wholeWord), maxMatches = 1_000, timeoutNanos = null)

    @Test
    fun `lines split on newline only and exclude the carriage return before it`() {
        val result = scan("foo\r\nbar foo\r\nx\rfoo\n", "foo\$", SearchMode.REGEX)

        assertEquals(listOf(1 to 0, 2 to 4, 3 to 2), result.matches.map { it.line to it.startColumn })
        assertEquals("x foo", result.matches[2].preview.text, "a lone \\r stays in the line and shows as a space")
    }

    @Test
    fun `columns on line 1 exclude a leading BOM`() {
        val text = "\uFEFFhello\nhello"
        val result = scan(text, "hello")

        assertEquals(listOf(1 to 0, 2 to 0), result.matches.map { it.line to it.startColumn })
        assertEquals(1, WorkspaceSearchOffsets.bomShift(text, line = 1))
        assertEquals(0, WorkspaceSearchOffsets.bomShift(text, line = 2))
    }

    @Test
    fun `zero-length matches are skipped`() {
        assertTrue(scan("abc", "x*", SearchMode.REGEX).matches.isEmpty())
    }

    @Test
    fun `case folding and word boundaries are Unicode-aware`() {
        assertEquals(1, scan("une école", "ÉCOLE").matches.size)
        assertTrue(scan("une école", "ÉCOLE", caseSensitive = true).matches.isEmpty())
        assertTrue(scan("café", "caf", wholeWord = true).matches.isEmpty())
        assertEquals(listOf(0), scan("foo foobar", "foo", wholeWord = true).matches.map { it.startColumn })
        assertEquals(1, scan("a.b(c)", "b(c", wholeWord = false).matches.size, "literal mode quotes regex syntax")
    }

    @Test
    fun `per-file limit reports overflow`() {
        val result = scanText("a a a a", WorkspaceSearchPatterns.compile("a", SearchMode.LITERAL, false, false), maxMatches = 3, timeoutNanos = null)

        assertEquals(3, result.matches.size)
        assertTrue(result.hasOverflow)
    }

    @Test
    fun `a catastrophic regex stops at the time budget`() {
        // Polynomial backtracking that JDK 21's loop optimizations do not prevent.
        val pattern = WorkspaceSearchPatterns.compile("(?:.*a){12}b", SearchMode.REGEX, true, false)
        val result = scanText("a".repeat(60), pattern, maxMatches = 10, timeoutNanos = 50_000_000)

        assertTrue(result.hasTimedOut)
        assertTrue(result.matches.isEmpty())
    }

    @Test
    fun `previews are bounded around the match and never split surrogate pairs`() {
        val line = "    " + "x".repeat(5_000) + "needle" + "y".repeat(5_000)
        val match = scan(line, "needle").matches.single()

        with(match.preview) {
            assertTrue(text.length <= PREVIEW_CHARS)
            assertEquals("needle", text.substring(matchStart, matchEnd))
            assertEquals(PREVIEW_CONTEXT_BEFORE, matchStart)
            assertTrue(isCutAtStart)
            assertTrue(isCutAtEnd)
        }

        val indented = scan("        val x = 1", "val").matches.single().preview
        assertEquals("val x = 1", indented.text)
        assertFalse(indented.isCutAtStart)

        val emoji = scan("😀".repeat(150) + "x" + "needle" + "z".repeat(300), "needle").matches.single().preview
        assertTrue(emoji.isCutAtStart)
        assertTrue(emoji.text.first().isHighSurrogate(), "the window moved back to keep the pair whole")
        assertEquals("needle", emoji.text.substring(emoji.matchStart, emoji.matchEnd))
    }

    @Test
    fun `long matches keep a bounded matched text`() {
        val match = scan("a".repeat(5_000), "a+", SearchMode.REGEX).matches.single()

        assertEquals(5_000, match.length)
        assertEquals(SearchMatch.MAX_MATCHED_TEXT_CHARS, match.matchedText.length)
    }

    @Test
    fun `multiline queries are detected`() {
        assertTrue(WorkspaceSearchPatterns.isMultiline("a\\nb", SearchMode.REGEX))
        assertTrue(WorkspaceSearchPatterns.isMultiline("a\nb", SearchMode.LITERAL))
        assertFalse(WorkspaceSearchPatterns.isMultiline("a\\\\nb", SearchMode.REGEX), "an escaped backslash followed by n")
        assertFalse(WorkspaceSearchPatterns.isMultiline("a\\nb", SearchMode.LITERAL))
    }

    @Test
    fun `regex replacements expand groups and dollar escapes`() {
        fun render(replacement: String, text: String = "key=value", regex: String = "(\\w+)=(\\w+)?"): String {
            val matcher = WorkspaceSearchPatterns.compile(regex, SearchMode.REGEX, true, false).matcher(text)
            check(matcher.find())
            return WorkspaceReplacement.render(matcher, replacement, SearchMode.REGEX)
        }

        assertEquals("value:key", render("$2:$1"))
        assertEquals("$1 costs $", render("$$1 costs $"))
        assertEquals("$9", render("$9"), "a group that does not exist stays literal")
        assertEquals("key2", render("$12"), "the longest valid group number wins")
        assertEquals("[]", render("[$2]", text = "key="), "a group that did not match inserts nothing")
        assertEquals("a\\b", render("a\\b"), "backslashes are literal")

        val literal = WorkspaceSearchPatterns.compile("x", SearchMode.LITERAL, true, false).matcher("x").apply { find() }
        assertEquals("$1", WorkspaceReplacement.render(literal, "$1", SearchMode.LITERAL))
    }

    @Test
    fun `replace edits change only the matches in raw text with mixed line endings`() {
        val text = "\uFEFFfoo\r\nfoo bar\nbaz\rfoo\n"
        val pattern = WorkspaceSearchPatterns.compile("foo", SearchMode.LITERAL, true, false)
        val edits = WorkspaceReplaceEdits.plan(text, pattern, "quux", SearchMode.LITERAL)

        assertEquals(listOf(Triple(1, 0, 3), Triple(2, 0, 3), Triple(3, 4, 7)), edits.map { Triple(it.line, it.startColumn, it.endColumn) })
        assertEquals("\uFEFFquux\r\nquux bar\nbaz\rquux\n", WorkspaceReplaceEdits.apply(text, edits.map { it.edit }))
    }

    @Test
    fun `inverted edits restore the original text`() {
        val text = "one two three two"
        val edits = listOf(TextEdit(14, 17, "2"), TextEdit(4, 7, "zwei!"), TextEdit(0, 0, ">"))
        val replaced = WorkspaceReplaceEdits.apply(text, edits)
        assertEquals(">one zwei! three 2", replaced)
        assertEquals(text, WorkspaceReplaceEdits.apply(replaced, WorkspaceReplaceEdits.invert(text, edits)))
    }

    @Test
    fun `overlapping edits are rejected`() {
        assertThrows<IllegalArgumentException> {
            WorkspaceReplaceEdits.apply("abcdef", listOf(TextEdit(0, 3, "x"), TextEdit(2, 4, "y")))
        }
    }

    @Test
    fun `brace alternatives in globs are expanded`() {
        assertEquals(listOf("*.kt", "*.kts"), WorkspaceGlobs.expandBraces("*.{kt,kts}"))
        assertEquals(listOf("a/x.md", "a/y.md", "b.md"), WorkspaceGlobs.expandBraces("{a/{x,y},b}.md"))
        assertEquals(listOf("\\{a,b}"), WorkspaceGlobs.expandBraces("\\{a,b}"))
        assertEquals(listOf("{a}"), WorkspaceGlobs.expandBraces("{a}"))
    }
}
