/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.tooldisplay.ClaudeToolCallDisplays
import io.askimo.core.config.AppConfig
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import kotlinx.serialization.json.JsonObject
import java.io.BufferedWriter
import java.io.File

/**
 * External agent implementation for [Claude Code](https://docs.anthropic.com/en/docs/claude-code).
 *
 * Invocation:
 * ```
 * claude --print --verbose --output-format stream-json --input-format stream-json \
 *   --permission-prompt-tool stdio <mode flags> [--append-system-prompt "<systemPrompt>"] [--resume <id>]
 * ```
 * - `--input-format stream-json` + `--permission-prompt-tool stdio` keep stdin open so Claude asks
 *   Askimo (`control_request` / `can_use_tool`) before an action that needs approval.
 * - Mode flags: Ask and Agent use `--permission-mode default` (Ask also disallows edit and shell
 *   tools), Plan uses `--permission-mode plan`, Autopilot uses `--dangerously-skip-permissions`.
 * - `--append-system-prompt` appends text to Claude's built-in system prompt at the API level,
 *   without touching any files on disk.
 *
 * The user input is written to stdin as a stream-json user message.
 */
class ClaudeAgent : ExternalAgentTemplate() {

    override val log = logger<ClaudeAgent>()

    override val kind = AgentKind.CLAUDE
    override val name = "Claude Code"
    override val installUrl = "https://docs.anthropic.com/en/docs/claude-code"

    override val commands: List<AgentCommand> = listOf(
        AgentCommand(
            name = "/help",
            description = "Show available Claude Code commands",
            usage = "/help",
        ),
        AgentCommand(
            name = "/review",
            description = "Review code in the working directory",
            usage = "/review",
        ),
        AgentCommand(
            name = "/cost",
            description = "Show token usage and cost for this session",
            usage = "/cost",
        ),
        AgentCommand(
            name = "/doctor",
            description = "Check Claude Code installation and configuration",
            usage = "/doctor",
        ),
        AgentCommand(
            name = "/compact",
            description = "Compact conversation history to save tokens",
            usage = "/compact [instructions]",
        ),
    )

    override val configurationCommand = "claude auth login"

    override val configurationHint: String
        get() = LocalizationManager.getString("agents.setup.claude.hint", configurationCommand)

    override val isNativeSkillDiscoverySupported = true

    override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet()

    override val shouldKeepStdinOpen = true

    @Volatile
    private var controlProtocol: ClaudeControlProtocol? = null

    /**
     * Materializes [skill] into `<workDir>/.claude/skills/<folder-name>/` so Claude Code's
     * native "Skills" mechanism can also discover and invoke it — on top of the ambient
     * `--append-system-prompt` injection already done in [run].
     */
    override fun materializeSkill(skill: SkillDefinition, workDir: File): AutoCloseable = materializeSkillFolder(skill, workDir.toPath().resolve(".claude").resolve("skills"))

    override fun resolveAgentPath(): String? = ProcessBuilderExt.which("claude")
    override fun buildCommand(
        agentPath: String,
        systemPrompt: String,
        userInput: String,
        effectiveWorkDir: File,
        resumeSessionId: String?,
        options: AgentRunOptions,
    ): List<String> = buildList {
        add(agentPath)
        add("--print")
        add("--verbose")
        add("--output-format")
        add("stream-json")
        add("--input-format")
        add("stream-json")
        add("--permission-prompt-tool")
        add("stdio")
        when (options.mode) {
            AgentMode.ASK -> {
                add("--permission-mode")
                add("default")
                add("--disallowedTools")
                add(READ_ONLY_DISALLOWED_TOOLS)
            }

            AgentMode.PLAN -> {
                add("--permission-mode")
                add("plan")
                add("--disallowedTools")
                add(PLAN_DISALLOWED_TOOLS)
            }

            AgentMode.AGENT -> {
                add("--permission-mode")
                add("default")
            }

            AgentMode.AUTOPILOT -> add("--dangerously-skip-permissions")
        }
        if (systemPrompt.isNotBlank()) {
            add("--append-system-prompt")
            add(systemPrompt.trim())
        }
        // Claude Code keeps its own conversation transcript per session id; `--resume`
        // continues it instead of Askimo replaying prior turns itself.
        if (!resumeSessionId.isNullOrBlank()) {
            add("--resume")
            add(resumeSessionId)
        }
    }

    override fun writeStdin(
        writer: BufferedWriter,
        systemPrompt: String,
        userInput: String,
        turn: AgentTurnChannel,
    ) {
        if (userInput.isBlank()) {
            turn.endInput()
            return
        }
        writer.write(ClaudeControlProtocol.userMessage(userInput.trim()))
        writer.newLine()
    }

    override fun parseStdoutLine(
        line: String,
        onToken: (String) -> Unit,
        onToolCall: (AgentToolCall) -> Unit,
        onStatus: (String) -> Unit,
        onThinking: (String) -> Unit,
        output: StringBuilder,
        turn: AgentTurnChannel,
    ) {
        val protocol = controlProtocol?.takeIf { it.isFor(turn) }
            ?: ClaudeControlProtocol(turn, onPlan = { plan ->
                val text = if (output.isEmpty()) plan else "\n\n$plan"
                output.append(text)
                onToken(text)
            }).also { controlProtocol = it }
        if (protocol.handle(line)) return
        parseStreamEvent(line, onToken, onToolCall, onStatus, onThinking, output, turn)
    }

    private fun parseStreamEvent(
        line: String,
        onToken: (String) -> Unit,
        onToolCall: (AgentToolCall) -> Unit,
        onStatus: (String) -> Unit,
        onThinking: (String) -> Unit,
        output: StringBuilder,
        turn: AgentTurnChannel,
    ) {
        val event = ClaudeStreamJsonEventParser.parse(line)
        if (event == null) {
            log.debug("claude unparseable line: {}", line)
            return
        }
        log.debug("claude event: type={} line {}", event.type, line)
        when (event.type) {
            "system" -> handleSystemEvent(event.fields, turn, onStatus)
            "assistant" -> handleAssistantEvent(event.fields, onToken, onToolCall, onThinking)
            "user" -> handleUserEvent(event.fields, onStatus)
            "result" -> handleResultEvent(event.fields, turn, output, onToken, onStatus)
        }
    }

    private fun handleSystemEvent(fields: Map<String, Any>, turn: AgentTurnChannel, onStatus: (String) -> Unit) {
        if (fields["subtype"] != "init") return
        val sessionId = fields["session_id"] as? String
        if (!sessionId.isNullOrBlank()) updateExecutionMetadata(sessionId = sessionId)

        val permissionMode = fields["permissionMode"] as? String
        if (turn.mode == AgentMode.AUTOPILOT && permissionMode != null && permissionMode != "bypassPermissions") {
            turn.changeMode(AgentMode.AGENT, LocalizationManager.getString("agents.mode.autopilot.blocked", name))
        }

        val model = fields["model"] as? String
        if (AppConfig.developer.isEnabled && AppConfig.developer.isActive) {
            val toolCount = (fields["tools"] as? String)?.let { ClaudeStreamJsonEventParser.parseArray(it).size }
            val mcpCount = (fields["mcp_servers"] as? String)?.let { ClaudeStreamJsonEventParser.parseArray(it).size }
            val cwd = fields["cwd"] as? String
            onStatus(
                buildString {
                    append("init")
                    model?.let { append(" | model=$it") }
                    permissionMode?.let { append(" | permission=$it") }
                    toolCount?.let { append(" | tools=$it") }
                    mcpCount?.let { append(" | mcp=$it") }
                    cwd?.let { append(" | cwd=$it") }
                },
            )
        } else if (!model.isNullOrBlank()) {
            onStatus("model: $model")
        }
    }

    private fun handleAssistantEvent(
        fields: Map<String, Any>,
        onToken: (String) -> Unit,
        onToolCall: (AgentToolCall) -> Unit,
        onThinking: (String) -> Unit,
    ) {
        for ((type, blockFields, raw) in ClaudeStreamJsonEventParser.extractContentBlocks(fields)) {
            when (type) {
                "text" -> {
                    val text = blockFields["text"] as? String ?: continue
                    if (text.isNotBlank()) onToken(text)
                }

                "tool_use" -> {
                    val toolName = blockFields["name"] as? String ?: "tool"
                    val input = raw["input"] as? JsonObject
                    onToolCall(
                        AgentToolCall(
                            name = toolName,
                            rawInput = input?.toString(),
                            display = ClaudeToolCallDisplays.from(toolName, input),
                        ),
                    )
                }

                "thinking" -> {
                    val thinking = blockFields["thinking"] as? String
                    if (thinking.isNullOrBlank()) continue
                    log.debug("claude thinking: {}", thinking.take(200))
                    onThinking(thinking)
                }
            }
        }
    }

    private fun handleUserEvent(fields: Map<String, Any>, onStatus: (String) -> Unit) {
        when (val toolResult = ClaudeStreamJsonEventParser.extractToolUseResult(fields)) {
            is Map<*, *> -> {
                val opType = toolResult["type"] as? String
                val filePath = toolResult["filePath"] as? String
                if (opType != null && filePath != null) {
                    val shortPath = filePath.substringAfterLast("/")
                    onStatus("✓ $opType: $shortPath")
                }
            }

            is String -> log.debug("claude tool_use_result: {}", toolResult.take(200))
        }
    }

    private fun handleResultEvent(
        fields: Map<String, Any>,
        turn: AgentTurnChannel,
        output: StringBuilder,
        onToken: (String) -> Unit,
        onStatus: (String) -> Unit,
    ) {
        turn.endInput()
        val subtype = fields["subtype"] as? String
        val isError = fields["is_error"] as? Boolean == true
        val result = fields["result"] as? String
        if (isError) {
            val errMsg = result?.takeIf { it.isNotBlank() } ?: "Claude Code reported an error"
            onStatus("result: error | $errMsg")
            reportResultError(errMsg)
            return
        }
        if (subtype == "success") {
            if (!result.isNullOrBlank()) {
                output.append(result)
                onToken(result)
            }
            @Suppress("UNCHECKED_CAST")
            val usageMap = fields["usage"] as? Map<String, Any>
            updateExecutionUsage(AgentUsageExtractor.extract(fields, usageMap))
        }
    }

    private companion object {
        const val READ_ONLY_DISALLOWED_TOOLS = "Edit,Write,MultiEdit,NotebookEdit,Bash"

        /** Plan mode already blocks edits; Write stays available for Claude's own plan file. */
        const val PLAN_DISALLOWED_TOOLS = "NotebookEdit,Bash"
    }
}
