/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

/**
 * A request from outside the Agent view (for example Discover) to open something in it.
 *
 * @property id increases with every request, so a repeated request is delivered again.
 * @property workspacePath folder to switch to first; null keeps the current workspace.
 * @property conversationId conversation to load into the chat panel.
 * @property isNewConversation start a new conversation instead.
 */
data class AgentOpenRequest(
    val id: Int,
    val workspacePath: String? = null,
    val conversationId: String? = null,
    val isNewConversation: Boolean = false,
)
