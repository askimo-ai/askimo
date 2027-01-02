/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import java.util.concurrent.atomic.AtomicBoolean

/** Cancellation state shared by one agent run and its UI/caller. */
class AgentRunCancellation {
    private val cancelled = AtomicBoolean(false)

    val isCancelled: Boolean get() = cancelled.get()

    fun cancel() {
        cancelled.set(true)
    }
}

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
 * @property cancellation Per-turn cancellation state shared with the agent implementation.
 */
data class AgentRunOptions(
    val mode: AgentMode = AgentMode.AGENT,
    val permissionGate: AgentPermissionGate = AgentPermissionGate(),
    val cancellation: AgentRunCancellation = AgentRunCancellation(),
)

/**
 * Returns [requested] when [supported], otherwise the nearest *safer* supported mode
 * (Autopilot → Agent → Plan → Ask). Never escalates; returns `null` when no safer mode exists.
 */
fun resolveEffectiveMode(requested: AgentMode, supported: Set<AgentMode>): AgentMode? = AgentMode.entries
    .filter { it.ordinal <= requested.ordinal }
    .lastOrNull { it in supported }

/**
 * Model-facing guidance for each mode, appended to the system prompt. This only steers the model
 * (answer style, and not wasting turns on actions that will be denied); [AgentPermissionGate] and
 * each agent's launch flags do the enforcing.
 */
object AgentModeInstructions {

    private val ASK_TEXT = """
        Askimo mode: Ask. Answer the user's request. You may read and search files in the workspace,
        but do not create, edit, delete or move files, run shell commands, or take any other action
        with side effects — such tool calls will be denied. Read the relevant code before answering,
        and prefer a complete answer over a brief one. When the user asks how to implement or change
        something, give: the approach and why it fits the existing code; each change with its file and
        line, with code for the non-trivial parts; edge cases and existing limits in the code that
        affect the change; other places that must change too (translations, tests, docs, callers) and
        anything that becomes unnecessary (imports, modifiers, helpers); and what you did not verify.
    """.trimIndent().replace("\n", " ")

    private val PLAN_TEXT = """
        Askimo mode: Plan. Research the workspace read-only and present an implementation plan for the
        user's request that someone could follow without redoing your research. Do not create, edit,
        delete or move files or run shell commands — such tool calls will be denied. Read the relevant
        code first and base every step on it, citing files and lines. The plan covers: the approach and
        why it fits the existing code, and any alternative you rejected; numbered steps, each naming the
        files, functions and signatures to add or change, with code for the non-trivial parts; edge
        cases and existing limits in the code that affect the change; other places that must change too
        (callers, translations, settings, docs); the tests to add and their cases; how to verify (the
        project's build, test and lint commands); and open questions or assumptions. Keep each step
        short. End your turn once the plan is presented; the user will ask you to implement it.
    """.trimIndent().replace("\n", " ")

    /** How Agent and Autopilot implement a change and report it. */
    private val IMPLEMENTATION_TEXT = """
        If a plan was agreed earlier in this conversation, follow it and say where you deviate. Before
        editing, read the code you change and its callers, and follow the project's existing patterns.
        Make the change complete: update every caller, translation, setting and doc it affects, and add
        focused tests for the new behavior. Then run the project's build, tests and linters for the code
        you touched, and fix failures your change caused. Do not change unrelated code. When done, list
        the files you changed and what each change does, say how you verified it (the commands and their
        results, or not verified), and name anything left for follow-up.
    """.trimIndent().replace("\n", " ")

    private val AGENT_TEXT = "Askimo mode: Agent. Make the changes the user asks for. $IMPLEMENTATION_TEXT"

    private val AUTOPILOT_TEXT = """
        Askimo mode: Autopilot. Make the changes the user asks for without stopping for confirmation;
        when something is unclear, choose a reasonable option and state the assumption. Do not take
        irreversible actions or actions outside the workspace (e.g. git push, deleting files outside
        the workspace, publishing) unless the user asked for them.
    """.trimIndent().replace("\n", " ") + " " + IMPLEMENTATION_TEXT

    fun forMode(mode: AgentMode): String = when (mode) {
        AgentMode.ASK -> ASK_TEXT
        AgentMode.PLAN -> PLAN_TEXT
        AgentMode.AGENT -> AGENT_TEXT
        AgentMode.AUTOPILOT -> AUTOPILOT_TEXT
    }

    /** Appends the instruction for [mode] to [systemPrompt]. */
    fun appendTo(systemPrompt: String, mode: AgentMode): String = appendTo(systemPrompt, forMode(mode))

    /** Appends [instruction] to [systemPrompt]. */
    fun appendTo(systemPrompt: String, instruction: String): String = if (systemPrompt.isBlank()) instruction else "${systemPrompt.trimEnd()}\n\n$instruction"
}
