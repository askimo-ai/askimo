/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

/**
 * Describes a slash-command supported by an [ExternalAgent].
 *
 * Commands are inserted into the user's input (e.g. `/tools desc`) and forwarded to the
 * agent through its native non-interactive prompt mechanism.
 *
 * @property name        Command name including the leading slash, e.g. `/tools`.
 * @property description Short description shown in the command picker.
 * @property usage       Optional usage hint, e.g. `/tools [desc|nodesc]`.
 * @property subCommands Nested sub-commands, if any.
 */
data class AgentCommand(
    val name: String,
    val description: String,
    val usage: String = "",
    val subCommands: List<AgentCommand> = emptyList(),
) {
    /** Flat list of this command and all its sub-commands for search/display. */
    fun flatten(): List<AgentCommand> = listOf(this) + subCommands.flatMap { it.flatten() }
}
