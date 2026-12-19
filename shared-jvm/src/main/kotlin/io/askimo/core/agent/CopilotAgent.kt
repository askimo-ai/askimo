/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * External agent implementation for [GitHub Copilot CLI](https://docs.github.com/copilot).
 *
 * Copilot CLI owns authentication and session storage. Askimo uses ACP so permission requests
 * can be answered by the host while a prompt is running.
 */
class CopilotAgent : ExternalAgentTemplate() {

    override val log = logger<CopilotAgent>()

    override val id = "copilot"
    override val name = "GitHub Copilot CLI"
    override val installUrl = "https://docs.github.com/copilot/how-tos/copilot-cli"

    override val configurationHint = "Run 'copilot login' in a terminal to authenticate with GitHub, then return here."

    override val configurationCommand = "copilot login"

    override val supportsNativeSkillDiscovery = true

    @Volatile
    private var currentProcess: Process? = null

    @Volatile
    private var currentClient: CopilotAcpClient? = null

    private val cancelRequested = AtomicBoolean(false)
    private val slashEntriesByWorkDir = ConcurrentHashMap<String, CachedSlashEntries>()
    private val discoveryLock = Any()

    private data class CachedSlashEntries(
        val expiresAtMillis: Long,
        val skillsSignature: String,
        val entries: List<AgentSlashEntry>,
    )

    override fun materializeSkill(skill: SkillDefinition, workDir: File): AutoCloseable = materializeSkillFolder(skill, workDir.toPath().resolve(".agents").resolve("skills"))

    override fun resolveAgentPath(): String? = ProcessBuilderExt.which("copilot")

    override fun discoverSlashEntries(workDir: File, askimoSkills: List<SkillDefinition>): Result<List<AgentSlashEntry>> = runCatching {
        synchronized(discoveryLock) {
            val key = workDir.absoluteFile.normalize().path
            val signature = askimoSkills.joinToString("|") {
                "${it.relativePath}:${it.name}:${it.description}:${it.absolutePath}:${it.content.hashCode()}"
            }
            val cached = slashEntriesByWorkDir[key]
            cached
                ?.takeIf { it.expiresAtMillis > System.currentTimeMillis() && it.skillsSignature == signature }
                ?.let { return@runCatching it.entries }
            if (cached != null && cached.skillsSignature != signature) {
                slashEntriesByWorkDir.remove(key, cached)
            }

            val agentPath = resolveAgentPath() ?: error("$name binary not found on PATH")
            if (!workDir.exists() && !workDir.mkdirs()) error("Could not create Copilot working directory: $workDir")
            require(workDir.isDirectory) { "Copilot working directory is not a directory: $workDir" }
            check(currentProcess?.isAlive != true) { "Cannot refresh Copilot skills while an agent run is active" }

            val process = ProcessBuilder(agentPath, "--acp")
                .directory(workDir)
                .apply { environment()["HOME"] = System.getProperty("user.home") }
                .start()
            currentProcess = process
            val stderr = StringBuilder()
            val stderrThread = Thread(
                {
                    process.errorStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            synchronized(stderr) { stderr.appendLine(line) }
                            log.debug("{} discovery stderr: {}", id, line)
                        }
                    }
                },
                "$id-discovery-stderr",
            ).apply {
                isDaemon = true
                start()
            }
            val client = CopilotAcpClient(
                reader = process.inputStream.bufferedReader(),
                writer = process.outputStream.bufferedWriter(),
                cwd = workDir.absolutePath,
                onToken = {},
                onToolCall = { _, _ -> },
                onStatus = {},
                onThinking = {},
                onApprovalRequest = null,
                onSessionId = {},
                onUsage = {},
                onError = { message -> log.warn("{} discovery: {}", id, message) },
            )
            currentClient = client
            try {
                val entries = client.discover()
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
    }.onFailure { error ->
        log.warn("{} slash-entry discovery failed: {}", name, error.message, error)
    }

    override fun cancel() {
        cancelRequested.set(true)
        currentClient?.cancel()
        val process = currentProcess ?: return
        if (process.isAlive) terminateProcess(process)
    }

    override fun run(
        systemPrompt: String,
        userInput: String,
        workDir: File?,
        resumeSessionId: String?,
        onToken: (String) -> Unit,
        onToolCall: (toolName: String, detail: String?) -> Unit,
        onStatus: (String) -> Unit,
        onThinking: (String) -> Unit,
        onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
    ): Result<String> = runCatching {
        updateExecutionMetadata(sessionId = resumeSessionId)
        updateExecutionUsage(null)
        val agentPath = resolveAgentPath() ?: error("$name binary not found on PATH")
        val effectiveWorkDir = workDir ?: File(System.getProperty("user.home"))
        if (!effectiveWorkDir.exists() && !effectiveWorkDir.mkdirs()) {
            error("Could not create Copilot working directory: $effectiveWorkDir")
        }
        require(effectiveWorkDir.isDirectory) { "Copilot working directory is not a directory: $effectiveWorkDir" }
        if (cancelRequested.getAndSet(false)) throw AgentCancelledException()
        validateSlashInput(userInput, effectiveWorkDir)

        val process = ProcessBuilder(agentPath, "--acp")
            .directory(effectiveWorkDir)
            .apply { environment()["HOME"] = System.getProperty("user.home") }
            .start()
        currentProcess = process
        if (cancelRequested.get()) {
            terminateProcess(process)
            currentProcess = null
            cancelRequested.set(false)
            throw AgentCancelledException()
        }

        val stderr = StringBuilder()
        val stderrThread = Thread(
            {
                process.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        synchronized(stderr) { stderr.appendLine(line) }
                        log.debug("{} stderr: {}", id, line)
                    }
                }
            },
            "$id-stderr",
        ).apply {
            isDaemon = true
            start()
        }

        val client = CopilotAcpClient(
            reader = process.inputStream.bufferedReader(),
            writer = process.outputStream.bufferedWriter(),
            cwd = effectiveWorkDir.absolutePath,
            onToken = onToken,
            onToolCall = onToolCall,
            onStatus = onStatus,
            onThinking = onThinking,
            onApprovalRequest = onApprovalRequest,
            onSessionId = { updateExecutionMetadata(sessionId = it) },
            onUsage = ::updateExecutionUsage,
            onError = { message ->
                log.warn(message)
                onStatus(message)
            },
            onAvailableCommands = { commands ->
                updateCachedCommands(effectiveWorkDir, commands)
            },
        )
        currentClient = client
        try {
            val output = client.run(systemPrompt, userInput, resumeSessionId)
            if (cancelRequested.get()) throw AgentCancelledException()
            terminateProcess(process)
            output
        } catch (e: Exception) {
            if (cancelRequested.get() && e !is AgentCancelledException) {
                throw AgentCancelledException()
            }
            throw e
        } finally {
            currentClient = null
            currentProcess = null
            if (process.isAlive) terminateProcess(process)
            stderrThread.join(2_000)
            cancelRequested.set(false)
        }
    }.onFailure { error ->
        if (error is AgentCancelledException) {
            log.debug("{} run cancelled: {}", name, error.message)
        } else {
            log.error("{} run failed: {}", name, error.message, error)
        }
    }

    private fun terminateProcess(process: Process) {
        process.destroy()
        val exited = try {
            process.waitFor(3, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!exited) process.destroyForcibly()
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

                entry.source == AgentSlashSource.AGENT_BUILTIN -> entry

                else -> null
            }
        }
        slashEntriesByWorkDir[key] = cached.copy(entries = updatedEntries)
    }

    private companion object {
        const val SLASH_ENTRIES_CACHE_MS = 60_000L
    }
}
