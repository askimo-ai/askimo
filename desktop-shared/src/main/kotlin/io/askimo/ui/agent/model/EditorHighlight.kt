/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import io.askimo.core.language.CodeLanguage
import io.askimo.ui.common.ui.CodeHighlighter
import java.nio.charset.StandardCharsets

internal fun highlightEditorText(
    code: String,
    language: CodeLanguage?,
    theme: CodeHighlighter.Theme,
    codeFontFamily: FontFamily,
    maxBytes: Long,
): AnnotatedString? = if (code.toByteArray(StandardCharsets.UTF_8).size > maxBytes) {
    null
} else {
    CodeHighlighter.highlight(code, language, theme, codeFontFamily)
}

/**
 * Moves the span styles of [previous] onto [text], assuming a single contiguous edit between the
 * two strings. Spans before the edit keep their offsets, spans after it are shifted, a span ending
 * at the edit absorbs the inserted text, and spans entirely inside replaced text are dropped.
 */
internal fun reanchorEditorHighlight(previous: AnnotatedString, text: String): AnnotatedString {
    val oldText = previous.text
    if (oldText == text) return previous
    val commonLength = minOf(oldText.length, text.length)
    var prefix = 0
    while (prefix < commonLength && oldText[prefix] == text[prefix]) prefix++
    var suffix = 0
    while (
        suffix < commonLength - prefix &&
        oldText[oldText.length - 1 - suffix] == text[text.length - 1 - suffix]
    ) {
        suffix++
    }
    val delta = text.length - oldText.length
    val newChangeEnd = text.length - suffix
    fun mapOffset(offset: Int): Int = if (offset < prefix) offset else maxOf(offset + delta, newChangeEnd)

    return buildAnnotatedString {
        append(text)
        previous.spanStyles.forEach { range ->
            val start = mapOffset(range.start)
            val end = mapOffset(range.end)
            if (start < end) addStyle(range.item, start, end)
        }
    }
}
