/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import io.askimo.core.agent.domain.AgentKind
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * External agent implementation for [Goose](https://goose-docs.ai), run over the Agent Client
 * Protocol (`goose acp`).
 *
 * Goose owns the AI provider, model and session storage (`goose configure`). Ask, Plan and Agent
 * put the session in Goose's `approve` mode, so every tool call reaches Askimo's permission gate;
 * Autopilot uses Goose's `auto` mode. Goose has no file-reading tool and reads files through its
 * shell tool, so shell commands that only read ([ReadOnlyShellCommands]) count as reads, which
 * Ask and Plan allow.
 */
class GooseAgent : AcpExternalAgent() {

    override val log = logger<GooseAgent>()

    override val kind = AgentKind.GOOSE
    override val name = "Goose"
    override val installUrl = "https://goose-docs.ai/docs/getting-started/installation"

    override val configurationHint = "Run 'goose configure' in a terminal to choose an AI provider and model, then return here."

    override val configurationCommand = "goose configure"

    override val isNativeSkillDiscoverySupported = true

    override val supportedModes: Set<AgentMode> = AgentMode.entries.toSet()

    override fun modeInstructions(mode: AgentMode): String {
        val instructions = AgentModeInstructions.forMode(mode)
        return if (mode.isReadOnly) "$instructions $READ_ONLY_SHELL_TEXT" else instructions
    }

    override fun materializeSkill(skill: SkillDefinition, workDir: File): AutoCloseable = materializeSkillFolder(skill, workDir.toPath().resolve(".agents").resolve("skills"))

    override fun resolveAgentPath(): String? = ProcessBuilderExt.which("goose")

    override fun launchCommand(agentPath: String, options: AgentRunOptions, workDir: File): List<String> = listOf(agentPath, "acp")

    override fun acpProfile(options: AgentRunOptions, workDir: File): AcpAgentProfile = ACP_PROFILE

    /** Goose runs the tools its own settings always allow without asking, so Askimo couldn't approve or deny them. */
    override fun beforeRun(userInput: String, workDir: File, options: AgentRunOptions) {
        if (options.mode == AgentMode.AUTOPILOT) return
        val permissionFile = configDir(System.getenv(), System.getProperty("user.home"), isWindows())
            ?.resolve(PERMISSION_FILE)
            ?: return
        val unasked = toolsRunWithoutAsking(permissionFile)
        check(unasked.isEmpty()) {
            "Goose is set to always allow ${unasked.joinToString()} (in $permissionFile), so Askimo cannot ask before " +
                "${if (unasked.size == 1) "it runs" else "they run"} in ${options.mode.name.lowercase()} mode. " +
                "Remove ${if (unasked.size == 1) "it" else "them"} from 'always_allow' under 'user' in that file, or use Autopilot."
        }
    }

    private fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    internal companion object {
        private const val TITLE_DETAIL_SEPARATOR = " · "
        private const val TITLE_EXTENSION_SEPARATOR = ": "
        private const val PERMISSION_FILE = "permission.yaml"
        private val READ_KINDS = setOf("read", "think")
        private val yaml by lazy { ObjectMapper(YAMLFactory()) }

        private val READ_ONLY_SHELL_TEXT = "Goose has no file-reading tool, so in this mode you may use the shell tool " +
            "to read, with only these commands: ${(ReadOnlyShellCommands.PROGRAMS - "git").joinToString()}, and git " +
            "${ReadOnlyShellCommands.GIT_SUBCOMMANDS.joinToString("/")}. Do not redirect output (except to /dev/null) " +
            "or use command substitution; any other command will be denied."

        val ACP_PROFILE = AcpAgentProfile(
            agentName = "Goose",
            nativeModes = mapOf(
                AgentMode.ASK to "approve",
                AgentMode.PLAN to "approve",
                AgentMode.AGENT to "approve",
                AgentMode.AUTOPILOT to "auto",
            ),
            shouldCreateSessionWhenLoadFails = true,
            toolIdentity = ::toolIdentity,
        )

        /**
         * Goose sends every tool call as kind `other`; the tool name tells what it does. Shell
         * commands that only read count as reads. Tools that are not mapped here (MCP extensions,
         * subagents, extension management) stay `other`.
         */
        fun toolIdentity(toolCall: JsonObject): AcpToolIdentity? {
            val name = toolName(toolCall) ?: return null
            return AcpToolIdentity(name, kindOf(name, toolCall["rawInput"] as? JsonObject))
        }

        private fun kindOf(name: String, input: JsonObject?): String = when (name) {
            "developer__write", "developer__edit" -> "edit"

            "developer__shell" -> if (ReadOnlyShellCommands.isReadOnly(input?.get("command").text())) "read" else "execute"

            "developer__tree", "analyze__analyze", "summon__load" -> "read"

            "developer__read_image" -> {
                val source = input?.get("source").text().orEmpty()
                if (source.startsWith("http://") || source.startsWith("https://")) "fetch" else "read"
            }

            "todo__todo_write" -> "think"

            else -> "other"
        }

        /**
         * Goose's config directory, resolved as Goose does: `$GOOSE_PATH_ROOT/config`, else
         * `%APPDATA%\Block\goose\config` on Windows, else `$XDG_CONFIG_HOME/goose` or `~/.config/goose`.
         */
        internal fun configDir(env: Map<String, String>, home: String, isWindows: Boolean): Path? = try {
            val root = env["GOOSE_PATH_ROOT"]?.let(Path::of)?.takeIf { it.isAbsolute }
            when {
                root != null -> root.resolve("config")
                isWindows -> env["APPDATA"]?.let { Path.of(it, "Block", "goose", "config") }
                else -> (env["XDG_CONFIG_HOME"]?.let(Path::of)?.takeIf { it.isAbsolute } ?: Path.of(home, ".config")).resolve("goose")
            }
        } catch (_: InvalidPathException) {
            null
        }

        /** Tools in [permissionFile]'s `user.always_allow` that do more than read; Goose runs them without asking. */
        internal fun toolsRunWithoutAsking(permissionFile: Path): List<String> {
            if (!Files.isRegularFile(permissionFile)) return emptyList()
            // Goose refuses to start with a file it can't parse, so there is nothing to check then.
            val root = runCatching { yaml.readTree(permissionFile.toFile()) }.getOrNull() ?: return emptyList()
            return root.path("user").path("always_allow")
                .mapNotNull { it.textValue() }
                .filter { kindOf(it, input = null) !in READ_KINDS }
        }

        /**
         * `<extension>__<tool>`: from `_meta.goose.toolCall.toolName` on `tool_call` updates, or
         * from the title of a permission request, which Goose always builds as
         * `<extension>: <tool> · <detail>` with `_` in names shown as spaces.
         */
        private fun toolName(toolCall: JsonObject): String? {
            val goose = (toolCall["_meta"] as? JsonObject)?.get("goose") as? JsonObject
            val gooseToolCall = goose?.get("toolCall") as? JsonObject
            gooseToolCall?.get("toolName").text()?.let { return it }

            val title = toolCall["title"].text() ?: return null
            val label = title.substringBefore(TITLE_DETAIL_SEPARATOR).trim()
            val extension = label.substringBefore(TITLE_EXTENSION_SEPARATOR, missingDelimiterValue = "")
            val tool = label.substringAfter(TITLE_EXTENSION_SEPARATOR).replace(' ', '_')
            if (tool.isEmpty()) return null
            return if (extension.isEmpty()) tool else "${extension.replace(' ', '_')}__$tool"
        }

        private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
