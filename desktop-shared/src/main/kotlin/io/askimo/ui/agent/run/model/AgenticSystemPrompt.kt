/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.domain.SkillDefinition

/**
 * Builds the system prompt for one agentic run.
 *
 * When [agentHasNativeSkillDiscovery] is `true`, skills are materialized directly into
 * this agent's own skill folder (see [io.askimo.core.agent.ExternalAgent.materializeSkill])
 * and its native discovery mechanism already surfaces them alongside its own pre-installed
 * skills — duplicating a catalog or full content here would only inflate every single
 * prompt for information the agent can already see and load on demand itself.
 */
internal fun buildAgenticSystemPrompt(skills: List<SkillDefinition>, agentHasNativeSkillDiscovery: Boolean): String = buildString {
    when {
        agentHasNativeSkillDiscovery ->
            appendLine("You are an autonomous assistant. Use any of your available skills that match the user's goal.")

        skills.isEmpty() ->
            appendLine("You are an autonomous assistant. Accomplish the user's goal using your best judgment.")

        else -> appendSkillCatalog(skills)
    }
}

private fun StringBuilder.appendSkillCatalog(skills: List<SkillDefinition>) {
    appendLine("You are an autonomous assistant with access to the following specialized skill sets.")
    appendLine("Review the user's goal and autonomously select and apply the most relevant skill(s) to accomplish it.")
    appendLine("You may combine multiple skills when the goal spans several areas.")
    appendLine()
    appendLine("## Available Skills")
    appendLine()
    skills.forEach { skill ->
        append("### ")
        appendLine(skill.name)
        if (skill.description.isNotBlank()) {
            append("> ")
            appendLine(skill.description)
            appendLine()
        }
        appendLine(skill.content.trim())
        appendLine()
        appendLine("---")
        appendLine()
    }
}
