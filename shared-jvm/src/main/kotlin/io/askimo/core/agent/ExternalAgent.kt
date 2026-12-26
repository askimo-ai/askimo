/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import java.io.File

/**
 * A non-blocking, localizable heads-up about an agent's *current* configuration — see
 * [ExternalAgent.nonBlockingWarning]. Kept as a resource key + positional args (rather than a
 * literal message string) so the `shared` module never bakes in hard-coded English text; the UI
 * layer resolves [messageKey] via its own localized string-resource lookup (`stringResource`),
 * passing [args] as `MessageFormat`-style `{0}`, `{1}`, … placeholders.
 *
 * @property messageKey Localization key of the warning message, resolved by the UI layer.
 * @property args Positional arguments substituted into the [messageKey] message's `{0}`, `{1}`, …
 *   placeholders.
 * @property fixActionLabelKey Localization key for a UI-rendered "Fix" button, or `null` if this
 *   warning has no automated remedy (the user must act manually, per the instructions already
 *   embedded in the warning's own message).
 * @property onFix Applies the fix when the "Fix" button is clicked. Only meaningful when
 *   [fixActionLabelKey] is non-null. Implementations may do file I/O directly. Callers should
 *   re-check [ExternalAgent.nonBlockingWarning] afterward (e.g. via a readiness refresh) rather
 *   than assume success.
 */
data class AgentWarning(
    val messageKey: String,
    val args: List<Any> = emptyList(),
    val fixActionLabelKey: String? = null,
    val onFix: (() -> Unit)? = null,
)

/**
 * Overall readiness of an [ExternalAgent]
 */
enum class AgentReadiness {
    /** Binary not found on `PATH`. */
    NOT_INSTALLED,

    /** Binary installed, but missing required credentials/login. */
    NEEDS_SETUP,

    /** Installed and configured — safe to [ExternalAgent.run]. */
    READY,
}

/**
 * Represents an external CLI agent capable of running a skill non-interactively.
 *
 * Implementations pass the system/user prompt through their native runtime and stream
 * response events back to the caller. Most use a per-turn process with stdin/stdout;
 * protocol-based agents may manage a bidirectional transport instead.
 *
 * The skill document is agent-agnostic — the agent is chosen at run time.
 */
interface ExternalAgent {

    /** Closed identity for this supported agent. */
    val kind: AgentKind

    /** Stable identifier derived from [kind], retained for persisted and external boundaries. */
    val id: String get() = kind.id

    /** Human-readable display name shown in the UI. */
    val name: String

    /** URL to the installation guide for this agent, shown when the agent is not installed. */
    val installUrl: String

    /**
     * Slash-commands supported by this agent, shown in the UI command picker
     * when the user types `/` in the context input field.
     * Defaults to an empty list — agents that support no special commands omit this.
     */
    val commands: List<AgentCommand> get() = emptyList()

    /**
     * Discovers slash-picker entries for this agent in [workDir].
     *
     * [askimoSkills] are supplied so native agents can correlate their own discovery results
     * with Askimo-managed skills. The default adapts statically declared [commands].
     */
    @Suppress("UNUSED_PARAMETER")
    fun discoverSlashEntries(workDir: File, askimoSkills: List<SkillDefinition> = emptyList()): Result<List<AgentSlashEntry>> = Result.success(commands.flatMap { it.flatten() }.map(AgentCommand::toSlashEntry))

    /**
     * Whether Askimo can collect an API key from the user and inject it into the agent process.
     * `true`  → show inline API key input when [isConfigured] returns false (e.g. Antigravity CLI).
     * `false` → show [configurationHint] as a read-only banner (e.g. Claude Code uses OAuth login).
     */
    val isApiKeyRequired: Boolean get() = false

    /**
     * Human-readable hint shown below the agent picker when [isBinaryAvailable] is `true`
     * but [isConfigured] returns `false`.
     * Only relevant when [isApiKeyRequired] is `false`; for key-based agents the UI renders
     * an inline key input instead.
     */
    val configurationHint: String get() = ""

    /** Optional command users can run in a terminal to complete agent setup. */
    val configurationCommand: String? get() = null

    /**
     * Optional non-blocking heads-up shown above the conversation title whenever non-null —
     * unlike [configurationHint], this does **not** gate [readiness]/[isConfigured]: the agent
     * is still fully usable, this just surfaces a caveat about the *current* configuration
     * that's easy to miss (e.g. Antigravity CLI silently falling back to its own low-limit
     * starter quota instead of the user's own Gemini quota because a required config file
     * entry is missing). Re-evaluated on demand — implementations doing file/IO checks here
     * should keep them cheap since the UI may call this on every recomposition of the header.
     */
    val nonBlockingWarning: AgentWarning? get() = null

    /**
     * Optional external runtime session identifier captured during the most recent execution.
     * Agents that do not expose sessions return `null`.
     */
    val lastExecutionSessionId: String? get() = null

    /**
     * Best-effort token usage / duration metadata captured from the most recent execution's
     * own stream-json output (e.g. Claude's `result` event, Antigravity's `usage` map).
     * All fields inside are nullable and `null` overall for agents that don't expose
     * structured usage (e.g. Codex today) — the UI hides the metadata row in that case.
     */
    val lastExecutionUsage: AgentUsage? get() = null

    /**
     * Modes this agent can enforce. Callers pick the effective mode with [resolveEffectiveMode]
     * so an unsupported request falls back to a *safer* mode, never a more permissive one.
     * Defaults to Autopilot only — the historical "run without prompts" behavior.
     */
    val supportedModes: Set<AgentMode> get() = setOf(AgentMode.AUTOPILOT)

    /**
     * Returns `true` if the agent binary is installed and reachable on `PATH`.
     * Cheap check only — no API call.
     */
    fun isBinaryAvailable(): Boolean

    /**
     * Returns `true` if the agent is fully configured and ready to run
     * (binary installed + any required credentials present).
     * Defaults to [isBinaryAvailable] — override when credentials are also required.
     */
    fun isConfigured(): Boolean = isBinaryAvailable()

    /**
     * Single source of truth for this agent's overall readiness
     */
    val readiness: AgentReadiness
        get() = when {
            !isBinaryAvailable() -> AgentReadiness.NOT_INSTALLED
            !isConfigured() -> AgentReadiness.NEEDS_SETUP
            else -> AgentReadiness.READY
        }

    /**
     * Optionally materializes [skill] into this agent's own native skill/context discovery
     * location under [workDir] (e.g. Claude Code's `.claude/skills/<name>/`), so the agent's
     * built-in mechanism — not just the system prompt injected via [run] — is also aware of it.
     *
     * This lets Askimo's agent-agnostic skill library "plug into" each agent's native
     * conventions at run time, scoped to the workspace the skill is being run against,
     * instead of the agent's own default (usually home-directory) location.
     *
     * Default: no-op — agents with no native skill-folder convention rely solely on the
     * system-prompt injection already performed in [run].
     *
     * @return An [AutoCloseable] cleanup handle. Callers should invoke [AutoCloseable.close]
     *         after the run completes to remove any run-scoped artifacts this call created.
     *         Implementations that found an already-existing native skill with the same name
     *         (rather than creating one) must return a no-op handle so nothing the user owns
     *         is ever deleted.
     */
    fun materializeSkill(skill: SkillDefinition, workDir: File): AutoCloseable = AutoCloseable {}

    /**
     * Whether [materializeSkill] actually plugs into a native, on-demand skill discovery
     * mechanism for this agent (e.g. Claude Code's `Skill` tool, which scans `.claude/skills/`
     * frontmatter — including skills the user already had installed there — to build its own
     * catalog automatically), as opposed to being a no-op.
     *
     * Callers building the system prompt should use this to decide whether they need to
     * duplicate a skill catalog/content in the prompt at all: when `true`, the materialized
     * skill sits alongside the agent's own pre-installed skills and its native discovery
     * already surfaces it — no catalog or content injection needed, since that would only
     * inflate every single prompt for content the agent can already see and load on demand
     * itself, only for the skill(s) it actually decides to use. When `false`, the agent has
     * no other way to see skill content, so the caller must inline it in the prompt.
     *
     * Default `false` — override alongside [materializeSkill] when it does real work.
     */
    val isNativeSkillDiscoverySupported: Boolean get() = false

    /**
     * Saves an API key for this agent via [io.askimo.core.security.SecureKeyManager]
     * and optionally syncs it to the matching chat provider settings in AppContext.
     * Only called when [isApiKeyRequired] is `true`.
     * Default implementation is a no-op — override in agents that need key injection.
     */
    fun saveApiKey(key: String) {}

    /**
     * Best-effort request to terminate the turn currently in flight inside [run]/[runTracked],
     * if any. Safe to call even when nothing is running (no-op in that case) — callers don't
     * need to track whether a run is active before invoking this.
     *
     * Implementations should gracefully terminate the underlying OS process (e.g. `SIGTERM`
     * then `SIGKILL` after a short grace period) so child processes it spawned (shell commands,
     * etc.) get a chance to exit cleanly. Once cancelled, [run] returns a [Result.failure]
     * wrapping [AgentCancelledException] rather than a generic exit-code error, so callers can
     * distinguish "the user stopped this" from a genuine failure.
     *
     * Cancellation does not discard [lastExecutionSessionId] — whatever session id this agent's
     * CLI reported before being killed remains valid, so a follow-up turn can still resume the
     * same underlying conversation.
     *
     * Default implementation is a no-op — override in agents backed by [ExternalAgentTemplate],
     * which already implements this for every subclass.
     */
    fun cancel() {}

    /**
     * Runs the skill non-interactively.
     *
     * The agent receives the combined prompt through its native runtime:
     * ```
     * <systemPrompt>
     *
     * ---
     *
     * <userInput>
     * ```
     * Stdout is read line by line and delivered through [onToken].
     * The full accumulated output is returned when the process exits.
     *
     * Conversation memory is **not** managed by Askimo. Each CLI agent (Claude Code,
     * Antigravity, Cursor, Codex, ...) owns its own conversation/context store internally,
     * addressed by an opaque session id. To continue a prior conversation instead of
     * starting a fresh one, pass the id previously captured via [lastExecutionSessionId]
     * as [resumeSessionId] — the implementation translates it into that agent's native
     * resume mechanism (e.g. `claude --resume <id>`). Askimo never reconstructs or
     * replays prior turns itself.
     *
     * @param systemPrompt    The skill's raw markdown body (its system prompt).
     * @param userInput       Optional context supplied by the user at run time.
     * @param workDir         Working directory for the agent process. File writes land here.
     *                        Defaults to `null` — agents use their own CWD.
     * @param resumeSessionId Optional native session id (from a prior [lastExecutionSessionId])
     *                        to resume instead of starting a new conversation. `null` starts fresh.
     *                        Agents that do not support resuming ignore this.
     * @param onToken         Called for each content token as it arrives (pure response text).
     * @param onToolCall       Called when the agent actually invokes a tool (e.g. reads a file,
     *                        runs a command) — `toolName` is the tool's name, `detail` is an
     *                        optional human-readable summary of its arguments (e.g. the file
     *                        path/command, plus generated content for write/edit tools) — kept
     *                        full/untruncated here; only the copy persisted to `content_json` is
     *                        capped (see [io.askimo.core.chat.dto.truncatedForStorage]). Defaults
     *                        to no-op. This is distinct from [onStatus]: a tool call is a
     *                        discrete, structured event the UI renders as a "tool call" chip.
     * @param onStatus        Called with a short human-readable status string for non-tool
     *                        lifecycle/informational events (e.g. session init, run summary).
     *                        Defaults to no-op. Never called for actual tool invocations — see
     *                        [onToolCall] for those.
     * @param onThinking      Called with the agent's reasoning/thinking text as it arrives, kept
     *                        separate from the response tokens. Defaults to no-op.
     * @param onApprovalRequest Called when this agent needs a user decision before a tool action.
     *                        Providers map their available choices into the provider-neutral
     *                        [AgentApprovalRequest] model. Agents that do not request approval
     *                        ignore this callback.
     * @param options         Mode and permission gate for this turn. [options] must use a mode
     *                        from [supportedModes]; [runTracked] guarantees that.
     * @param onModeChanged   Called when the agent had to run in a different (always safer) mode
     *                        than requested, e.g. Autopilot disabled by an organization policy,
     *                        with a localized reason for the user.
     * @return The complete stdout output, or a [Result.failure] on error.
     */
    fun run(
        systemPrompt: String,
        userInput: String,
        workDir: File? = null,
        resumeSessionId: String? = null,
        onToken: (String) -> Unit = {},
        onToolCall: (toolName: String, detail: String?) -> Unit = { _, _ -> },
        onStatus: (String) -> Unit = {},
        onThinking: (String) -> Unit = {},
        onApprovalRequest: ((AgentApprovalRequest) -> Unit)? = null,
        options: AgentRunOptions = AgentRunOptions(),
        onModeChanged: (mode: AgentMode, reason: String?) -> Unit = { _, _ -> },
    ): Result<String>

    /**
     * Wraps [run] with automatic timing and analytics tracking, resolves the effective mode
     * (never more permissive than requested) and adds the mode's model guidance to the
     * system prompt. All new agents automatically get this without any extra code.
     */
    fun runTracked(
        systemPrompt: String,
        userInput: String,
        workDir: File? = null,
        resumeSessionId: String? = null,
        onToken: (String) -> Unit = {},
        onToolCall: (toolName: String, detail: String?) -> Unit = { _, _ -> },
        onStatus: (String) -> Unit = {},
        onThinking: (String) -> Unit = {},
        onApprovalRequest: ((AgentApprovalRequest) -> Unit)? = null,
        options: AgentRunOptions = AgentRunOptions(),
        onModeChanged: (mode: AgentMode, reason: String?) -> Unit = { _, _ -> },
    ): Result<String> {
        val mode = resolveEffectiveMode(options.mode, supportedModes)
            ?: return Result.failure(IllegalStateException("$name does not support ${options.mode} mode or any safer mode."))
        if (mode != options.mode) onModeChanged(mode, null)
        val startMs = System.currentTimeMillis()
        val result = run(
            systemPrompt = AgentModeInstructions.appendTo(systemPrompt, mode),
            userInput = userInput,
            workDir = workDir,
            resumeSessionId = resumeSessionId,
            onToken = onToken,
            onToolCall = onToolCall,
            onStatus = onStatus,
            onThinking = onThinking,
            onApprovalRequest = onApprovalRequest,
            options = options.copy(mode = mode),
            onModeChanged = onModeChanged,
        )
        val durationMs = System.currentTimeMillis() - startMs
        Analytics.track(
            AnalyticsEvent.SKILL_AGENT_RUN,
            mapOf(
                "agent" to id,
                "mode" to mode.name.lowercase(),
                "has_user_input" to userInput.isNotBlank().toString(),
                "success" to result.isSuccess.toString(),
                "duration_bucket" to when {
                    durationMs < 5_000 -> "<5s"
                    durationMs < 30_000 -> "5-30s"
                    durationMs < 120_000 -> "30-120s"
                    else -> ">120s"
                },
            ),
        )
        return result
    }
}

/**
 * Thrown when an agent explicitly reports that authentication is required.
 *
 * This lets the UI distinguish a missing login from other agent failures without relying
 * exclusively on provider-specific error text.
 */
class AgentAuthenticationRequiredException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)
