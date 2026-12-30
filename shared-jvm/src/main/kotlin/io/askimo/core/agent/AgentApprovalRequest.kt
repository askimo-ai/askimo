/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import java.util.concurrent.atomic.AtomicBoolean

/** Semantic role of an action offered for an agent permission request. */
enum class AgentApprovalEffect {
    ALLOW,

    /** Allow, and allow matching requests for the rest of the conversation. */
    ALLOW_SESSION,
    DENY,
    OTHER,
}

/**
 * An action offered by an agent for a pending permission request.
 *
 * [id] is scoped to the request and is opaque to the UI. The adapter maps it to the
 * provider's native choice when [AgentApprovalRequest.resolve] is called.
 */
data class AgentApprovalAction(
    val id: String,
    val labelKey: String,
    val effect: AgentApprovalEffect,
)

/**
 * A provider-neutral permission request from an external agent.
 *
 * The request is intentionally independent of chat DTOs and provider protocols. Adapters
 * translate their native permission choices into [actions] and resolve the selected action
 * back to their own runtime. A request can be resolved at most once.
 */
class AgentApprovalRequest(
    val requestId: String,
    val agentName: String,
    val toolName: String,
    val detail: String?,
    actions: List<AgentApprovalAction>,
    private val onResolve: (String) -> Unit,
) {
    val actions: List<AgentApprovalAction> = actions.toList()

    private val resolved = AtomicBoolean(false)

    init {
        require(requestId.isNotBlank()) { "Approval request ID must not be blank" }
        require(this.actions.isNotEmpty()) { "Approval request must offer at least one action" }
        require(this.actions.all { it.id.isNotBlank() && it.labelKey.isNotBlank() }) {
            "Approval actions must have non-blank IDs and label keys"
        }
        require(this.actions.map { it.id }.distinct().size == this.actions.size) {
            "Approval action IDs must be unique within a request"
        }
        require(this.actions.any { it.effect == AgentApprovalEffect.DENY }) {
            "Approval request must offer a deny action"
        }
    }

    /**
     * Resolves this request using one of its advertised action IDs.
     *
     * @return `true` only when this call selected a valid action and won the one-shot resolution.
     */
    fun resolve(actionId: String): Boolean {
        if (actions.none { it.id == actionId }) return false
        if (!resolved.compareAndSet(false, true)) return false
        onResolve(actionId)
        return true
    }

    val isResolved: Boolean
        get() = resolved.get()
}
