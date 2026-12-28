/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.context.AppContext
import io.askimo.core.logging.logger
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.gemini.GeminiSettings
import io.askimo.core.security.SecureKeyManager
import io.askimo.core.util.JsonUtils
import io.askimo.core.util.ProcessBuilderExt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * External agent implementation for the
 * [Antigravity CLI](https://antigravity.google) (`agy`), driven over the Agent Client Protocol
 * (`agy acp`) so tool permissions can be answered by Askimo during a turn.
 *
 * Modes: Ask and Plan use agy's `plan` session mode, Agent uses `default` (agy applies file edits
 * itself and asks before commands), Autopilot launches with `--dangerously-skip-permissions`.
 */
class AntigravityAgent : AcpExternalAgent() {

    override val log = logger<AntigravityAgent>()

    override val kind = AgentKind.ANTIGRAVITY
    override val name = "Antigravity CLI"
    override val installUrl = "https://antigravity.google"

    override val isNativeSkillDiscoverySupported = true

    override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet()

    /**
     * Materializes [skill] into `<workDir>/.agents/skills/<folder-name>/` via a symbolic
     * link — Antigravity's workspace-scoped skill location per its docs ("Where skills
     * live"): `<workspace-root>/.agents/skills/<skill-folder>/` (Antigravity also supports
     * a global `~/.gemini/config/skills/` location and the legacy `.agent/skills` path, but
     * workspace scope mirrors Claude Code's per-workspace materialization and avoids
     * polluting the user's global skill folder with Askimo-managed, run-scoped skills).
     *
     * Uses a symlink rather than copying files (see [ExternalAgentTemplate.materializeSkillFolder])
     * since Antigravity is confirmed to follow symlinked skill folders — cheaper than copying
     * and trivial to clean up (a single link deletion).
     */
    override fun materializeSkill(skill: SkillDefinition, workDir: File): AutoCloseable = materializeSkillSymlink(skill, workDir.toPath().resolve(".agents").resolve("skills"))

    /**
     * Resolves the Google/Gemini API key from:
     * 1. AppContext GeminiSettings (if initialized) — handles keychain/encrypted refs
     * 2. SecureKeyManager direct lookup by provider key "gemini"
     * Returns null if no key is configured (user may rely on OAuth login instead).
     */
    private fun resolveApiKey(): String? {
        // Try AppContext first (handles keychain placeholder + encrypted prefix)
        val _ = runCatching {
            val ctx = AppContext.getInstance()
            val settings = ctx.getOrCreateProviderSettings(ModelProvider.GEMINI)
            if (settings is GeminiSettings) {
                val raw = settings.apiKey
                if (raw.isNotBlank() && raw != "***keychain***" && !raw.startsWith("encrypted:")) {
                    return raw
                }
            }
        }
        // Fall back to secure key manager using provider key name "gemini"
        return SecureKeyManager.retrieveSecretKey(ModelProvider.GEMINI.name.lowercase())
    }

    /**
     * Resolves the absolute path to the `agy` executable on `PATH`.
     * Returns null if not found.
     */
    override fun resolveAgentPath(): String? = ProcessBuilderExt.which("agy")

    override val isApiKeyRequired = true

    override fun isConfigured(): Boolean {
        if (!super.isBinaryAvailable()) return false
        val hasKey = resolveApiKey()?.isNotBlank() == true
        if (!hasKey) log.debug("antigravity CLI found but no GEMINI_API_KEY configured")
        return hasKey
    }

    /**
     * Non-blocking heads-up surfaced above the conversation title whenever a GEMINI_API_KEY is
     * configured but would be silently ignored by `agy` because `~/.gemini/antigravity-cli/
     * settings.json` is missing `"modelProvider": "gemini"` — per Antigravity's own docs. Not
     * shown when no key is configured at all: using agy's own starter quota with no key is a
     * legitimate, working configuration on its own, so there's nothing actionable to warn about.
     */
    override val nonBlockingWarning: AgentWarning?
        get() {
            val hasKey = resolveApiKey()?.isNotBlank() == true
            if (!hasKey || hasGeminiModelProvider()) return null
            return AgentWarning(
                messageKey = "agents.agentic.warning.antigravity.starter_quota",
                args = listOf(settingsFile().absolutePath),
                fixActionLabelKey = "agents.agentic.warning.fix_action",
                onFix = { fixModelProviderSetting() },
            )
        }

    /**
     * Resolves the path to Antigravity's own settings file, per its docs:
     * `~/.gemini/antigravity-cli/settings.json`.
     */
    private fun settingsFile(): File = File(System.getProperty("user.home"), ".gemini/antigravity-cli/settings.json")

    /**
     * Checks whether Antigravity's own settings file already selects the Gemini API key as its
     * model provider (`{"modelProvider": "gemini"}`). Used only by [nonBlockingWarning] — never
     * to block readiness, since running without this (on agy's own starter quota) is a
     * legitimate configuration too.
     */
    private fun hasGeminiModelProvider(): Boolean {
        val file = settingsFile()
        if (!file.exists() || !file.isFile) return false
        val fields = runCatching { JsonLineParser.parseObject(file.readText().trim()) }.getOrNull() ?: return false
        return (fields["modelProvider"] as? String)?.equals("gemini", ignoreCase = true) == true
    }

    /**
     * One-click remedy for [nonBlockingWarning]: merges `"modelProvider": "gemini"` into the
     * existing settings file without touching any other keys the user may already have there
     * (e.g. `model`, `agent`). Creates the file (and parent dirs) if it doesn't exist yet.
     */
    private fun fixModelProviderSetting() {
        runCatching {
            val file = settingsFile()
            val existing = if (file.exists() && file.isFile) {
                val parsed = runCatching { JsonUtils.json.parseToJsonElement(file.readText().trim()) }.getOrNull()
                parsed as? JsonObject ?: JsonObject(emptyMap())
            } else {
                JsonObject(emptyMap())
            }
            val merged = JsonObject(existing.toMutableMap().apply { put("modelProvider", JsonPrimitive("gemini")) })
            file.parentFile?.mkdirs()
            file.writeText(JsonUtils.prettyJson.encodeToString(JsonObject.serializer(), merged))
            log.debug("Updated {} with \"modelProvider\": \"gemini\"", file.absolutePath)
        }.onFailure { e ->
            log.warn("Failed to auto-fix {}: {}", settingsFile().absolutePath, e.message)
        }
    }

    /**
     * Stores [key] securely and syncs it to AppContext GeminiSettings so both the
     * Skills executor and the chat provider share the same key without re-entry.
     */
    override fun saveApiKey(key: String) {
        if (key.isBlank()) return
        SecureKeyManager.storeSecuredKey(ModelProvider.GEMINI.name.lowercase(), key)
        // Sync to AppContext so the chat Gemini provider picks it up in the same session
        runCatching {
            val ctx = AppContext.getInstance()
            val settings = ctx.getOrCreateProviderSettings(ModelProvider.GEMINI)
            if (settings is GeminiSettings) {
                settings.apiKey = key
            }
        }.onFailure { log.debug("Gemini key saved but not synced to the chat provider", it) }
        log.debug("Gemini API key saved and synced to provider settings")
    }

    override fun launchCommand(agentPath: String, options: AgentRunOptions, workDir: File): List<String> = buildList {
        add(agentPath)
        add("acp")
        if (options.mode == AgentMode.AUTOPILOT) add("--dangerously-skip-permissions")
    }

    override fun acpProfile(options: AgentRunOptions, workDir: File): AcpAgentProfile = AcpAgentProfile(
        agentName = name,
        authMethodIds = if (resolveApiKey().isNullOrBlank()) listOf(AUTH_OAUTH) else listOf(AUTH_API_KEY, AUTH_OAUTH),
        nativeModes = mapOf(
            AgentMode.ASK to "plan",
            AgentMode.PLAN to "plan",
            AgentMode.AGENT to "default",
            AgentMode.AUTOPILOT to "default",
        ),
        // Conversation ids from the earlier print-mode integration may not load over ACP.
        shouldCreateSessionWhenLoadFails = true,
    )

    override fun configureAcpProcess(builder: ProcessBuilder, workDir: File) {
        loadDotEnv(workDir)?.forEach { (k, v) -> builder.environment()[k] = v }
        resolveApiKey()?.takeIf { it.isNotBlank() }?.let { key ->
            log.debug("Injecting GEMINI_API_KEY from Askimo provider settings")
            builder.environment()["GEMINI_API_KEY"] = key
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Reads key=value pairs from the first `.env` file found in:
     *   1. [workDir]
     *   2. User home (`~`)
     *   3. `~/.askimo/personal`
     *
     * Lines starting with `#` and blank lines are ignored.
     * Returns `null` if no `.env` file is found.
     */
    private fun loadDotEnv(workDir: File?): Map<String, String>? {
        val candidates = listOfNotNull(
            workDir?.resolve(".env"),
            File(System.getProperty("user.home"), ".env"),
            File(System.getProperty("user.home"), ".askimo/personal/.env"),
        )
        val envFile = candidates.firstOrNull { it.exists() && it.isFile } ?: return null
        log.debug("Loading .env from {}", envFile.absolutePath)
        return envFile.readLines()
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") && it.contains("=") }
            .associate { line ->
                val idx = line.indexOf('=')
                line.substring(0, idx).trim() to line.substring(idx + 1).trim().removeSurrounding("\"").removeSurrounding("'")
            }
    }

    private companion object {
        const val AUTH_API_KEY = "gemini-api-key"
        const val AUTH_OAUTH = "oauth-personal"
    }
}
