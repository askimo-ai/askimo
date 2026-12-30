/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
import java.io.File
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** What a tool call does, independent of the agent that asks for it. */
enum class ToolCategory {
    READ,
    EDIT,
    EXECUTE,
    FETCH,
    OTHER,
    ;

    companion object {
        /** Maps an Agent Client Protocol `ToolKind`. */
        fun fromAcpKind(kind: String?): ToolCategory = when (kind?.run { trim().lowercase() }) {
            "read", "search", "think" -> READ
            "edit", "delete", "move" -> EDIT
            "execute" -> EXECUTE
            "fetch" -> FETCH
            else -> OTHER
        }

        /** Maps a Claude Code tool name. */
        fun fromClaudeTool(name: String): ToolCategory = when (name) {
            "Read", "Grep", "Glob", "LS", "NotebookRead", "TodoWrite", "TodoRead", "Task", "Agent", "Skill", "BashOutput" -> READ
            "Edit", "Write", "MultiEdit", "NotebookEdit" -> EDIT
            "Bash", "KillShell", "KillBash" -> EXECUTE
            "WebFetch", "WebSearch" -> FETCH
            else -> OTHER
        }
    }
}

/**
 * A provider-neutral description of a tool call that needs a permission decision.
 *
 * @property toolName Label shown on the approval card.
 * @property category Kind of tool call, which determines how the gate decides and remembers it.
 * @property detail   Optional extra context (e.g. arguments) shown on the approval card.
 * @property ruleName Stable name used for "approve for this session" rules of non-command tools.
 * @property command  The shell command line, for [ToolCategory.EXECUTE].
 * @property paths    Files the call touches, for [ToolCategory.EDIT]. Relative paths are resolved
 *                    against the workspace.
 */
data class AgentToolRequest(
    val toolName: String,
    val category: ToolCategory,
    val detail: String? = null,
    val ruleName: String = toolName,
    val command: String? = null,
    val paths: List<String> = emptyList(),
)

/**
 * The single place where Askimo decides tool permissions for every agent and mode.
 *
 * | Category      | Ask / Plan | Agent | Autopilot |
 * |---------------|------------|-------|-----------|
 * | READ          | card       | card  | card      |
 * | anything else | deny       | card  | card      |
 *
 * Only calls the agent itself asks about reach the gate; in Autopilot that means a policy still
 * wants a human. Session rules ("Approve for this session") skip the card in every mode except
 * where the mode denies. Keep one gate per conversation and [clear] it on a new conversation.
 */
class AgentPermissionGate(workspaceRoot: File? = null) {

    sealed interface Decision {
        data object Allow : Decision

        /** [agentMessage] is sent back to the agent; [userMessage] is shown in the timeline. */
        data class Deny(val agentMessage: String, val userMessage: String) : Decision

        data object Ask : Decision
    }

    private val workspace: Path? = workspaceRoot?.let { canonical(it.toPath()) }
    private val sessionRules = ConcurrentHashMap.newKeySet<String>()

    /** Correlates turns using the same gate without logging workspace paths or session IDs. */
    val logId: Int = System.identityHashCode(this)

    fun decide(mode: AgentMode, request: AgentToolRequest): Decision {
        if (mode.isReadOnly && request.category != ToolCategory.READ) return blocked(mode, request.toolName)
        val keys = sessionKeys(request)
        if (keys != null && sessionRules.containsAll(keys)) return Decision.Allow
        return Decision.Ask
    }

    /** Remembers [request] for the rest of the conversation. Returns `false` if it can't be remembered. */
    fun remember(request: AgentToolRequest): Boolean {
        val keys = sessionKeys(request) ?: return false
        sessionRules.addAll(keys)
        return true
    }

    fun clear() {
        sessionRules.clear()
    }

    /**
     * Rule keys covering [request], or `null` when it must never be remembered:
     * - edits: `EDIT:<workspace>` — only when every path is known and inside the workspace;
     * - commands: `EXECUTE:<program [subcommand]>` for every segment of the command line;
     * - anything else: `<CATEGORY>:<ruleName>`.
     */
    internal fun sessionKeys(request: AgentToolRequest): Set<String>? = when (request.category) {
        ToolCategory.EDIT -> {
            val root = workspace
            if (root != null && request.paths.isNotEmpty() && request.paths.all(::isInsideWorkspace)) setOf("EDIT:$root") else null
        }

        ToolCategory.EXECUTE -> request.command?.let(CommandRuleKeys::keysFor)?.mapTo(linkedSetOf()) { "EXECUTE:$it" }

        ToolCategory.READ, ToolCategory.FETCH, ToolCategory.OTHER ->
            request.ruleName.trim().takeIf { it.isNotEmpty() }?.let { setOf("${request.category}:$it") }
    }

    /**
     * Decides [request] and answers the agent through [respond]: immediately for automatic
     * decisions, or after the user picks an action on the published approval card.
     *
     * @return The card that was published (so the caller can deny it on cancel), or `null`
     *   when the decision was automatic.
     */
    fun handle(
        mode: AgentMode,
        request: AgentToolRequest,
        requestId: String,
        agentName: String,
        onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
        onStatus: (String) -> Unit,
        respond: (allowed: Boolean, denyMessage: String?) -> Unit,
    ): AgentApprovalRequest? {
        val context = "agent=$agentName gate=$logId request=${requestId.hashCode()} mode=$mode category=${request.category}"
        when (val decision = decide(mode, request)) {
            Decision.Allow -> {
                log.debug("Agent approval: {} decision=allow reason=session_rule", context)
                respond(true, null)
                return null
            }

            is Decision.Deny -> {
                log.debug("Agent approval: {} decision=deny reason=read_only", context)
                onStatus(decision.userMessage)
                respond(false, decision.agentMessage)
                return null
            }

            Decision.Ask -> log.debug("Agent approval: {} decision=ask callback={}", context, onApprovalRequest != null)
        }

        val actions = buildList {
            add(AgentApprovalAction(ACTION_ALLOW, "chat.tool.approval.approve", AgentApprovalEffect.ALLOW))
            if (sessionKeys(request) != null) {
                add(AgentApprovalAction(ACTION_ALLOW_SESSION, "chat.tool.approval.approve.session", AgentApprovalEffect.ALLOW_SESSION))
            }
            add(AgentApprovalAction(ACTION_DENY, "chat.tool.approval.deny", AgentApprovalEffect.DENY))
        }
        val approval = AgentApprovalRequest(
            requestId = requestId,
            agentName = agentName,
            toolName = request.toolName,
            detail = request.detail,
            actions = actions,
        ) { actionId ->
            log.debug("Agent approval: {} action={}", context, actionId)
            when (actionId) {
                ACTION_ALLOW_SESSION -> {
                    val wasRemembered = remember(request)
                    log.debug("Agent approval: {} remembered={}", context, wasRemembered)
                    respond(true, null)
                }

                ACTION_ALLOW -> respond(true, null)

                else -> respond(false, USER_DENIED_MESSAGE)
            }
        }

        val callback = onApprovalRequest
        if (callback == null) {
            approval.resolve(ACTION_DENY)
        } else {
            try {
                callback(approval)
            } catch (e: Exception) {
                onStatus("Could not display the permission request; denying it: ${e.message ?: e.javaClass.simpleName}")
                approval.resolve(ACTION_DENY)
            }
        }
        return approval
    }

    private fun blocked(mode: AgentMode, toolName: String): Decision.Deny {
        val modeName = if (mode == AgentMode.PLAN) "Plan" else "Ask"
        return Decision.Deny(
            agentMessage = "Askimo is in $modeName mode, which does not allow file changes, shell commands or other " +
                "actions with side effects. Do not retry this action; continue with read-only tools only.",
            userMessage = LocalizationManager.getString(
                if (mode == AgentMode.PLAN) "agents.mode.blocked.plan" else "agents.mode.blocked.ask",
                toolName,
            ),
        )
    }

    private fun isInsideWorkspace(path: String): Boolean {
        val root = workspace ?: return false
        val candidate = try {
            Path.of(path.trim())
        } catch (_: InvalidPathException) {
            return false
        }
        if (path.isBlank()) return false
        return canonical(if (candidate.isAbsolute) candidate else root.resolve(candidate)).startsWith(root)
    }

    companion object {
        private val log = logger<AgentPermissionGate>()

        const val ACTION_ALLOW = "allow"
        const val ACTION_ALLOW_SESSION = "allow_session"
        const val ACTION_DENY = "deny"

        const val USER_DENIED_MESSAGE = "The user denied this action."

        /** Resolves symlinks of the nearest existing ancestor so links can't escape the workspace. */
        private fun canonical(path: Path): Path {
            val absolute = path.toAbsolutePath().normalize()
            var existing: Path? = absolute
            while (existing != null && !Files.exists(existing)) existing = existing.parent
            if (existing == null) return absolute
            val real = runCatching { existing.toRealPath() }.getOrNull() ?: return absolute
            return real.resolve(existing.relativize(absolute)).normalize()
        }
    }
}

/**
 * Builds "approve for this session" keys for shell command lines: `program [subcommand]` per
 * segment (`git status`, `npm test`, `ls`). Lines that can hide another command (command
 * substitution, shells, interpreters running inline code, wrappers such as `sudo`) are never
 * remembered.
 */
internal object CommandRuleKeys {

    val UNSAFE_MARKERS = listOf("$(", "`", "<(", ">(")

    private val NEVER_REMEMBER = setOf(
        "sh", "bash", "zsh", "fish", "dash", "ksh", "csh", "tcsh", "pwsh", "powershell", "cmd", "cmd.exe",
        "eval", "exec", "source", ".", "sudo", "doas", "su", "env", "xargs", "nohup", "time", "nice",
        "timeout", "watch", "command", "builtin", "osascript",
    )

    private val INTERPRETERS = setOf("python", "python3", "node", "ruby", "perl", "php", "deno", "bun")

    private val ENV_ASSIGNMENT = Regex("^[A-Za-z_][A-Za-z0-9_]*=.*")
    private val REDIRECTION = Regex("^\\d*[<>].*")

    fun keysFor(command: String): Set<String>? {
        if (command.isBlank() || UNSAFE_MARKERS.any { it in command }) return null
        val segments = splitSegments(command)?.filter { it.isNotBlank() } ?: return null
        if (segments.isEmpty()) return null
        val keys = linkedSetOf<String>()
        for (segment in segments) keys += segmentKey(segment) ?: return null
        return keys
    }

    private fun segmentKey(segment: String): String? {
        val tokens = tokenize(segment)?.dropWhile { ENV_ASSIGNMENT.matches(it) } ?: return null
        val first = tokens.firstOrNull() ?: return null
        val program = first.substringAfterLast('/').substringAfterLast('\\')
        if (program.isBlank() || program.lowercase() in NEVER_REMEMBER) return null
        val second = tokens.getOrNull(1)
        if (program.lowercase() in INTERPRETERS && second?.startsWith("-") == true) return null
        val subcommand = second?.takeUnless { it.startsWith("-") || REDIRECTION.matches(it) }
        return listOfNotNull(program, subcommand).joinToString(" ")
    }

    /** Splits on `;`, `&&`, `||`, `|`, `&`, newlines and parentheses outside quotes. */
    fun splitSegments(command: String): List<String>? {
        val segments = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var index = 0
        while (index < command.length) {
            val char = command[index]
            val next = command.getOrNull(index + 1)
            when {
                quote != null -> {
                    current.append(char)
                    if (char == '\\' && quote == '"' && next != null) {
                        current.append(next)
                        index++
                    } else if (char == quote) {
                        quote = null
                    }
                }

                char == '\'' || char == '"' -> {
                    quote = char
                    current.append(char)
                }

                char == '\\' && next != null -> {
                    current.append(char).append(next)
                    index++
                }

                // Redirections such as `2>&1` and `&>file` are part of the segment, not a separator.
                char == '&' && (current.endsWith('>') || current.endsWith('<') || next == '>') -> current.append(char)

                char in ";|&\n\r()" -> {
                    segments += current.toString()
                    current.clear()
                }

                else -> current.append(char)
            }
            index++
        }
        if (quote != null) return null
        segments += current.toString()
        return segments
    }

    /** Words of [segment] with quotes and escapes removed; `null` when a quote is unbalanced. */
    fun tokenize(segment: String): List<String>? {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var hasToken = false
        var index = 0
        while (index < segment.length) {
            val char = segment[index]
            when {
                // Inside double quotes a backslash only escapes $, `, ", \ and a newline.
                quote == '"' && char == '\\' && segment.getOrNull(index + 1)?.let { it in "$`\"\\\n" } == true -> {
                    current.append(segment[index + 1])
                    index++
                }

                quote != null -> if (char == quote) quote = null else current.append(char)

                char == '\'' || char == '"' -> {
                    quote = char
                    hasToken = true
                }

                char == '\\' && index + 1 < segment.length -> {
                    current.append(segment[index + 1])
                    hasToken = true
                    index++
                }

                char.isWhitespace() -> if (hasToken) {
                    tokens += current.toString()
                    current.clear()
                    hasToken = false
                }

                else -> {
                    current.append(char)
                    hasToken = true
                }
            }
            index++
        }
        if (quote != null) return null
        if (hasToken) tokens += current.toString()
        return tokens
    }
}
