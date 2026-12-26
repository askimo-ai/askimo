/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.domain

import kotlinx.serialization.Serializable

/**
 * A workspace file, a line range, or an inline Git patch attached to one agent turn.
 *
 * @property relativePath Path relative to the workspace root, always `/`-separated.
 * @property sizeBytes    File size when it was attached — display only.
 * @property startLine    First selected line (1-based), or null for the whole file.
 * @property endLine      Last selected line (1-based, inclusive), or null for the whole file.
 * @property selectedText Selected text, already clipped to the prompt limits.
 * @property isTruncated  Whether inline content was clipped.
 * @property patchContent Unified diff content for a generated patch attachment.
 */
@Serializable
data class AgentAttachment(
    val relativePath: String,
    val sizeBytes: Long = 0,
    val startLine: Int? = null,
    val endLine: Int? = null,
    val selectedText: String? = null,
    val isTruncated: Boolean = false,
    val patchContent: String? = null,
) {
    val fileName: String get() = relativePath.substringAfterLast('/')

    val isRange: Boolean get() = startLine != null && endLine != null

    val isPatch: Boolean get() = patchContent != null

    /** `12` for a single line, `12-30` for a range, or null for a whole file. */
    val rangeLabel: String?
        get() {
            val start = startLine ?: return null
            val end = endLine ?: return null
            return if (start == end) "$start" else "$start-$end"
        }

    /** File name with its line range, e.g. `Main.kt:12-30`. */
    val displayName: String get() = rangeLabel?.let { "$fileName:$it" } ?: fileName

    /** Relative path with its line range, e.g. `src/Main.kt:12-30`. */
    val displayPath: String get() = rangeLabel?.let { "$relativePath:$it" } ?: relativePath

    /** Identity used to de-duplicate attachments: the path plus the line range. */
    val key: String get() = if (isPatch) "patch:$relativePath" else displayPath

    companion object {
        fun patch(relativePath: String, content: String): AgentAttachment = AgentAttachment(
            relativePath = relativePath,
            sizeBytes = content.toByteArray(Charsets.UTF_8).size.toLong(),
            patchContent = content,
        )
    }
}
