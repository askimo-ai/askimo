/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentAttachment

/**
 * Builds the prompt text sent to an agent for a turn that has attached files.
 *
 * The attachment block is appended *after* the user's text so a leading slash command
 * (`/skill ...`) is still the first thing the agent runtime sees.
 */
object AgentAttachmentPrompt {
    const val HEADER = "Attached files (workspace-relative paths, read them as needed):"
    const val SELECTIONS_HEADER = "Selected code:"
    const val TRUNCATED_NOTE = "(selection truncated; read the file for the rest)"

    /** Most lines of one selection sent inline. */
    const val MAX_SELECTION_LINES = 200

    /** Most characters of one selection sent inline. */
    const val MAX_SELECTION_CHARS = 20_000

    fun compose(userText: String, attachments: List<AgentAttachment>): String {
        if (attachments.isEmpty()) return userText
        val selections = attachments.filter { it.isRange && it.selectedText != null }
        return buildString {
            append(userText.trimEnd())
            append("\n\n")
            append(HEADER)
            attachments.forEach { attachment ->
                append("\n- `").append(attachment.relativePath).append('`')
                attachment.rangeLabel?.let { append(" (lines ").append(it).append(')') }
            }
            if (selections.isNotEmpty()) {
                append("\n\n")
                append(SELECTIONS_HEADER)
                selections.forEach { appendSelection(it) }
            }
        }
    }

    /** Clips [text] to [MAX_SELECTION_LINES] and [MAX_SELECTION_CHARS]; returns the text and whether it was clipped. */
    fun clipSelection(text: String): Pair<String, Boolean> {
        var clipped = text
        val lines = clipped.split('\n')
        if (lines.size > MAX_SELECTION_LINES) clipped = lines.take(MAX_SELECTION_LINES).joinToString("\n")
        if (clipped.length > MAX_SELECTION_CHARS) clipped = clipped.take(MAX_SELECTION_CHARS)
        return clipped to (clipped.length != text.length)
    }

    private fun StringBuilder.appendSelection(attachment: AgentAttachment) {
        val text = attachment.selectedText.orEmpty().trimEnd('\n')
        val fence = "`".repeat(maxOf(3, longestBacktickRun(text) + 1))
        append("\n\n`").append(attachment.relativePath).append("` lines ").append(attachment.rangeLabel).append(':')
        append('\n').append(fence).append(languageOf(attachment.fileName))
        append('\n').append(text)
        append('\n').append(fence)
        if (attachment.isTruncated) append('\n').append(TRUNCATED_NOTE)
    }

    private fun longestBacktickRun(text: String): Int {
        var longest = 0
        var current = 0
        text.forEach { char ->
            current = if (char == '`') current + 1 else 0
            if (current > longest) longest = current
        }
        return longest
    }

    private fun languageOf(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()
}
