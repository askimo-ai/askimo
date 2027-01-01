/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AgentRunInputTextTest {

    @Test
    fun `a new line goes in at the cursor and the cursor moves past it`() {
        val value = TextFieldValue("abcd", selection = TextRange(2))

        assertEquals(TextFieldValue("ab\ncd", selection = TextRange(3)), insertNewLineAtCursor(value))
    }

    @Test
    fun `a new line with text selected goes before the selection and keeps the text`() {
        val value = TextFieldValue("abcd", selection = TextRange(1, 3))

        assertEquals(TextFieldValue("a\nbcd", selection = TextRange(2)), insertNewLineAtCursor(value))
    }

    @Test
    fun `dictation follows the typed text after a space and replaces a blank draft`() {
        assertEquals("fix the bug", appendVoiceTranscript("fix", "the bug"))
        assertEquals("the bug", appendVoiceTranscript("  ", "the bug"))
    }

    @Test
    fun `a dictated draft puts the cursor at the end`() {
        assertEquals(TextFieldValue("hello", selection = TextRange(5)), draftWithCursorAtEnd("hello"))
    }
}
