/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * External agent implementation for [GitHub Copilot CLI](https://docs.github.com/copilot).
 *
 * Copilot CLI owns authentication and session storage. Askimo uses ACP so permission requests
 * can be answered by the host while a prompt is running. Modes map to Copilot's own session
 * modes; Ask and Plan additionally deny shell and workspace writes at launch because
 * organization settings can auto-approve them without asking Askimo.
 */
class CopilotAgent : AcpExternalAgent() {

    override val log = logger<CopilotAgent>()

    override val kind = AgentKind.COPILOT
    override val name = "GitHub Copilot CLI"
    override val installUrl = "https://docs.github.com/copilot/how-tos/copilot-cli"

    override val configurationHint = "Run 'copilot' in a terminal and sign in with /login, then return here."

    override val configurationCommand = "copilot"

    override val isNativeSkillDiscoverySupported = true

    override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet()

    override fun configureAcpProcess(builder: ProcessBuilder, workDir: File) {
        applyDefaultSkillCharBudget(builder.environment())
    }

    private val slashEntriesByWorkDir = ConcurrentHashMap<String, CachedSlashEntries>()
    private val discoveryLock = Any()

    private data class CachedSlashEntries(
        val expiresAtMillis: Long,
        val skillsSignature: String,
        val entries: List<AgentSlashEntry>,
    )

    override fun materializeSkill(skill: SkillDefinition, workDir: File): AutoCloseable = materializeSkillFolder(skill, workDir.toPath().resolve(".agents").resolve("skills"))

    override fun resolveAgentPath(): String? = ProcessBuilderExt.which("copilot")

    override fun launchCommand(agentPath: String, options: AgentRunOptions, workDir: File): List<String> = buildList {
        add(agentPath)
        add("--acp")
        if (options.mode.isReadOnly) {
            add("--deny-tool")
            add("shell")
            add("--deny-tool")
            add("write(${workDir.absoluteFile.normalize().path}/**)")
        }
    }

    override fun acpProfile(options: AgentRunOptions, workDir: File): AcpAgentProfile = ACP_PROFILE

    override fun beforeRun(userInput: String, workDir: File, options: AgentRunOptions) {
        validateSlashInput(userInput, workDir)
    }

    override fun onAvailableCommands(workDir: File, commands: List<CopilotAvailableCommand>) {
        updateCachedCommands(workDir, commands)
    }

    override fun discoverSlashEntries(workDir: File, askimoSkills: List<SkillDefinition>): Result<List<AgentSlashEntry>> = runCatching {
        synchronized(discoveryLock) { discoverSlashEntriesLocked(workDir, askimoSkills) }
    }.onFailure { error ->
        log.warn("{} slash-entry discovery failed: {}", name, error.message, error)
    }

    /** Body of [discoverSlashEntries]; callers must hold `discoveryLock`. */
    private fun discoverSlashEntriesLocked(workDir: File, askimoSkills: List<SkillDefinition>): List<AgentSlashEntry> {
        val key = workDir.absoluteFile.normalize().path
        val signature = askimoSkills.joinToString("|") {
            "${it.relativePath}:${it.name}:${it.description}:${it.absolutePath}:${it.content.hashCode()}"
        }
        val cached = slashEntriesByWorkDir[key]
        cached
            ?.takeIf { it.expiresAtMillis > System.currentTimeMillis() && it.skillsSignature == signature }
            ?.let { return it.entries }
        if (cached != null && cached.skillsSignature != signature) {
            slashEntriesByWorkDir.remove(key, cached)
        }

        val agentPath = resolveAgentPath() ?: error("$name binary not found on PATH")
        if (!workDir.exists() && !workDir.mkdirs()) error("Could not create Copilot working directory: $workDir")
        require(workDir.isDirectory) { "Copilot working directory is not a directory: $workDir" }
        check(currentProcess?.isAlive != true) { "Cannot refresh Copilot skills while an agent run is active" }

        val process = startProcess(agentPath, AgentRunOptions(), workDir)
        currentProcess = process
        val stderrThread = drainStderr(process, "$id-discovery-stderr")
        val client = AcpClient(
            reader = process.inputStream.bufferedReader(),
            writer = process.outputStream.bufferedWriter(),
            cwd = workDir.absolutePath,
            profile = ACP_PROFILE,
            onToken = {},
            onToolCall = {},
            onStatus = {},
            onThinking = {},
            onApprovalRequest = null,
            onSessionId = {},
            onUsage = {},
            onError = { message -> log.warn("{} discovery: {}", id, message) },
        )
        currentClient = client
        return try {
            val entries = CopilotSlashCommandPolicy.withAskimoSkills(client.discover(), askimoSkills)
            slashEntriesByWorkDir[key] = CachedSlashEntries(
                expiresAtMillis = System.currentTimeMillis() + SLASH_ENTRIES_CACHE_MS,
                skillsSignature = signature,
                entries = entries,
            )
            entries
        } finally {
            currentClient = null
            currentProcess = null
            if (process.isAlive) terminateProcess(process)
            stderrThread.join(2_000)
            cancelRequested.set(false)
        }
    }

    private fun validateSlashInput(userInput: String, workDir: File) {
        if (!userInput.trimStart().startsWith("/")) return
        if (CopilotSlashCommandPolicy.allows(userInput, emptyList())) return
        val key = workDir.absoluteFile.normalize().path
        val cache = slashEntriesByWorkDir[key]?.takeIf { it.expiresAtMillis > System.currentTimeMillis() }
            ?: discoverSlashEntries(workDir).getOrThrow().let { entries ->
                slashEntriesByWorkDir[key]
                    ?: CachedSlashEntries(
                        expiresAtMillis = System.currentTimeMillis() + SLASH_ENTRIES_CACHE_MS,
                        skillsSignature = "",
                        entries = entries,
                    )
            }
        check(CopilotSlashCommandPolicy.allows(userInput, cache.entries)) { CopilotSlashCommandPolicy.errorMessage(userInput) }
    }

    private fun updateCachedCommands(workDir: File, commands: List<CopilotAvailableCommand>) {
        val key = workDir.absoluteFile.normalize().path
        val cached = slashEntriesByWorkDir[key] ?: return
        val commandsByName = commands.associateBy { normalizeAgentSlashName(it.name) }
        val updatedEntries = cached.entries.mapNotNull { entry ->
            val command = commandsByName[normalizeAgentSlashName(entry.name)]
            when {
                command != null -> entry.copy(
                    description = entry.description.ifBlank { command.description },
                    inputHint = command.inputHint,
                )

                entry.source in setOf(AgentSlashSource.AGENT_BUILTIN, AgentSlashSource.ASKIMO) -> entry

                else -> null
            }
        }
        slashEntriesByWorkDir[key] = cached.copy(entries = updatedEntries)
    }

    internal companion object {
        private const val SLASH_ENTRIES_CACHE_MS = 60_000L
        const val DEFAULT_SKILL_CHAR_BUDGET = "125000"

        internal fun applyDefaultSkillCharBudget(environment: MutableMap<String, String>) {
            environment.putIfAbsent("SKILL_CHAR_BUDGET", DEFAULT_SKILL_CHAR_BUDGET)
        }

        val ACP_PROFILE = AcpAgentProfile(
            agentName = "GitHub Copilot CLI",
            clientCapabilitiesMeta = buildJsonObject {
                put("github.com/copilot", buildJsonObject { put("interactive", true) })
            },
            nativeModes = mapOf(
                AgentMode.ASK to "agent",
                AgentMode.PLAN to "plan",
                AgentMode.AGENT to "agent",
                AgentMode.AUTOPILOT to "autopilot",
            ),
            areManualPermissionsRequired = true,
        )
    }
}
