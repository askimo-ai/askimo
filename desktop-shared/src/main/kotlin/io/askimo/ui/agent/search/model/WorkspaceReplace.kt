/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.model

import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult

internal enum class WorkspaceReplacePreviewStatus { NONE, PREPARING, READY, INVALID_PATTERN }

/** Why Replace All can't run now. */
internal enum class WorkspaceReplaceBlocker { BUSY, SEARCHING, NO_RESULTS, TRUNCATED, INVALID_PATTERN, PREPARING, NOTHING_SELECTED }

/** The result of the last Replace All or Undo Replace, shown as a notice. */
internal sealed interface WorkspaceReplaceNotice {
    val issues: Map<String, WorkspaceReplaceIssue>

    data class Replaced(val matches: Int, val files: Int, override val issues: Map<String, WorkspaceReplaceIssue>) : WorkspaceReplaceNotice

    data class Undone(val files: Int, override val issues: Map<String, WorkspaceReplaceIssue>) : WorkspaceReplaceNotice
}

/** The side-by-side diff of [result]'s file; [rows] is null while loading or when it can't be shown. */
internal data class WorkspaceReplaceDiff(
    val result: WorkspaceSearchFileResult,
    val rows: List<WorkspaceReplaceDiffRow>?,
    val isLoading: Boolean,
)

internal enum class WorkspaceReplaceProblem {
    /** The file's matches differ from the search results: it changed, or the regex engines disagree. */
    OUT_OF_DATE,

    /** The file changed after the replace preview read it. */
    CHANGED,

    /** The file changed after Replace, so Undo Replace leaves it alone. */
    CHANGED_SINCE_REPLACE,

    /** The open document has changes on disk that haven't been resolved. */
    EXTERNAL_CHANGES,

    /** The file can't be edited as text; the issue's detail says why. */
    UNREADABLE,

    /** Writing failed; the issue's detail says why. */
    WRITE_FAILED,
}

internal data class WorkspaceReplaceIssue(
    val problem: WorkspaceReplaceProblem,
    val detail: String? = null,
)
