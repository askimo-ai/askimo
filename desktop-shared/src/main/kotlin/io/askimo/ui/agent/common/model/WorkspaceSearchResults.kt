/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import io.askimo.core.search.workspace.SearchMatch

/** One file's matches. [path] is absolute and normalized, like editor tab paths. */
internal data class WorkspaceSearchFileResult(
    val path: String,
    val relativePath: String,
    val matches: List<SearchMatch>,
    val isFromOpenBuffer: Boolean,
)

internal enum class SearchNoticeKind { INFO, WARNING, ERROR }
