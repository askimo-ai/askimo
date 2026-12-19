/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.domain

import kotlinx.serialization.Serializable

/**
 * A workspace file, or a line range of one, attached to one agent turn. Whole files are delivered
 * by reference: the agent runs inside the workspace, so it reads [relativePath] itself. A line range
 * also carries the [selectedText] the user saw, so the agent gets the exact excerpt inline.
 *
 * @param relativePath Path relative to the workspace root, always `/`-separated.
 * @param sizeBytes    File size when it was attached — display only.
 * @param startLine    First selected line (1-based), or null for the whole file.
 * @param endLine      Last selected line (1-based, inclusive), or null for the whole file.
 * @param selectedText Selected text, already clipped to the prompt limits.
 * @param isTruncated  Whether [selectedText] was clipped.
 */
@Serializable
data class AgentAttachment(
    val relativePath: String,
    val sizeBytes: Long = 0,
    val startLine: Int? = null,
    val endLine: Int? = null,
    val selectedText: String? = null,
    val isTruncated: Boolean = false,
) {
    val fileName: String get() = relativePath.substringAfterLast('/')

    val isRange: Boolean get() = startLine != null && endLine != null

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
    val key: String get() = displayPath
}
