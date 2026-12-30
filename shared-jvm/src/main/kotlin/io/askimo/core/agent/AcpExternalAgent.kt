/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Base class for agents driven over the Agent Client Protocol (`<agent> --acp` style launch).
 * Owns the process lifecycle, cancellation and the [AcpClient] wiring; subclasses describe how
 * to launch the agent ([launchCommand], [configureAcpProcess]) and its protocol quirks ([acpProfile]).
 */
abstract class AcpExternalAgent : ExternalAgentTemplate() {

    @Volatile
    protected var currentProcess: Process? = null

    @Volatile
    internal var currentClient: AcpClient? = null

    protected val cancelRequested = AtomicBoolean(false)

    /** Command that starts the agent in ACP mode, including mode-dependent flags. */
    protected abstract fun launchCommand(agentPath: String, options: AgentRunOptions, workDir: File): List<String>

    internal abstract fun acpProfile(options: AgentRunOptions, workDir: File): AcpAgentProfile

    /** Hook to adjust the process environment before start (e.g. API keys). */
    protected open fun configureAcpProcess(builder: ProcessBuilder, workDir: File) = Unit

    /** Validates the turn before the process starts (e.g. slash-command allow lists). */
    protected open fun beforeRun(userInput: String, workDir: File, options: AgentRunOptions) = Unit

    /** Receives the agent's `available_commands_update` notifications. */
    internal open fun onAvailableCommands(workDir: File, commands: List<CopilotAvailableCommand>) = Unit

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
        onToolCall: (AgentToolCall) -> Unit,
        onStatus: (String) -> Unit,
        onThinking: (String) -> Unit,
        onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
        options: AgentRunOptions,
        onModeChanged: (mode: AgentMode, reason: String?) -> Unit,
    ): Result<String> = runCatching {
        updateExecutionMetadata(sessionId = resumeSessionId)
        updateExecutionUsage(null)
        val agentPath = resolveAgentPath() ?: error("$name binary not found on PATH")
        val effectiveWorkDir = workDir ?: File(System.getProperty("user.home"))
        if (!effectiveWorkDir.exists() && !effectiveWorkDir.mkdirs()) {
            error("Could not create $name working directory: $effectiveWorkDir")
        }
        require(effectiveWorkDir.isDirectory) { "$name working directory is not a directory: $effectiveWorkDir" }
        if (cancelRequested.getAndSet(false)) throw AgentCancelledException()
        beforeRun(userInput, effectiveWorkDir, options)

        val process = startProcess(agentPath, options, effectiveWorkDir)
        currentProcess = process
        if (cancelRequested.get()) {
            terminateProcess(process)
            currentProcess = null
            cancelRequested.set(false)
            throw AgentCancelledException()
        }

        val stderrThread = drainStderr(process, "$id-stderr")
        val client = AcpClient(
            reader = process.inputStream.bufferedReader(),
            writer = process.outputStream.bufferedWriter(),
            cwd = effectiveWorkDir.absolutePath,
            profile = acpProfile(options, effectiveWorkDir),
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
            options = options,
            onModeChanged = onModeChanged,
            onAvailableCommands = { commands -> onAvailableCommands(effectiveWorkDir, commands) },
        )
        currentClient = client
        try {
            val output = client.run(systemPrompt, userInput, resumeSessionId)
            if (cancelRequested.get()) throw AgentCancelledException()
            terminateProcess(process)
            output
        } catch (e: AgentCancelledException) {
            throw e
        } catch (e: Exception) {
            if (cancelRequested.get()) {
                throw AgentCancelledException()
            }
            throw e
        } finally {
            client.cancelPendingApprovals()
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

    protected fun startProcess(agentPath: String, options: AgentRunOptions, workDir: File): Process {
        val command = launchCommand(agentPath, options, workDir)
        log.debug("{} command: {} ({} args)", name, agentPath, command.size)
        val builder = ProcessBuilder(command)
            .directory(workDir)
            .apply { environment()["HOME"] = System.getProperty("user.home") }
        configureAcpProcess(builder, workDir)
        return builder.start()
    }

    protected fun drainStderr(process: Process, threadName: String): Thread = Thread(
        {
            process.errorStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> log.debug("{} stderr: {}", id, line) }
            }
        },
        threadName,
    ).apply {
        isDaemon = true
        start()
    }

    protected fun terminateProcess(process: Process) {
        process.destroy()
        val hasExited = try {
            process.waitFor(3, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!hasExited) process.destroyForcibly()
    }
}
