/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BreakpointLineShiftTest {
    private fun shift(oldText: String, newText: String, vararg lines: Int): Set<Int> = shiftBreakpointLines(lines.toSet(), oldText, newText)

    @Test
    fun `an edit inside a line moves nothing`() {
        assertEquals(setOf(1, 2), shift("ab\ncd", "aXb\ncd", 1, 2))
        assertEquals(setOf(2), shift("ab\ncd", "ab\nc", 2))
        assertEquals(setOf(1, 2), shift("ab\ncd", "ab\ncd", 1, 2))
    }

    @Test
    fun `lines added above move a breakpoint down`() {
        assertEquals(setOf(2, 3, 4), shift("a\nb\nc", "x\na\nb\nc", 1, 2, 3))
        assertEquals(setOf(4, 5), shift("a\nb\nc", "a\nx\ny\nb\nc", 2, 3))
    }

    @Test
    fun `a line break typed at the start of a line pushes that line's breakpoint down`() {
        assertEquals(setOf(1, 3, 4), shift("a\nb\nc", "a\n\nb\nc", 1, 2, 3))
    }

    @Test
    fun `a line break typed at the end of a line leaves that line's breakpoint`() {
        assertEquals(setOf(2, 4), shift("a\nb\nc", "a\nb\n\nc", 2, 3))
    }

    @Test
    fun `a line break typed inside a line leaves its breakpoint on the first half`() {
        assertEquals(setOf(2, 4), shift("a\nbb\nc", "a\nb\nb\nc", 2, 3))
    }

    @Test
    fun `deleting a whole line drops its breakpoint and moves the lines below up`() {
        assertEquals(setOf(1, 2), shift("a\nb\nc", "b\nc", 1, 2, 3))
        assertEquals(setOf(1, 2, 3), shift("a\nb\nc\nd", "a\nc\nd", 1, 3, 4))
        assertEquals(setOf(1), shift("a\nb\nc\nd", "a\nc\nd", 1, 2))
    }

    @Test
    fun `joining two lines keeps one breakpoint on the joined line`() {
        assertEquals(setOf(1, 2), shift("ab\ncd\nef", "abcd\nef", 1, 2, 3))
    }

    @Test
    fun `cutting across lines drops the lines that were cut and keeps the start of the first`() {
        assertEquals(setOf(1, 2), shift("ab\ncd\nef\ngh", "af\ngh", 1, 2, 3, 4))
    }

    @Test
    fun `pasting lines at the start of a line moves it down by the lines pasted`() {
        assertEquals(setOf(4), shift("a\nb\nc", "a\nx\ny\nb\nc", 2))
        assertEquals(setOf(1, 5), shift("a\nb", "a\nx\ny\nz\nb", 1, 2))
    }

    @Test
    fun `replacing a whole text drops the breakpoints`() {
        assertEquals(emptySet<Int>(), shift("a\nb", "c\nd", 1, 2))
    }

    @Test
    fun `removing a line of equal text drops the last of the equal lines' breakpoints`() {
        assertEquals(setOf(1, 2), shift("a\na\na", "a\na", 1, 2, 3))
    }

    @Test
    fun `no breakpoints is returned as it is`() {
        assertEquals(emptySet<Int>(), shift("a", "b"))
    }

    @Test
    fun `an undo that restores the text restores the lines`() {
        val before = "a\nb\nc"
        val after = "x\na\nb\nc"
        val moved = shift(before, after, 2)
        assertEquals(setOf(3), moved)
        assertEquals(setOf(2), shiftBreakpointLines(moved, after, before))
    }
}
