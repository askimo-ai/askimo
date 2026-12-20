/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.domain

import io.askimo.core.agent.AntigravityAgent
import io.askimo.core.agent.ClaudeAgent
import io.askimo.core.agent.CodexAgent
import io.askimo.core.agent.CopilotAgent
import io.askimo.core.agent.ExternalAgent

/**
 * The closed set of supported external agents.
 *
 * [id] is persisted in preferences and run history, so existing values must remain stable.
 */
enum class AgentKind(
    val id: String,
    val shortName: String,
    private val factory: () -> ExternalAgent,
) {
    CLAUDE("claude", "CC", ::ClaudeAgent),
    ANTIGRAVITY("antigravity", "AG", ::AntigravityAgent),
    CODEX("codex", "CX", ::CodexAgent),
    COPILOT("copilot", "CP", ::CopilotAgent),
    ;

    fun create(): ExternalAgent = factory()
}
