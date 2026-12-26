/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Claude Code's stream-json control protocol (`--permission-prompt-tool stdio`) for one turn:
 * answers `can_use_tool` requests through the turn's [AgentPermissionGate] and replies on stdin.
 *
 * Kept free of process handling so it can be tested with an in-memory [AgentTurnChannel].
 *
 * @param turn The turn's channel: sends control responses and routes permission requests.
 * @param onPlan Receives the plan from `ExitPlanMode` so it is shown as response text.
 * @param claudePlansDir Claude's plans directory; in Plan mode, writes to files inside it are allowed.
 */
internal class ClaudeControlProtocol(
    private val turn: AgentTurnChannel,
    private val onPlan: (String) -> Unit,
    private val claudePlansDir: Path = Path.of(System.getProperty("user.home"), ".claude", "plans"),
) {
    private val pending = ConcurrentHashMap<String, AgentApprovalRequest>()

    fun isFor(channel: AgentTurnChannel): Boolean = channel === turn

    /** Handles [line] if it is a control message; returns `false` for regular stream events. */
    fun handle(line: String): Boolean {
        if (!isControlMessage(line)) return false
        val message = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return false
        when (message["type"].string()) {
            "control_request" -> handleRequest(message)

            "control_cancel_request" -> message["request_id"].string()?.let { id ->
                pending.remove(id)?.resolve(AgentPermissionGate.ACTION_DENY)
            }

            else -> return false
        }
        return true
    }

    private fun handleRequest(message: JsonObject) {
        val requestId = message["request_id"].string() ?: return
        val request = message["request"] as? JsonObject
        if (request == null || request["subtype"].string() != "can_use_tool") {
            turn.send(errorResponse(requestId, "Unsupported control request: ${request?.get("subtype").string() ?: "unknown"}"))
            return
        }
        val toolName = request["tool_name"].string() ?: "tool"
        val input = request["input"] as? JsonObject ?: JsonObject(emptyMap())

        when {
            toolName == EXIT_PLAN_MODE -> {
                input["plan"].string()?.takeIf { it.isNotBlank() }?.let { plan -> onPlan(plan.trim()) }
                turn.send(denyResponse(requestId, EXIT_PLAN_MESSAGE))
                return
            }

            toolName == ASK_USER_QUESTION -> {
                turn.send(denyResponse(requestId, ASK_USER_MESSAGE))
                return
            }

            isOwnPlanFile(toolName, input) -> {
                turn.send(allowResponse(requestId, input))
                return
            }
        }

        val approval = turn.requestPermission(toolRequest(toolName, input), requestId) { allowed, denyMessage ->
            pending.remove(requestId)
            turn.send(
                if (allowed) {
                    allowResponse(requestId, input)
                } else {
                    denyResponse(requestId, denyMessage ?: AgentPermissionGate.USER_DENIED_MESSAGE)
                },
            )
        }
        if (approval != null && !approval.isResolved) pending[requestId] = approval
    }

    /** Claude's Plan mode writes its plan under `~/.claude/plans`; that is not a workspace change. */
    private fun isOwnPlanFile(toolName: String, input: JsonObject): Boolean {
        if (turn.mode != AgentMode.PLAN || toolName !in setOf("Write", "Edit", "MultiEdit")) return false
        val path = input["file_path"].string() ?: return false
        val plans = claudePlansDir.toAbsolutePath().normalize()
        return runCatching { Path.of(path).toAbsolutePath().normalize() }.getOrNull()
            ?.let { it.startsWith(plans) && it != plans } == true
    }

    private fun toolRequest(toolName: String, input: JsonObject): AgentToolRequest {
        val category = if (toolName.startsWith("mcp__")) ToolCategory.OTHER else ToolCategory.fromClaudeTool(toolName)
        val target = input["file_path"].string() ?: input["notebook_path"].string() ?: input["command"].string()
            ?: input["url"].string() ?: input["pattern"].string() ?: input["path"].string()
        val content = (input["content"] ?: input["new_string"]).string()?.takeIf { it.isNotBlank() }
        return AgentToolRequest(
            toolName = toolName,
            category = category,
            detail = when {
                target != null && content != null -> "$target: $content"
                target != null -> target
                input.isEmpty() -> null
                else -> input.toString()
            },
            ruleName = toolName,
            command = input["command"].string(),
            paths = listOfNotNull(input["file_path"].string(), input["notebook_path"].string())
                .map { if (File(it).isAbsolute) it else File(turn.workDir, it).path },
        )
    }

    companion object {
        const val EXIT_PLAN_MODE = "ExitPlanMode"
        const val ASK_USER_QUESTION = "AskUserQuestion"
        const val EXIT_PLAN_MESSAGE = "The plan is now shown to the user in Askimo. Do not continue and do not repeat " +
            "the plan; end your turn now. The user will reply when they want it implemented."
        const val ASK_USER_MESSAGE = "Ask the user directly in your response text instead."

        fun isControlMessage(line: String): Boolean = line.contains("\"control_request\"") || line.contains("\"control_cancel_request\"")

        /** The stream-json user message that starts a turn. */
        fun userMessage(text: String): String = buildJsonObject {
            put("type", "user")
            put(
                "message",
                buildJsonObject {
                    put("role", "user")
                    put("content", text)
                },
            )
            put("parent_tool_use_id", JsonNull)
            put("session_id", "")
        }.toString()

        fun allowResponse(requestId: String, input: JsonObject): String = successResponse(
            requestId,
            buildJsonObject {
                put("behavior", "allow")
                put("updatedInput", input)
            },
        )

        fun denyResponse(requestId: String, message: String): String = successResponse(
            requestId,
            buildJsonObject {
                put("behavior", "deny")
                put("message", message)
            },
        )

        private fun successResponse(requestId: String, response: JsonObject): String = buildJsonObject {
            put("type", "control_response")
            put(
                "response",
                buildJsonObject {
                    put("subtype", "success")
                    put("request_id", requestId)
                    put("response", response)
                },
            )
        }.toString()

        private fun errorResponse(requestId: String, error: String): String = buildJsonObject {
            put("type", "control_response")
            put(
                "response",
                buildJsonObject {
                    put("subtype", "error")
                    put("request_id", requestId)
                    put("error", error)
                },
            )
        }.toString()

        private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    }
}
