/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

/**
 * How much an external agent may do on its own during a turn. The behavior is the same for
 * every agent; [AgentPermissionGate] makes the actual allow / deny / ask decision.
 *
 * Declared from the safest to the most permissive mode — [resolveEffectiveMode] relies on it.
 */
enum class AgentMode {
    /** Answers questions; reads are allowed, every edit, command or other action is denied. */
    ASK,

    /** Researches and proposes a plan; same restrictions as [ASK]. */
    PLAN,

    /** Edits, commands and other actions need the user's approval. */
    AGENT,

    /** Runs without approval prompts unless a policy still requires one. */
    AUTOPILOT,
    ;

    /** `true` when the mode must never change files or run commands. */
    val isReadOnly: Boolean get() = this == ASK || this == PLAN

    companion object {
        fun fromName(value: String?): AgentMode? = entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Per-turn options passed to [ExternalAgent.run]. A single object, so new options (e.g. a model
 * choice) don't change the run signature again.
 *
 * @property mode Askimo mode the turn runs in; controls which actions need approval.
 * @property permissionGate Decides tool permissions and holds "approve for this session" rules.
 *   Callers should keep one gate per conversation.
 */
data class AgentRunOptions(
    val mode: AgentMode = AgentMode.AGENT,
    val permissionGate: AgentPermissionGate = AgentPermissionGate(),
)

/**
 * Returns [requested] when [supported], otherwise the nearest *safer* supported mode
 * (Autopilot → Agent → Plan → Ask). Never escalates; returns `null` when no safer mode exists.
 */
fun resolveEffectiveMode(requested: AgentMode, supported: Set<AgentMode>): AgentMode? = AgentMode.entries
    .filter { it.ordinal <= requested.ordinal }
    .lastOrNull { it in supported }

/**
 * Model-facing guidance for the read-only modes, appended to the system prompt. This only steers
 * the model so it doesn't waste turns on actions that will be denied; [AgentPermissionGate] and
 * each agent's launch flags do the enforcing.
 */
object AgentModeInstructions {

    private val ASK_TEXT = """
        Askimo mode: Ask. Answer the user's request. You may read and search files in the workspace,
        but do not create, edit, delete or move files, run shell commands, or take any other action
        with side effects — such tool calls will be denied.
    """.trimIndent().replace("\n", " ")

    private val PLAN_TEXT = """
        Askimo mode: Plan. Research the workspace read-only and present a concise, step-by-step
        implementation plan for the user's request. Do not create, edit, delete or move files or run
        shell commands — such tool calls will be denied. End your turn once the plan is presented;
        the user will ask you to implement it.
    """.trimIndent().replace("\n", " ")

    fun forMode(mode: AgentMode): String? = when (mode) {
        AgentMode.ASK -> ASK_TEXT
        AgentMode.PLAN -> PLAN_TEXT
        AgentMode.AGENT, AgentMode.AUTOPILOT -> null
    }

    /** Appends the instruction for [mode] (if any) to [systemPrompt]. */
    fun appendTo(systemPrompt: String, mode: AgentMode): String {
        val instruction = forMode(mode) ?: return systemPrompt
        return if (systemPrompt.isBlank()) instruction else "${systemPrompt.trimEnd()}\n\n$instruction"
    }
}
