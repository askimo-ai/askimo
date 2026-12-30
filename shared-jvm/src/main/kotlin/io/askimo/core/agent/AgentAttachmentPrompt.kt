/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentAttachment

/**
 * Builds the prompt text sent to an agent with file, selection, and patch attachments.
 *
 * The attachment block is appended *after* the user's text so a leading slash command
 * (`/skill ...`) is still the first thing the agent runtime sees.
 */
object AgentAttachmentPrompt {
    const val HEADER = "Attached files (workspace-relative paths, read them as needed):"
    const val SELECTIONS_HEADER = "Selected code:"
    const val TRUNCATED_NOTE = "(selection truncated; read the file for the rest)"
    const val PATCHES_HEADER = "Git changes (current worktree compared with HEAD):"
    const val PATCH_TRUNCATED_NOTE = "(patch truncated to fit prompt limits)"

    /** Most lines of one selection sent inline. */
    const val MAX_SELECTION_LINES = 200

    /** Most characters of one selection sent inline. */
    const val MAX_SELECTION_CHARS = 20_000

    /** Most characters of one Git patch sent inline. */
    const val MAX_PATCH_CHARS = 20_000

    fun compose(userText: String, attachments: List<AgentAttachment>): String {
        if (attachments.isEmpty()) return userText
        val files = attachments.filterNot { it.isPatch }
        val selections = files.filter { it.isRange && it.selectedText != null }
        val patches = attachments.filter { it.isPatch }
        return buildString {
            append(userText.trimEnd())
            if (files.isNotEmpty()) {
                append("\n\n")
                append(HEADER)
                files.forEach { attachment ->
                    append("\n- `").append(attachment.relativePath).append('`')
                    attachment.rangeLabel?.let { append(" (lines ").append(it).append(')') }
                }
            }
            if (selections.isNotEmpty()) {
                append("\n\n")
                append(SELECTIONS_HEADER)
                selections.forEach { appendSelection(it) }
            }
            val (labelled, unlabelled) = patches.partition { it.patchLabel != null }
            if (unlabelled.isNotEmpty()) {
                append("\n\n")
                append(PATCHES_HEADER)
                unlabelled.forEach { appendPatch(it) }
            }
            labelled.forEach { attachment ->
                append("\n\n").append(labelledPatchHeader(attachment.patchLabel.orEmpty()))
                appendPatchBody(attachment)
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

    /** Clips a patch to [MAX_PATCH_CHARS] so generated diffs cannot overwhelm a prompt. */
    fun clipPatch(text: String): Pair<String, Boolean> = text.take(MAX_PATCH_CHARS) to (text.length > MAX_PATCH_CHARS)

    private fun StringBuilder.appendSelection(attachment: AgentAttachment) {
        val text = attachment.selectedText.orEmpty().trimEnd('\n')
        val fence = "`".repeat(maxOf(3, longestBacktickRun(text) + 1))
        append("\n\n`").append(attachment.relativePath).append("` lines ").append(attachment.rangeLabel).append(':')
        append('\n').append(fence).append(languageOf(attachment.fileName))
        append('\n').append(text)
        append('\n').append(fence)
        if (attachment.isTruncated) append('\n').append(TRUNCATED_NOTE)
    }

    /** The heading of a patch with a label, which gets its own section instead of going under [PATCHES_HEADER]. */
    fun labelledPatchHeader(label: String): String = "Git changes ($label):"

    private fun StringBuilder.appendPatch(attachment: AgentAttachment) {
        append("\n\n`").append(attachment.relativePath).append("` diff:")
        appendPatchBody(attachment)
    }

    private fun StringBuilder.appendPatchBody(attachment: AgentAttachment) {
        val (text, clipped) = clipPatch(attachment.patchContent.orEmpty().trimEnd('\n'))
        val fence = "`".repeat(maxOf(3, longestBacktickRun(text) + 1))
        append('\n').append(fence).append("diff")
        append('\n').append(text)
        append('\n').append(fence)
        if (attachment.isTruncated || clipped) append('\n').append(PATCH_TRUNCATED_NOTE)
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
