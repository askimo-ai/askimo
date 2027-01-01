/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** Inserts a line break at the start of the selection, keeping any selected text. */
internal fun insertNewLineAtCursor(value: TextFieldValue): TextFieldValue {
    val cursor = value.selection.start
    val text = value.text.substring(0, cursor) + "\n" + value.text.substring(cursor)
    return TextFieldValue(text = text, selection = TextRange(cursor + 1))
}

/** Dictated text goes after what was typed before recording started. */
internal fun appendVoiceTranscript(base: String, transcript: String): String = if (base.isBlank()) transcript else "$base $transcript"

internal fun draftWithCursorAtEnd(text: String): TextFieldValue = TextFieldValue(text = text, selection = TextRange(text.length))
