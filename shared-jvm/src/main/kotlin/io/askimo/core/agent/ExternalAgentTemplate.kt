/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.logging.Logger
import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Template base class for external CLI agents implementing the standard execution flow:
 * 1. Build command (agent-specific)
 * 2. Start process with environment setup
 * 3. Write stdin (agent-specific)
 * 4. Drain stderr in background
 * 5. Parse stdout (agent-specific)
 * 6. Handle completion and errors
 *
 * Subclasses override [buildCommand], [writeStdin], and [parseStdoutLine] to customize behavior.
 * Agents using a different bidirectional transport may override [run] and [cancel] instead.
 * This ensures all agents follow consistent patterns for:
 * - Error logging and handling
 * - Process IO management
 * - Stderr capturing
 * - Exit code validation
 *
 * Each subclass should define its own logger:
 * ```kotlin
 * private val log = logger<YourAgent>()
 * ```
 */
abstract class ExternalAgentTemplate : ExternalAgent {

    final override val id: String
        get() = kind.id

    @Volatile
    private var executionSessionId: String? = null

    @Volatile
    private var executionUsage: AgentUsage? = null

    @Volatile
    private var resultErrorMessage: String? = null

    /** The OS process for the run currently in flight, if any — see [cancel]. */
    @Volatile
    private var currentProcess: Process? = null

    /**
     * Set by [cancel] before killing [currentProcess], so [run] can distinguish this from a
     * genuine process failure. Uses [AtomicBoolean] so [run]'s capture-then-clear on start is
     * an atomic read-and-clear, not two racy steps that could drop a concurrent cancel().
     */
    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var activeRunCancellation: AgentRunCancellation? = null

    override val lastExecutionSessionId: String?
        get() = executionSessionId

    override val lastExecutionUsage: AgentUsage?
        get() = executionUsage

    /**
     * Subclasses should define their own logger instance.
     * Example: `override val log = logger<CursorAgent>()`
     */
    protected abstract val log: Logger

    /**
     * Resolves the agent binary path from PATH.
     * Must be implemented by subclasses to provide the binary location.
     */
    protected abstract fun resolveAgentPath(): String?

    /**
     * Builds the command-line arguments for this agent.
     * Subclasses compose the full command with agent-specific flags and options.
     *
     * @param agentPath       The resolved binary path (from [resolveAgentPath]).
     * @param systemPrompt    The skill's system prompt content.
     * @param userInput       The user's runtime input (may be blank).
     * @param effectiveWorkDir Directory the agent process runs in.
     * @param resumeSessionId Native session id to resume (from a prior [lastExecutionSessionId]),
     *                        or `null` to start a fresh conversation. Agents that expose a
     *                        native resume flag (e.g. `--resume <id>`) should append it here;
     *                        agents with no such mechanism can ignore this parameter — the
     *                        default no-op override does exactly that.
     * @return List of command arguments to pass to ProcessBuilder.
     */
    protected open fun buildCommand(
        agentPath: String,
        systemPrompt: String,
        userInput: String,
        effectiveWorkDir: File,
        resumeSessionId: String?,
    ): List<String> = error("$name must override buildCommand() or run()")

    /**
     * Mode-aware variant of [buildCommand]. Agents that enforce modes with launch flags override
     * this one; the default ignores [options] and delegates to the legacy overload.
     */
    protected open fun buildCommand(
        agentPath: String,
        systemPrompt: String,
        userInput: String,
        effectiveWorkDir: File,
        resumeSessionId: String?,
        options: AgentRunOptions,
    ): List<String> = buildCommand(agentPath, systemPrompt, userInput, effectiveWorkDir, resumeSessionId)

    /**
     * `true` for agents that talk to Askimo over stdin during the turn (e.g. to answer
     * permission requests). stdin then stays open after [writeStdin] until the agent calls
     * [AgentTurnChannel.endInput] or the process exits.
     */
    protected open val shouldKeepStdinOpen: Boolean get() = false

    /**
     * Allows subclasses to customize process settings before start
     * (e.g., injecting API keys, custom env vars, trust setup).
     */
    protected open fun configureProcess(
        builder: ProcessBuilderExt,
        requestedWorkDir: File?,
        effectiveWorkDir: File,
        systemPrompt: String,
        userInput: String,
    ) {
        // Default: no-op
    }

    /**
     * Writes input to the process stdin if needed.
     * Called before stdout is read; the stream is closed automatically after this returns.
     *
     * Default implementation: no-op (agent receives all input via CLI flags).
     * Override to write systemPrompt/userInput to stdin for agents that use stdin.
     *
     * @param writer      BufferedWriter for process.outputStream (stdin).
     * @param systemPrompt The skill's system prompt content.
     * @param userInput   The user's runtime input (may be blank).
     */
    protected open fun writeStdin(
        writer: BufferedWriter,
        systemPrompt: String,
        userInput: String,
    ) {
        // Default: nothing written to stdin
    }

    /**
     * Turn-aware variant of [writeStdin]. Agents with [shouldKeepStdinOpen] write their first message
     * through [turn] ([AgentTurnChannel.send]) instead of [writer]. Defaults to the legacy overload.
     */
    protected open fun writeStdin(
        writer: BufferedWriter,
        systemPrompt: String,
        userInput: String,
        turn: AgentTurnChannel,
    ) {
        writeStdin(writer, systemPrompt, userInput)
    }

    /**
     * Parses a single line from process stdout.
     * Called for each non-blank line as it arrives.
     * Should call [onToken] to stream response text, [onToolCall] when the agent actually
     * invokes a tool, and [onStatus] for non-tool lifecycle/status updates.
     *
     * @param line      A non-blank line from stdout.
     * @param onToken   Callback to emit response text tokens.
     * @param onToolCall Callback to emit a discrete tool invocation (see [AgentToolCall]).
     * @param onStatus  Callback to emit non-tool status messages (e.g. session init, run summary).
     * @param onThinking Callback to emit thinking messages (e.g. "thinking...").
     * @param output    StringBuilder accumulating all processed output (append final result).
     */
    protected open fun parseStdoutLine(
        line: String,
        onToken: (String) -> Unit,
        onToolCall: (AgentToolCall) -> Unit,
        onStatus: (String) -> Unit,
        onThinking: (String) -> Unit,
        output: StringBuilder,
    ) {
        error("$name must override parseStdoutLine() or run()")
    }

    /**
     * Turn-aware variant of [parseStdoutLine] for agents that answer the process during the turn
     * (permission requests) through [turn]. Defaults to the legacy overload.
     */
    protected open fun parseStdoutLine(
        line: String,
        onToken: (String) -> Unit,
        onToolCall: (AgentToolCall) -> Unit,
        onStatus: (String) -> Unit,
        onThinking: (String) -> Unit,
        output: StringBuilder,
        turn: AgentTurnChannel,
    ) {
        parseStdoutLine(line, onToken, onToolCall, onStatus, onThinking, output)
    }

    /**
     * Called for each stderr line.
     * Subclasses can surface selected lines to UI status via [onStatus].
     */
    protected open fun onStderrLine(line: String, onStatus: (String) -> Unit) {
        // Default: no-op
    }

    /**
     * Allows subclasses to strip noisy stderr lines before error reporting.
     */
    protected open fun filterErrorStderr(stderr: String): String = stderr.trim()

    /**
     * Materializes [skill] into an agent's own native, workspace-scoped skill folder under
     * [skillsRootDir] (e.g. `<workDir>/.claude/skills/` for Claude Code) by **copying** the
     * skill's entire source folder (SKILL.md + supplemental files, excluding `.git`) as-is.
     * The destination folder name is [SkillDefinition.slug] — a sanitized, category-qualified
     * identifier, not just the skill's leaf folder name — so two skills that happen to share
     * a leaf folder name (e.g. imported from different packs) never collide once materialized.
     *
     * Use this for agents whose skill-discovery mechanism doesn't reliably support (or hasn't
     * been verified to support) symbolic links — see [materializeSkillSymlink] for a cheaper
     * alternative when the target agent is confirmed to follow symlinks.
     *
     * If a folder with the same name already exists under [skillsRootDir] (e.g. the user's own
     * project skill), it is left untouched and nothing is deleted on cleanup — we never want to
     * clobber user-owned files.
     */
    protected fun materializeSkillFolder(skill: SkillDefinition, skillsRootDir: Path): AutoCloseable = runCatching {
        copySkillFolder(skill, skillsRootDir)
    }.onFailure { e ->
        log.warn("Failed to materialize skill '{}': {}", skill.name, e.message, e)
    }.getOrElse { AutoCloseable {} }

    /** Does the work of [materializeSkillFolder]; I/O failures propagate to its caller. */
    private fun copySkillFolder(skill: SkillDefinition, skillsRootDir: Path): AutoCloseable {
        val sourceDir = skill.absolutePath.parent
        if (sourceDir == null || !Files.isDirectory(sourceDir)) {
            log.warn(
                "Skipping materialization of skill '{}': source folder missing/invalid (absolutePath={}, resolvedParent={})",
                skill.name,
                skill.absolutePath,
                sourceDir,
            )
            return AutoCloseable {}
        }

        val folderName = skill.slug
        val targetDir = skillsRootDir.resolve(folderName)
        log.debug(
            "Materializing skill '{}' (slug={}) from {} into {}",
            skill.name,
            folderName,
            sourceDir,
            targetDir,
        )

        if (Files.exists(targetDir)) {
            log.debug("Skill '{}' already present at {} — leaving as-is", folderName, targetDir)
            return AutoCloseable {}
        }

        Files.createDirectories(targetDir)
        var copiedCount = 0
        Files.walk(sourceDir).use { stream ->
            stream
                .filter { Files.isRegularFile(it) }
                .filter { path -> path.none { seg -> seg.toString() == ".git" } }
                .forEach { src ->
                    val relPath = sourceDir.relativize(src)
                    // Anchor the entry-point decision to the *specific* file SkillRepository
                    // already resolved as canonical (skill.absolutePath), not just a case-
                    // insensitive filename match — on a case-sensitive filesystem a folder can
                    // contain both `skill.md` and `SKILL.md`, and matching by name alone would
                    // let both race into the same `targetDir/SKILL.md` destination, with
                    // whichever Files.walk() visits last silently winning (nondeterministic,
                    // and possibly different from what the repository/UI consider the skill's
                    // actual content).
                    val isCanonicalEntryPoint = relPath.parent == null && src == skill.absolutePath
                    val isDuplicateEntryVariant = !isCanonicalEntryPoint &&
                        relPath.parent == null &&
                        relPath.fileName.toString().equals(SkillDefinition.SKILL_ENTRY, ignoreCase = true)
                    if (isDuplicateEntryVariant) {
                        // A second, non-canonical case-variant of the entry file (e.g. a stray
                        // `skill.md` alongside the real `SKILL.md`) — skip it entirely rather
                        // than let it clobber or race with the canonical copy below.
                        log.warn(
                            "Skipping duplicate entry-point variant '{}' for skill '{}' — canonical entry is {}",
                            src,
                            skill.name,
                            skill.absolutePath,
                        )
                    } else {
                        val dest = if (isCanonicalEntryPoint) {
                            targetDir.resolve(SkillDefinition.SKILL_ENTRY)
                        } else {
                            targetDir.resolve(relPath)
                        }
                        Files.createDirectories(dest.parent)
                        Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING)
                        copiedCount++
                    }
                }
        }
        // The agent's native discovery mechanism (Claude/Copilot) requires a file
        // named `SKILL.md` (case-insensitive) directly inside the materialized folder — log a
        // warning if it's missing so a silent no-op discovery failure is easy to diagnose from
        // logs alone, without needing to inspect the filesystem by hand.
        val hasEntryPoint = Files.list(targetDir).use { s ->
            s.anyMatch { it.fileName.toString().equals(SkillDefinition.SKILL_ENTRY, ignoreCase = true) }
        }
        if (!hasEntryPoint) {
            log.warn(
                "Materialized skill '{}' at {} has no SKILL.md entry point ({} files copied) — " +
                    "the target agent's native skill discovery will not recognize it",
                folderName,
                targetDir,
                copiedCount,
            )
        }
        log.debug("Materialized skill '{}' into {} ({} files copied)", folderName, targetDir, copiedCount)

        return AutoCloseable {
            runCatching {
                Files.walk(targetDir).use { s -> s.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
                log.debug("Cleaned up materialized skill at {}", targetDir)
            }.onFailure { e -> log.warn("Failed to clean up materialized skill at {}: {}", targetDir, e.message) }
        }
    }

    /**
     * Materializes [skill] into an agent's own native, workspace-scoped skill folder under
     * [skillsRootDir] (e.g. `<workDir>/.agents/skills/`) by creating a single
     * **symbolic link** pointing at the skill's own source folder, instead of copying files.
     * The destination link name is [SkillDefinition.slug] — a sanitized, category-qualified
     * identifier, not just the skill's leaf folder name — so two skills that happen to share
     * a leaf folder name (e.g. imported from different packs) never collide once materialized.
     * Cheaper than [materializeSkillFolder] (no file copying, cleanup is a single link
     * deletion) — only use this once the target agent is confirmed to follow symlinks when
     * discovering skills.
     *
     * If a folder or link with the same name already exists under [skillsRootDir] (e.g. the
     * user's own project skill), it is left untouched and nothing is deleted on cleanup — we
     * never want to clobber user-owned files.
     */
    protected fun materializeSkillSymlink(skill: SkillDefinition, skillsRootDir: Path): AutoCloseable = runCatching {
        symlinkSkillFolder(skill, skillsRootDir)
    }.onFailure { e ->
        log.warn("Failed to symlink skill '{}': {}", skill.name, e.message)
    }.getOrElse { AutoCloseable {} }

    /** Does the work of [materializeSkillSymlink]; I/O failures propagate to its caller. */
    private fun symlinkSkillFolder(skill: SkillDefinition, skillsRootDir: Path): AutoCloseable {
        val sourceDir = skill.absolutePath.parent
        if (sourceDir == null || !Files.isDirectory(sourceDir)) return AutoCloseable {}

        val folderName = skill.slug
        val linkPath = skillsRootDir.resolve(folderName)

        if (Files.exists(linkPath, LinkOption.NOFOLLOW_LINKS)) {
            log.debug("Skill '{}' already present at {} — leaving as-is", folderName, linkPath)
            return AutoCloseable {}
        }

        Files.createDirectories(skillsRootDir)
        Files.createSymbolicLink(linkPath, sourceDir)
        log.debug("Symlinked skill '{}' -> {} at {}", folderName, sourceDir, linkPath)

        return AutoCloseable {
            runCatching {
                Files.deleteIfExists(linkPath)
                log.debug("Removed symlinked skill at {}", linkPath)
            }.onFailure { e -> log.warn("Failed to remove symlinked skill at {}: {}", linkPath, e.message) }
        }
    }

    /**
     * Called when process exits with a non-zero exit code.
     * Subclasses can override to provide richer error context or custom logging.
     *
     * Default: logs a standard warning message.
     *
     * @param exitCode The non-zero exit code.
     * @param stderr   All captured stderr output.
     */
    protected open fun onProcessError(exitCode: Int, stderr: String) {
        val errMsg = stderr.trim()
        log.warn("{} exited with code {} — stderr: {}", id, exitCode, errMsg)
    }

    /**
     * Updates metadata captured for the current execution.
     * Subclasses call this while parsing stdout events.
     */
    protected fun updateExecutionMetadata(
        sessionId: String? = executionSessionId,
    ) {
        executionSessionId = sessionId
    }

    /**
     * Subclasses call this from within [parseStdoutLine] once the agent's stream reports
     * token usage / duration for the run (typically on its final `"result"` event).
     * See [AgentUsageExtractor] for a shared, defensive field-extraction helper.
     */
    protected fun updateExecutionUsage(usage: AgentUsage?) {
        executionUsage = usage
    }

    /**
     * Subclasses call this from within [parseStdoutLine] when the agent's own stream
     * reports an application-level failure (e.g. "Not logged in · Please run /login")
     * even though the OS process exits with code 0. Without this, such messages would
     * silently be treated as a normal successful response and shown to the user as if
     * the run succeeded.
     *
     * Once set, [run] converts the outcome to a [Result.failure] carrying [message].
     */
    protected fun reportResultError(message: String) {
        resultErrorMessage = message
    }

    override fun isBinaryAvailable(): Boolean {
        val path = resolveAgentPath()
        val wasFound = path != null
        if (wasFound) {
            log.debug("{} binary found on PATH: {}", name, path)
        } else {
            log.debug("{} binary not found on PATH", name)
        }
        return wasFound
    }

    /**
     * Shared termination sequence used by both [cancel] and the early-cancellation check in
     * [run]: gracefully first (`Process.destroy()` — `SIGTERM` on Unix), giving the process up
     * to 3 seconds to exit on its own so any child processes it spawned (shell commands, etc.)
     * can clean up, then forcibly (`Process.destroyForcibly()` — `SIGKILL`) if it's still alive.
     */
    private fun terminateProcess(process: Process) {
        process.destroy()
        val hasExitedInTime = try {
            process.waitFor(3, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!hasExitedInTime) {
            log.debug("{} did not exit after destroy(); escalating to destroyForcibly()", id)
            process.destroyForcibly()
        }
    }

    /**
     * Requests termination of the run currently in flight, if any. Sets [cancelRequested]
     * unconditionally *before* looking at [currentProcess] — not only so [run] reports
     * [AgentCancelledException] instead of a generic "exited with code N" error, but so a Stop
     * click landing in the brief window between [run] starting the OS process and assigning it
     * to [currentProcess] is still honored: [run] checks [cancelRequested] again immediately
     * after that assignment and terminates the process itself if this method ran too early to
     * see it. No-op (beyond recording intent) if nothing is currently tracked.
     */
    open override fun cancel() {
        cancelRequested.set(true)
        activeRunCancellation?.cancel()
        val process = currentProcess ?: return
        if (!process.isAlive) return
        log.debug("Cancel requested for {} (pid={})", id, runCatching { process.pid() }.getOrNull())
        terminateProcess(process)
    }

    open override fun cancel(cancellation: AgentRunCancellation) {
        cancellation.cancel()
        if (activeRunCancellation !== cancellation) return
        cancelRequested.set(true)
        val process = currentProcess ?: return
        if (!process.isAlive) return
        log.debug("Cancel requested for {} run (pid={})", id, runCatching { process.pid() }.getOrNull())
        terminateProcess(process)
    }

    open override fun run(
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
        activeRunCancellation = options.cancellation
        try {
            executeTrackedRun(
                systemPrompt,
                userInput,
                workDir,
                resumeSessionId,
                onToken,
                onToolCall,
                onStatus,
                onThinking,
                onApprovalRequest,
                options,
                onModeChanged,
            )
        } finally {
            if (activeRunCancellation === options.cancellation) activeRunCancellation = null
        }
    }.onFailure { e ->
        if (e is AgentCancelledException) {
            log.debug("{} run cancelled: {}", name, e.message)
        } else {
            log.error("{} run failed: {}", name, e.message, e)
        }
    }

    private fun executeTrackedRun(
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
    ): String {
        val agentPath = resolveAgentPath() ?: error("$name binary not found on PATH")
        val effectiveWorkDir = workDir ?: File(System.getProperty("user.home"))
        // Seed with resumeSessionId (if any) so lastExecutionSessionId still reflects the
        // conversation we're continuing even if this agent's CLI doesn't re-emit an id on
        // resume. A captured id emitted during this run (via updateExecutionMetadata) overrides it.
        updateExecutionMetadata(sessionId = resumeSessionId)
        resultErrorMessage = null
        executionUsage = null
        if (options.cancellation.isCancelled) throw AgentCancelledException()
        // Capture-then-clear instead of a plain reset: a Stop click can land before this run()
        // call is reached (e.g. while skills are still being materialized). getAndSet(false)
        // does this atomically so a concurrent cancel() can't be clobbered by our own clear.
        val isCancelledBeforeStart = cancelRequested.getAndSet(false)
        if (isCancelledBeforeStart) {
            log.debug("{} cancel() was requested before this run started; aborting immediately", id)
            throw AgentCancelledException()
        }

        val process = startProcess(agentPath, systemPrompt, userInput, workDir, effectiveWorkDir, resumeSessionId, options)
        currentProcess = process
        // Honor a Stop click that landed in the tiny window between start() above and this
        // assignment — cancel() would have set cancelRequested but found currentProcess still
        // null/stale, so it couldn't terminate this process itself.
        if (cancelRequested.get()) {
            log.debug("{} cancel() was requested before process tracking began; terminating immediately", id)
            terminateProcess(process)
        }

        val turn = AgentTurnChannel(
            agentName = name,
            workDir = effectiveWorkDir,
            options = options,
            onApprovalRequest = onApprovalRequest,
            onStatus = onStatus,
            onModeChanged = onModeChanged,
            writer = process.outputStream.bufferedWriter(),
        )

        return try {
            val io = ProcessIoState()
            val stderrThread = startStderrReader(process, io, onStatus)
            val stdinThread = startStdinWriter(process, turn, io, systemPrompt, userInput)

            // Parse stdout — runs on calling thread while stdin is written concurrently.
            // If cancel() destroys the process mid-read, this loop simply ends (stream closes)
            // rather than throwing — the cancelRequested check below is what reports it.
            val output = StringBuilder()
            process.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = readStdoutLine(reader) ?: break
                    if (line.isNotBlank()) {
                        parseStdoutLine(line, onToken, onToolCall, onStatus, onThinking, output, turn)
                    }
                }
            }
            turn.close()

            // Wait for stdin to finish (it is almost always done by the time stdout is drained).
            stdinThread.join(5_000)

            val exitCode = process.waitFor()
            stderrThread.join(2_000)
            checkProcessResult(exitCode, io)
            output.toString().trimEnd()
        } finally {
            turn.close()
            currentProcess = null
            cancelRequested.set(false)
        }
    }

    private class ProcessIoState {
        val stderrOutput = StringBuilder()
        var stdinWriteError: IOException? = null
    }

    private fun readStdoutLine(reader: BufferedReader): String? = try {
        reader.readLine()
    } catch (e: IOException) {
        if (!cancelRequested.get()) throw e
        null
    }

    private fun startProcess(
        agentPath: String,
        systemPrompt: String,
        userInput: String,
        workDir: File?,
        effectiveWorkDir: File,
        resumeSessionId: String?,
        options: AgentRunOptions,
    ): Process {
        log.debug(
            "Starting {} for skill execution ({} chars systemPrompt, workDir={}, resume={})",
            name,
            systemPrompt.length,
            effectiveWorkDir,
            resumeSessionId != null,
        )
        val cmd = buildCommand(agentPath, systemPrompt, userInput, effectiveWorkDir, resumeSessionId, options)
        log.debug("{} command: {} ({} args)", name, agentPath, cmd.size)
        val processBuilder = ProcessBuilderExt(*cmd.toTypedArray()).apply {
            effectiveWorkDir.mkdirs()
            directory(effectiveWorkDir)
            environment()["HOME"] = System.getProperty("user.home")
        }
        configureProcess(processBuilder, workDir, effectiveWorkDir, systemPrompt, userInput)
        return processBuilder.start()
    }

    private fun startStderrReader(process: Process, io: ProcessIoState, onStatus: (String) -> Unit): Thread = Thread {
        process.errorStream.bufferedReader().forEachLine { line ->
            log.debug("{} stderr: {}", id, line)
            io.stderrOutput.appendLine(line)
            onStderrLine(line, onStatus)
        }
    }.also { thread ->
        thread.isDaemon = true
        thread.start()
    }

    private fun startStdinWriter(
        process: Process,
        turn: AgentTurnChannel,
        io: ProcessIoState,
        systemPrompt: String,
        userInput: String,
    ): Thread = Thread {
        try {
            turn.writeInitial { writer -> writeStdin(writer, systemPrompt, userInput, turn) }
            if (!shouldKeepStdinOpen) turn.endInput()
        } catch (e: IOException) {
            turn.endInput()
            io.stdinWriteError = e
            val isStillRunning = process.isAlive
            val exitCode = if (!isStillRunning) process.exitValue() else -1
            val errMsg = io.stderrOutput.toString().trim()
            log.debug(
                "Deferred stdin write error for {} (exit code: {}, running: {}): {} — stderr: {}",
                id,
                exitCode,
                isStillRunning,
                e.message,
                errMsg,
            )
        }
    }.also { thread ->
        thread.isDaemon = true
        thread.name = "$id-stdin"
        thread.start()
    }

    private fun checkProcessResult(exitCode: Int, io: ProcessIoState) {
        if (cancelRequested.get()) {
            log.debug("{} run cancelled by user (exit code {})", id, exitCode)
            throw AgentCancelledException()
        }
        resultErrorMessage?.let { errMsg -> error(errMsg) }
        if (exitCode != 0) {
            val errMsg = buildString {
                val stderr = filterErrorStderr(io.stderrOutput.toString())
                if (stderr.isNotBlank()) append(stderr)
                io.stdinWriteError?.message?.takeIf { it.isNotBlank() }?.let { writeErr ->
                    if (isNotEmpty()) append("\n")
                    append("stdin write error: ")
                    append(writeErr)
                }
            }.trim()
            onProcessError(exitCode, errMsg)
            error("$name exited with code $exitCode${if (errMsg.isNotBlank()) ": $errMsg" else ""}")
        }
        io.stdinWriteError?.let { error ->
            log.debug("Ignoring stdin write error for {} because process exited successfully: {}", id, error.message)
        }
    }
}

/**
 * The live side of one [ExternalAgentTemplate] turn: lets an agent answer its process on stdin
 * while stdout is still streaming (permission replies), and carries the turn's mode, gate and
 * callbacks to the parsing hooks. Pending approval cards are denied when the turn ends.
 */
class AgentTurnChannel internal constructor(
    val agentName: String,
    val workDir: File,
    val options: AgentRunOptions,
    val onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
    val onStatus: (String) -> Unit,
    private val onModeChanged: (mode: AgentMode, reason: String?) -> Unit,
    private val writer: BufferedWriter,
) {
    private val lock = Any()
    private val pendingApprovals = mutableListOf<AgentApprovalRequest>()

    @Volatile
    private var isInputClosed = false

    /** The mode this turn actually runs in — may drop to a safer mode via [changeMode]. */
    @Volatile
    var mode: AgentMode = options.mode
        private set

    val permissionGate: AgentPermissionGate get() = options.permissionGate

    /** Records that the agent runs in [newMode] instead of the requested mode and tells the caller. */
    fun changeMode(newMode: AgentMode, reason: String?) {
        if (newMode == mode) return
        mode = newMode
        onModeChanged(newMode, reason)
    }

    internal fun writeInitial(block: (BufferedWriter) -> Unit) {
        synchronized(lock) {
            if (isInputClosed) return
            block(writer)
            writer.flush()
        }
    }

    /** Writes [line] plus a newline to stdin. Ignored once input is closed or the process is gone. */
    fun send(line: String) {
        synchronized(lock) {
            if (isInputClosed) return
            try {
                writer.write(line)
                writer.newLine()
                writer.flush()
            } catch (e: IOException) {
                log.debug("{}: could not write to stdin: {}", agentName, e.message)
            }
        }
    }

    /** Closes stdin so the agent process can finish. Safe to call more than once. */
    fun endInput() {
        synchronized(lock) {
            if (isInputClosed) return
            isInputClosed = true
            val _ = runCatching { writer.close() }
        }
    }

    /**
     * Routes [request] through the gate (see [AgentPermissionGate.handle]) and tracks the card,
     * if any, so it is denied when the turn ends.
     */
    fun requestPermission(
        request: AgentToolRequest,
        requestId: String,
        respond: (allowed: Boolean, denyMessage: String?) -> Unit,
    ): AgentApprovalRequest? {
        val approval = permissionGate.handle(mode, request, requestId, agentName, onApprovalRequest, onStatus, respond)
        if (approval != null && !approval.isResolved) synchronized(pendingApprovals) { pendingApprovals += approval }
        return approval
    }

    /** Denies every card still waiting for the user and closes stdin. */
    internal fun close() {
        val pending = synchronized(pendingApprovals) { pendingApprovals.toList().also { pendingApprovals.clear() } }
        pending.forEach { approval -> approval.resolve(AgentPermissionGate.ACTION_DENY) }
        endInput()
    }

    private companion object {
        private val log = logger<AgentTurnChannel>()
    }
}
