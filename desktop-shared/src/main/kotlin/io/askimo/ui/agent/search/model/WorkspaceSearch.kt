/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.model

internal enum class WorkspaceSearchStatus { IDLE, SEARCHING, COMPLETED, STOPPED, FAILED }

/** The Search panel's inputs, kept per workspace for the app session. */
internal data class WorkspaceSearchForm(
    val isVisible: Boolean = false,
    val query: String = "",
    val isCaseSensitive: Boolean = false,
    val isWholeWord: Boolean = false,
    val isRegex: Boolean = false,
    val includeText: String = "",
    val excludeText: String = "",
    val isDetailsVisible: Boolean = false,
    val scopePath: String? = null,
    val isReplaceMode: Boolean = false,
    val replacement: String = "",
)
