/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

/** Origin of an entry offered by an agent's slash picker. */
enum class AgentSlashSource {
    ASKIMO,
    AGENT_PROJECT,
    AGENT_PERSONAL,
    AGENT_PLUGIN,
    AGENT_BUILTIN,
    COMMAND,
}

/**
 * An agent skill or command that can be shown in the slash picker.
 *
 * [name] omits the leading `/`; [location] is an optional local path supplied by the agent.
 * The UI treats [isInvocable] as advisory only; agents must validate invocations themselves.
 */
data class AgentSlashEntry(
    val name: String,
    val description: String = "",
    val inputHint: String = "",
    val source: AgentSlashSource,
    val isInvocable: Boolean,
    val location: String? = null,
)

/** Stable comparison key used to match CLI slash names to Askimo skill names. */
fun normalizeAgentSlashName(name: String): String = name
    .removePrefix("/")
    .trim()
    .replace(Regex("\\s+"), "-")
    .lowercase()

internal fun AgentCommand.toSlashEntry(): AgentSlashEntry = AgentSlashEntry(
    name = name.removePrefix("/"),
    description = description,
    inputHint = usage,
    source = AgentSlashSource.COMMAND,
    isInvocable = true,
)
