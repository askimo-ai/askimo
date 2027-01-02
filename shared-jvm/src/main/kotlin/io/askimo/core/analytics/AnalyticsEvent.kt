/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.analytics

import io.askimo.core.VersionInfo
import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Wire payload sent to the Askimo ingest endpoint.
 *
 * Built by [Analytics.track] from an [AnalyticsEvent] enum entry + properties map.
 * The ingest endpoint performs a secondary sanitisation pass — see `analytics-ingest.js`.
 *
 * ## Privacy contract — what belongs in [properties]
 * - ✅ Provider name/tier, execution mode, command/recipe name, OS, arch, app version,
 *      JVM version, distribution, locale language, feature flags, bucketed counts/durations
 * - ❌ Prompt text, response text, file paths, session IDs, user identity, API keys,
 *      model IDs (too identifiable for custom models), exact latencies
 */
@Serializable
data class AnalyticsEventPayload(
    /** Snake_case event name derived from [AnalyticsEvent.eventName]. */
    val event: String,
    /** Safe, non-PII key/value pairs describing the event context. */
    val properties: Map<String, String> = emptyMap(),
    val appVersion: String = VersionInfo.version,
    val os: String = System.getProperty("os.name", "unknown"),
    /** Major OS version only (e.g. `"15"` not `"15.3.2"`) to reduce fingerprinting. */
    val osVersion: String = System.getProperty("os.version", "unknown").substringBefore(".").ifBlank { "unknown" },
    val arch: String = System.getProperty("os.arch", "unknown"),
    /** Major JVM version only (e.g. `"21"`). `"native"` when running as GraalVM native image. */
    val jvmVersion: String = AnalyticsDeviceInfo.jvmVersion,
    /** `"native"` for GraalVM binary, `"jvm"` for fat-JAR / Gradle run. */
    val distribution: String = AnalyticsDeviceInfo.distribution,
    /** IETF language tag language subtag only (e.g. `"en"`, `"fr"`). Never the full locale. */
    val localeLanguage: String = Locale.getDefault().language.take(5).ifBlank { "unknown" },
    /**
     * Epoch-millis at the time the event was recorded locally.
     * The ingest endpoint truncates this to the day — individual request timing is never retained.
     */
    val timestampMs: Long = System.currentTimeMillis(),
    /**
     * Anonymous install-scoped identifier — a random UUID v4 persisted in
     * [AnalyticsDeviceInfo.INSTALL_ID_FILE] (`~/.askimo/personal/.install_id`).
     * Generated once on first access, stable across sessions for the same installation,
     * regenerated on reinstall. No hardware signal, no PII.
     * Used by the ingest endpoint to deduplicate events across sessions.
     */
    val installId: String = AnalyticsDeviceInfo.installId,
)

/** Cached device-level facts resolved once at class-load time. */
internal object AnalyticsDeviceInfo {
    private val log = logger<AnalyticsDeviceInfo>()

    /**
     * File name (relative to [AskimoHome.base()]) storing the anonymous install-scoped UUID.
     * Generated once as a random UUID v4 on first access and reused for all subsequent sessions.
     * No hardware data is ever read or stored — no MAC address, no CPU serial, nothing.
     */
    internal const val INSTALL_ID_FILE = ".install_id"

    /**
     * Anonymous install-scoped identifier — a random UUID v4 persisted in [INSTALL_ID_FILE].
     * Stable across app sessions for the same installation; regenerated on reinstall.
     * Falls back to `"unknown"` only when the home directory is completely inaccessible.
     */
    val installId: String by lazy { loadOrCreateInstallId() }

    private fun loadOrCreateInstallId(): String {
        val path = runCatching { AskimoHome.base().resolve(INSTALL_ID_FILE) }.getOrNull()
            ?: return "unknown"
        if (Files.exists(path)) {
            val existing = runCatching { path.readText().trim() }.getOrNull()
            if (!existing.isNullOrBlank()) return existing
        }
        val id = UUID.randomUUID().toString()
        runCatching {
            Files.createDirectories(path.parent)
            path.writeText(id)
        }.onFailure { log.debug("Install id not saved, a new one is made next launch: ${it.message ?: it.javaClass.simpleName}") }
        return id
    }

    /** `"native"` when running under GraalVM substrate, otherwise the JVM major version. */
    val distribution: String by lazy {
        if (System.getProperty("org.graalvm.nativeimage.kind") != null ||
            runCatching { Class.forName("org.graalvm.nativeimage.ImageInfo") }.isSuccess
        ) {
            "native"
        } else {
            "jvm"
        }
    }

    val jvmVersion: String by lazy {
        if (distribution == "native") {
            "native"
        } else {
            // e.g. "21.0.3" → "21"
            System.getProperty("java.version", "unknown").substringBefore(".").ifBlank { "unknown" }
        }
    }
}

/**
 * All analytics event types emitted by Askimo clients.
 *
 * Each entry carries a stable [eventName] that is sent over the wire and stored
 * in Analytics Engine. The name must match the allow-list in the Cloudflare
 * ingest worker (`analytics-ingest.js`).
 *
 * Using an enum instead of string constants gives:
 * - Compile-time exhaustiveness checks in `when` expressions
 * - No risk of typos at call sites
 * - A single source of truth for the ingest worker allow-list
 */
enum class AnalyticsEvent(
    /** Snake_case wire name stored in Analytics Engine. */
    val eventName: String,
    /** Human-readable description of when this event fires and which properties it carries. */
    val description: String,
) {
    // ── Session lifecycle ────────────────────────────────────────────────────

    /** Fired once per session start. Properties: `mode=desktop|cli`, `has_mcp`, `has_rag`, `language`, `theme`. */
    APP_STARTED(
        "app_started",
        "Session started. Properties: mode=desktop|cli, has_mcp=true|false, has_rag=true|false, language=en|de|…, theme=light|dark|system.",
    ),

    /**
     * Fired on clean app exit.
     * Properties: `session_duration_bucket=<1m|1-10m|10-60m|>1h`, `message_count_bucket=1-5|6-20|>20`.
     */
    APP_SESSION_ENDED(
        "app_session_ended",
        "Session ended. Properties: session_duration_bucket, message_count_bucket.",
    ),

    // ── Provider & model ─────────────────────────────────────────────────────

    /** A provider was actively used for a chat message. Properties: `provider`, `model_name`, `model_tier=cloud|local`. */
    PROVIDER_USED(
        "provider_used",
        "LLM response received. Properties: provider=OPENAI|ANTHROPIC|…, model_name, model_tier=cloud|local.",
    ),

    // ── RAG ──────────────────────────────────────────────────────────────────

    /**
     * A RAG project was indexed successfully.
     * Properties: `file_count`, `index_duration_bucket=<5s|5-30s|>30s`.
     */
    RAG_INDEXED(
        "rag_indexed",
        "Project indexed. Properties: file_count, index_duration_bucket.",
    ),

    /** RAG retrieval fired on a message (intent classification returned true). */
    RAG_TRIGGERED(
        "rag_triggered",
        "RAG retrieval fired for a message.",
    ),

    /**
     * User opened the Projects / RAG view.
     * Pair with [RAG_TRIGGERED] to compute RAG activation rate (opened vs. actually used).
     */
    RAG_PANEL_OPENED(
        "rag_panel_opened",
        "User navigated to the Projects/RAG view.",
    ),

    // ── Recipe ───────────────────────────────────────────────────────────────

    /**
     * A recipe was executed.
     * Properties: `recipe` (default names only), `recipe_source=default|custom`, `has_stdin=true|false`.
     */
    RECIPE_EXECUTED(
        "recipe_executed",
        "Recipe executed. Properties: recipe, recipe_source=default|custom, has_stdin.",
    ),

    // ── MCP ──────────────────────────────────────────────────────────────────

    /** An MCP tool was invoked. Properties: `scope=global|project`, `tool_count`. */
    MCP_TOOL_USED(
        "mcp_tool_used",
        "MCP tool selected for a message. Properties: scope=global|project, tool_count.",
    ),

    /**
     * User opened the MCP Servers settings section.
     * Pair with [MCP_TOOL_USED] to compute MCP activation rate (opened vs. actually used).
     */
    MCP_SETTINGS_OPENED(
        "mcp_settings_opened",
        "User opened the MCP Servers settings section.",
    ),

    // ── Plans ────────────────────────────────────────────────────────────────

    /**
     * A Plan execution started.
     * Properties: `step_count`, `has_parallel`, `has_conditional`, `has_interactive`, `tool_count`.
     */
    PLAN_STARTED(
        "plan_started",
        "Plan execution started. Properties: step_count, has_parallel, has_conditional, has_interactive, tool_count.",
    ),

    /**
     * User opened the Plans view.
     * Pair with [PLAN_STARTED] to compute Plan activation rate (opened vs. actually used).
     */
    PLAN_VIEW_OPENED(
        "plan_view_opened",
        "User navigated to the Plans view.",
    ),

    /**
     * A Plan execution completed successfully.
     * Properties: `step_count`, `duration_bucket=<5s|5-30s|30-120s|>120s`, `output_length_bucket=<500|500-2000|>2000`.
     */
    PLAN_COMPLETED(
        "plan_completed",
        "Plan finished successfully. Properties: step_count, duration_bucket, output_length_bucket.",
    ),

    /**
     * A Plan execution failed.
     * Properties: `step_count`, `error_type=missing_input|step_failed|unknown`, `error_class`
     * (exception class name, when relevant), `error_excerpt` (REDACTED via
     * [io.askimo.core.util.redactErrorText], max 500 chars — never raw text).
     */
    PLAN_FAILED(
        "plan_failed",
        "Plan execution failed. Properties: step_count, error_type.",
    ),

    // ── Terminal ─────────────────────────────────────────────────────────────

    /** User opened the integrated terminal panel. */
    TERMINAL_OPENED(
        "terminal_opened",
        "User opened the integrated terminal panel.",
    ),

    // ── Quick Runs ───────────────────────────────────────────────────────────

    /**
     * User started or restarted a Quick Run process in the Agent view: a saved Quick Run, or a main or test run
     * from the editor or the file tree, including all the tests in a test folder.
     * Properties: `action=start|restart`, `origin=saved|target`, and for targets
     * `mode=run|debug`, `kind=application|test_class|test_method|test_directory` and `build=gradle|maven`. Never includes class
     * names, the command, environment, or paths.
     */
    QUICK_RUN_STARTED(
        "quick_run_started",
        "Quick Run process started. Properties: action, origin, mode, kind, build.",
    ),

    // ── Agent windows ────────────────────────────────────────────────────────

    /**
     * User opened an Agent workspace in its own window (header button, switcher, menu or Dock).
     * Properties: `open_windows=1|2|3+` (Agent windows open, this one included).
     * Pair with [SKILL_AGENT_RUN] for adoption; never includes the workspace name or path.
     */
    AGENT_WINDOW_OPENED(
        "agent_window_opened",
        "Agent window opened. Properties: open_windows.",
    ),

    /**
     * User accepted, denied or undid the files an agent changed, in the review under the run panel or the editor.
     * Properties: `review_action=accept|accept_all|deny|deny_all|undo`. Never includes file paths or counts.
     */
    AGENT_CHANGES_REVIEWED(
        "agent_changes_reviewed",
        "Agent file changes reviewed. Properties: review_action.",
    ),

    // ── Other features ───────────────────────────────────────────────────────

    /**
     * A directive was applied when sending a chat message.
     * Pair with [PROVIDER_USED] to compute the directive adoption rate.
     */
    DIRECTIVE_USED(
        "directive_used",
        "Directive applied to a message.",
    ),

    // ── Skills ───────────────────────────────────────────────────────────────

    /**
     * A skill was executed via an external agent.
     * Properties: `agent=claude|copilot`, `has_user_input=true|false`,
     * `success=true|false`, `duration_bucket=<5s|5-30s|30-120s|>120s`.
     */
    SKILL_AGENT_RUN(
        "skill_agent_run",
        "Skill executed via external agent. Properties: agent, has_user_input, success, duration_bucket.",
    ),

    // ── Errors ───────────────────────────────────────────────────────────────

    /**
     * A categorised error occurred.
     * Properties: `error_type=provider_timeout|rate_limit|auth_error|context_length|connection_refused|model_not_found|server_error|local_server_error|insufficient_credits|unsupported_sampling|malformed_tool_call|max_tool_calling_round_trips|invalid_request|system_error|provider_error|git_status_failed`,
     * `provider` (when relevant), `message_key` (fixed i18n key, e.g. "error.local_server" —
     * zero leak risk, defined entirely in our own codebase), `error_excerpt` (REDACTED
     * root-cause text via [io.askimo.core.util.redactErrorText], max 500 chars —
     * emails/URLs/API keys/file paths/long IDs are scrubbed before this ever leaves the client),
     * and `error_class` (fixed failure category; used by `git_status_failed`, which has no provider
     * or message_key).
     *
     * `error_type` and `message_key` are both derived from
     * [io.askimo.core.exception.ExceptionMapper] (the same classifier that powers user-facing
     * error messages), so analytics and UX never disagree on what an error "is" — see
     * `TelemetryChatModelListener.onError`. No raw exception/provider text is ever sent;
     * `error_excerpt` only carries a redacted, bounded excerpt for spotting new error shapes.
     */
    ERROR_OCCURRED(
        "error_occurred",
        "Categorised error. Properties: error_type, provider (optional), message_key, " +
            "error_excerpt (redacted, up to 500 chars).",
    ),

    // ── Retention ────────────────────────────────────────────────────────────

    /**
     * Fired on the 2nd, 7th, 30th, 60th, 90th, and 180th app launch, then every 365
     * launches thereafter, to measure retention.
     * Properties: `launch_count_bucket=2|7|30|60|90|180|365+`.
     */
    RETURNING_USER(
        "returning_user",
        "User returned. Properties: launch_count_bucket=2|7|30|60|90|180|365+.",
    ),

    // ── Star prompt ──────────────────────────────────────────────────────────

    /** Star prompt dialog was displayed to the user. */
    STAR_PROMPT_SHOWN(
        "star_prompt_shown",
        "Star prompt dialog displayed to the user.",
    ),

    /** User clicked 'Star on GitHub' in the star prompt dialog. */
    STAR_PROMPT_ACCEPTED(
        "star_prompt_accepted",
        "User clicked Star on GitHub in the star prompt.",
    ),

    /** User dismissed the star prompt dialog without starring. */
    STAR_PROMPT_DISMISSED(
        "star_prompt_dismissed",
        "User dismissed the star prompt without starring.",
    ),

    // ── Share prompt (power-user milestone) ──────────────────────────────────

    /**
     * The milestone-triggered share prompt was displayed — fires for users who already
     * starred positively and have since crossed the power-user message threshold.
     */
    SHARE_PROMPT_SHOWN(
        "share_prompt_shown",
        "Power-user share prompt displayed to the user.",
    ),

    /** User picked a share target (X, LinkedIn, etc.) from the share prompt. */
    SHARE_PROMPT_ACCEPTED(
        "share_prompt_accepted",
        "User shared Askimo from the power-user share prompt.",
    ),

    /** User dismissed the power-user share prompt without sharing. */
    SHARE_PROMPT_DISMISSED(
        "share_prompt_dismissed",
        "User dismissed the power-user share prompt without sharing.",
    ),

    // ── User sentiment ───────────────────────────────────────────────────────────

    /** User responded "Yes, loving it" to the happiness gate before the star prompt. */
    USER_SENTIMENT_HAPPY(
        "user_sentiment_happy",
        "User indicated they are happy with Askimo in the happiness gate.",
    ),

    /** User responded "It's okay" to the happiness gate. */
    USER_SENTIMENT_NEUTRAL(
        "user_sentiment_neutral",
        "User indicated neutral sentiment in the happiness gate.",
    ),

    /** User responded "Not really" to the happiness gate. */
    USER_SENTIMENT_UNHAPPY(
        "user_sentiment_unhappy",
        "User indicated they are unhappy with Askimo in the happiness gate.",
    ),

    /**
     * User submitted inline feedback from [feedbackPromptDialog].
     * Properties: `sentiment` (neutral|unhappy), `reasons` (comma-separated reason keys), `has_comment` (true|false).
     */
    USER_FEEDBACK_SUBMITTED(
        "user_feedback_submitted",
        "User submitted inline feedback. Properties: sentiment (neutral|unhappy), reasons (comma-separated), has_comment (true|false).",
    ),

    /**
     * User clicked "Skip" on [feedbackPromptDialog] without submitting anything.
     * Properties: `sentiment` (neutral|unhappy|menu). Paired with [USER_FEEDBACK_SUBMITTED]
     * to measure feedback-form drop-off, particularly for the neutral path.
     */
    USER_FEEDBACK_SKIPPED(
        "user_feedback_skipped",
        "User skipped the inline feedback form without submitting. Properties: sentiment (neutral|unhappy|menu).",
    ),

    /**
     * User clicked "Ask the community" (forum link) from [feedbackPromptDialog] — either the
     * inline nudge shown for question-like reasons, or the post-submit cross-post invite.
     * Properties: `sentiment` (neutral|unhappy|menu), `source` (nudge|thanks).
     */
    USER_FEEDBACK_FORUM_CLICKED(
        "user_feedback_forum_clicked",
        "User opened the community forum from the inline feedback dialog. Properties: sentiment, source (nudge|thanks).",
    ),

    // ── Consent ──────────────────────────────────────────────────────────────

    /** User explicitly opted in via the consent dialog or flag. */
    ANALYTICS_OPT_IN(
        "analytics_opt_in",
        "User opted in to analytics.",
    ),

    /** User explicitly opted out via settings. */
    ANALYTICS_OPT_OUT(
        "analytics_opt_out",
        "User opted out of analytics.",
    ),

    // ── Install ping ──────────────────────────────────────────────────────────

    INSTALL_PING(
        "install_ping",
        "Anonymous one-time install count ping. Only appVersion and os are sent — no device identity.",
    ),

    // ── Launch ping ───────────────────────────────────────────────────────────

    /**
     * Fired on every app open regardless of analytics opt-in.
     * Only appVersion and os are sent — no installId, no device identity.
     * Provides raw launch volume (DAU proxy) without tracking individuals.
     */
    LAUNCH_PING(
        "launch_ping",
        "Anonymous per-launch ping. Fires every app open without consent. Only appVersion and os are sent — no installId.",
    ),
    ;

    override fun toString(): String = eventName
}
