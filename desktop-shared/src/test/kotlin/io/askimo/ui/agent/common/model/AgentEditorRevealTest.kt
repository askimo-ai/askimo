/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import androidx.compose.ui.text.TextRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AgentEditorRevealTest {

    @Test
    fun `selects the match on its line`() {
        val text = "first\n  val needle = 1\n"

        assertEquals(TextRange(12, 18), agentEditorRevealRange(text, line = 2, startColumn = 6, endColumn = 12, matchedText = "needle"))
    }

    @Test
    fun `line one columns skip a leading BOM`() {
        val text = "\uFEFFneedle\nneedle"

        assertEquals(TextRange(1, 7), agentEditorRevealRange(text, line = 1, startColumn = 0, endColumn = 6, matchedText = "needle"))
        assertEquals(TextRange(8, 14), agentEditorRevealRange(text, line = 2, startColumn = 0, endColumn = 6, matchedText = "needle"))
    }

    @Test
    fun `returns null when the text at the range changed`() {
        assertNull(agentEditorRevealRange("val other = 1", line = 1, startColumn = 4, endColumn = 10, matchedText = "needle"))
    }

    @Test
    fun `returns null when the range is outside the line or the document`() {
        val text = "short\nnext"

        assertNull(agentEditorRevealRange(text, line = 1, startColumn = 3, endColumn = 9, matchedText = "rt"))
        assertNull(agentEditorRevealRange(text, line = 3, startColumn = 0, endColumn = 1, matchedText = "x"))
        assertNull(agentEditorRevealRange(text, line = 0, startColumn = 0, endColumn = 1, matchedText = "s"))
    }

    @Test
    fun `reveals a requested line at its start`() {
        val text = "\uFEFFfirst\nsecond\n"

        assertEquals(TextRange(1, 1), agentEditorRevealRange(text, line = 1, startColumn = 0, endColumn = 0, matchedText = ""))
        assertEquals(TextRange(7, 7), agentEditorRevealRange(text, line = 2, startColumn = 0, endColumn = 0, matchedText = ""))
        assertEquals(TextRange(text.length, text.length), agentEditorRevealRange(text, line = 3, startColumn = 0, endColumn = 0, matchedText = ""))
    }

    @Test
    fun `does not reveal requested lines outside the document`() {
        val text = "first\nsecond"

        assertNull(agentEditorRevealRange(text, line = 0, startColumn = 0, endColumn = 0, matchedText = ""))
        assertNull(agentEditorRevealRange(text, line = 3, startColumn = 0, endColumn = 0, matchedText = ""))
    }

    @Test
    fun `a truncated matched text is checked as a prefix of the full range`() {
        val text = "a" + "x".repeat(1_500) + "b"

        assertEquals(
            TextRange(1, 1_501),
            agentEditorRevealRange(text, line = 1, startColumn = 1, endColumn = 1_501, matchedText = "x".repeat(1_000)),
        )
    }

    @Test
    fun `selects whole lines backwards so the caret is on the first line`() {
        val text = "one\r\ntwo\r\nthree\r\nfour"

        assertEquals(TextRange(15, 5), agentEditorLineRange(text, startLine = 2, endLine = 3))
        assertEquals(TextRange(text.length, 10), agentEditorLineRange(text, startLine = 3, endLine = 90))
        assertNull(agentEditorLineRange(text, startLine = 5, endLine = 9))
    }
}
