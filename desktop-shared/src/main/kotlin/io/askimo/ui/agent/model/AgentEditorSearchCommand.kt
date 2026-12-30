/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

/** Opens the editor's find bar, with the replace row ([REPLACE]) or without it ([FIND]). */
internal enum class AgentEditorSearchRequest {
    FIND,
    REPLACE,
}

/** A Find or Replace from the menu bar for the active tab; [id] lets a repeated command through. */
internal data class AgentEditorSearchCommand(
    val id: Long,
    val request: AgentEditorSearchRequest,
)
