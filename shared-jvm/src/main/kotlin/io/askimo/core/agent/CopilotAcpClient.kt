/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Synchronous ACP/JSON-RPC client. While awaiting a request response it continues to process
 * notifications and server requests, so permission prompts can be answered during session/prompt.
 */
internal class CopilotAcpClient(
    private val reader: BufferedReader,
    private val writer: BufferedWriter,
    private val cwd: String,
    private val onToken: (String) -> Unit,
    private val onToolCall: (String, String?) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onThinking: (String) -> Unit,
    private val onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
    private val onSessionId: (String) -> Unit,
    private val onUsage: (AgentUsage?) -> Unit,
    private val onError: (String) -> Unit,
    private val onAvailableCommands: (List<CopilotAvailableCommand>) -> Unit = {},
) {
    private val nextRequestId = AtomicLong(0)
    private val writeLock = Any()
    private val pendingApprovals = ConcurrentHashMap<String, AgentApprovalRequest>()
    private val output = StringBuilder()
    private var sessionId: String? = null
    private var availableCommands: List<CopilotAvailableCommand> = emptyList()
    private var allowAllValue: String? = null

    fun run(systemPrompt: String, userInput: String, resumeSessionId: String?): String {
        initialize()
        val sessionResult = if (resumeSessionId.isNullOrBlank()) {
            newSession()
        } else {
            loadSession(resumeSessionId)
        }
        val session = if (resumeSessionId.isNullOrBlank()) {
            sessionResult["sessionId"].stringValue()
                ?: error("Copilot ACP session/new response did not contain a sessionId")
        } else {
            sessionResult["sessionId"].stringValue() ?: resumeSessionId
        }
        sessionId = session
        onSessionId(session)
        ensureManualPermissions(sessionResult)

        val prompt = if (userInput.trimStart().startsWith("/")) userInput.trim() else buildPrompt(systemPrompt, userInput)
        val result = request(
            method = "session/prompt",
            params = buildJsonObject {
                put("sessionId", session)
                put(
                    "prompt",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", prompt)
                            },
                        )
                    },
                )
            },
        )
        ensureManualPermissions()
        val usageObject = result["usage"] as? JsonObject
        onUsage(usageObject?.let(::usageFrom))
        return output.toString().trimEnd()
    }

    fun discover(): List<AgentSlashEntry> {
        initialize()
        val sessionResult = newSession()
        val session = sessionResult["sessionId"].stringValue()
            ?: error("Copilot ACP session/new response did not contain a sessionId")
        sessionId = session
        ensureManualPermissions(sessionResult)
        return try {
            runPrompt(session, "/skills list")
            drainPendingMessages(500)
            ensureManualPermissions()
            val listedSkills = CopilotSkillDiscoveryParser.parseSkillsList(output.toString())
            val locations = linkedMapOf<String, String>()

            listedSkills
                .filter { it.source != AgentSlashSource.AGENT_BUILTIN }
                .forEach { skill ->
                    output.setLength(0)
                    runPrompt(session, "/skills info ${skill.name}")
                    val (_, location) = CopilotSkillDiscoveryParser.parseSkillInfo(output.toString())
                    if (!location.isNullOrBlank()) {
                        locations[normalizeAgentSlashName(skill.name)] = location
                    }
                }

            ensureManualPermissions()
            CopilotSkillDiscoveryParser.buildEntries(availableCommands, listedSkills, locations)
        } finally {
            closeSession(session)
            sessionId = null
        }
    }

    private fun runPrompt(session: String, promptText: String): JsonObject {
        output.setLength(0)
        return request(
            method = "session/prompt",
            params = buildJsonObject {
                put("sessionId", session)
                put(
                    "prompt",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", promptText)
                            },
                        )
                    },
                )
            },
        )
    }

    private fun closeSession(session: String) {
        request(
            method = "session/close",
            params = buildJsonObject { put("sessionId", session) },
        )
    }

    private fun drainPendingMessages(timeoutMs: Long) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (reader.ready()) {
                val message = readMessage()
                message["method"].stringValue()?.let { handleServerMessage(message, it) }
            } else {
                Thread.sleep(20)
            }
        }
    }

    fun cancel() {
        val currentSessionId = sessionId ?: return
        runCatching {
            notify(
                "session/cancel",
                buildJsonObject { put("sessionId", currentSessionId) },
            )
        }.onFailure { onError("Failed to send Copilot cancellation request: ${it.message}") }

        pendingApprovals.values.forEach { request ->
            request.actions.firstOrNull { it.effect == AgentApprovalEffect.DENY }?.let { request.resolve(it.id) }
        }
    }

    private fun initialize() {
        request(
            method = "initialize",
            params = buildJsonObject {
                put("protocolVersion", 1)
                put(
                    "clientInfo",
                    buildJsonObject {
                        put("name", "Askimo")
                        put("version", "1")
                    },
                )
                put(
                    "clientCapabilities",
                    buildJsonObject {
                        put(
                            "_meta",
                            buildJsonObject {
                                put(
                                    "github.com/copilot",
                                    buildJsonObject { put("interactive", true) },
                                )
                            },
                        )
                    },
                )
            },
        )
        notify("initialized", JsonObject(emptyMap()))
    }

    private fun newSession(): JsonObject = request(
        method = "session/new",
        params = buildJsonObject {
            put("cwd", cwd)
            put("mcpServers", buildJsonArray {})
        },
    )

    private fun loadSession(resumeSessionId: String): JsonObject = request(
        method = "session/load",
        params = buildJsonObject {
            put("sessionId", resumeSessionId)
            put("cwd", cwd)
            put("mcpServers", buildJsonArray {})
        },
    )

    private fun ensureManualPermissions(sessionResult: JsonObject) {
        val options = sessionResult["configOptions"] as? JsonArray
            ?: error("Copilot ACP did not advertise session permission settings")
        updateAllowAllValue(options)
        ensureManualPermissions()
    }

    private fun ensureManualPermissions() {
        val value = allowAllValue
            ?: error("Copilot ACP did not report the effective allow_all permission setting")
        check(value == "off") {
            "Copilot ACP permission mode is '$value'; Askimo requires manual mode ('off')"
        }
    }

    private fun updateAllowAllValue(options: JsonArray) {
        val allowAll = options
            .filterIsInstance<JsonObject>()
            .firstOrNull { it["id"].stringValue() == "allow_all" }
        allowAllValue = allowAll?.get("currentValue").stringValue() ?: allowAllValue
    }

    private fun request(method: String, params: JsonObject): JsonObject {
        val requestId = nextRequestId.incrementAndGet()
        write(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", requestId)
                put("method", method)
                put("params", params)
            },
        )

        while (true) {
            val message = readMessage()
            val responseId = message["id"]
            if (responseId != null && isOurResponseId(responseId, requestId) && message["method"] == null) {
                val errorObject = message["error"] as? JsonObject
                if (errorObject != null) {
                    val code = errorObject["code"].stringValue() ?: "unknown"
                    val messageText = errorObject["message"].stringValue() ?: "unspecified ACP error"
                    if (messageText.contains("authentication required", ignoreCase = true)) {
                        throw AgentAuthenticationRequiredException("Copilot ACP $method failed ($code): $messageText")
                    }
                    error("Copilot ACP $method failed ($code): $messageText")
                }
                return message["result"] as? JsonObject
                    ?: error("Copilot ACP $method response did not contain an object result")
            }

            val serverMethod = message["method"].stringValue()
            if (serverMethod != null) {
                handleServerMessage(message, serverMethod)
            }
        }
    }

    private fun readMessage(): JsonObject {
        val line = reader.readLine() ?: throw IOException("Copilot ACP closed stdout before completing a request")
        return runCatching { Json.parseToJsonElement(line) as? JsonObject }
            .getOrNull()
            ?: error("Copilot ACP emitted malformed JSON-RPC: $line")
    }

    private fun handleServerMessage(message: JsonObject, method: String) {
        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        when (method) {
            "session/update" -> handleSessionUpdate(params)

            "session/request_permission" -> handlePermissionRequest(message["id"], params)

            else -> {
                if (message["id"] != null) {
                    write(
                        buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", checkNotNull(message["id"]))
                            put(
                                "error",
                                buildJsonObject {
                                    put("code", -32601)
                                    put("message", "Unsupported ACP client request: $method")
                                },
                            )
                        },
                    )
                }
            }
        }
    }

    private fun handleSessionUpdate(params: JsonObject) {
        if (params["agentId"] != null) return
        val update = params["update"] as? JsonObject ?: return
        if (update["agentId"] != null) return

        when (update["sessionUpdate"].stringValue()) {
            "available_commands_update" -> {
                availableCommands = CopilotSkillDiscoveryParser.parseAvailableCommands(update["availableCommands"])
                onAvailableCommands(availableCommands)
            }

            "config_option_update" -> {
                (update["configOptions"] as? JsonArray)?.let(::updateAllowAllValue)
            }

            "agent_message_chunk" -> contentText(update["content"])?.let { token ->
                if (token.isNotEmpty()) {
                    output.append(token)
                    onToken(token)
                }
            }

            "agent_thought_chunk" -> contentText(update["content"])?.let { thinking ->
                if (thinking.isNotEmpty()) onThinking(thinking)
            }

            "tool_call" -> {
                val title = update["title"].stringValue() ?: update["kind"].stringValue() ?: "tool"
                val detail = update["rawInput"]?.takeUnless { it is JsonNull }?.toString()
                onToolCall(title, detail)
            }

            "tool_call_update" -> {
                val status = update["status"].stringValue()
                if (status == "failed") {
                    onStatus("Copilot tool call was rejected or failed")
                }
            }

            else -> Unit
        }
    }

    private fun handlePermissionRequest(id: JsonElement?, params: JsonObject) {
        val requestId = id ?: error("Copilot ACP permission request did not include a JSON-RPC ID")
        val requestKey = requestId.toString()
        val toolCall = params["toolCall"] as? JsonObject
            ?: error("Copilot ACP permission request did not include a toolCall")
        val options = (params["options"] as? JsonArray).orEmpty()
        val actions = options.mapNotNull { optionElement ->
            val option = optionElement as? JsonObject ?: return@mapNotNull null
            val optionId = option["optionId"].stringValue() ?: return@mapNotNull null
            when (option["kind"].stringValue()) {
                "allow_once" -> AgentApprovalAction(
                    id = optionId,
                    labelKey = "chat.tool.approval.approve",
                    effect = AgentApprovalEffect.ALLOW,
                )

                "reject_once" -> AgentApprovalAction(
                    id = optionId,
                    labelKey = "chat.tool.approval.deny",
                    effect = AgentApprovalEffect.DENY,
                )

                else -> null
            }
        }
        val denyAction = actions.firstOrNull { it.effect == AgentApprovalEffect.DENY }
            ?: error("Copilot ACP permission request did not offer a supported deny option")
        check(actions.any { it.effect == AgentApprovalEffect.ALLOW }) {
            "Copilot ACP permission request did not offer a supported allow-once option"
        }

        val toolName = toolCall["title"].stringValue() ?: toolCall["kind"].stringValue() ?: "tool"
        val rawInput = toolCall["rawInput"]
        val detail = rawInput?.takeUnless { it is JsonNull }?.toString()
        val approval = AgentApprovalRequest(
            requestId = requestKey,
            agentName = "GitHub Copilot CLI",
            toolName = toolName,
            detail = detail,
            actions = actions,
        ) { actionId ->
            val responseOption = actions.firstOrNull { it.id == actionId }
                ?: error("Unknown Copilot ACP approval action: $actionId")
            write(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", requestId)
                    put(
                        "result",
                        buildJsonObject {
                            put("outcome", "selected")
                            put("optionId", responseOption.id)
                        },
                    )
                },
            )
            pendingApprovals.remove(requestKey)
        }
        pendingApprovals[requestKey] = approval

        val callback = onApprovalRequest
        if (callback == null) {
            approval.resolve(denyAction.id)
        } else {
            try {
                callback(approval)
            } catch (e: Exception) {
                onError("Could not display Copilot permission request; denying it: ${e.message}")
                approval.resolve(denyAction.id)
            }
        }
    }

    private fun notify(method: String, params: JsonObject) {
        write(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                put("params", params)
            },
        )
    }

    private fun write(message: JsonObject) {
        synchronized(writeLock) {
            writer.write(message.toString())
            writer.newLine()
            writer.flush()
        }
    }

    private fun isOurResponseId(element: JsonElement, requestId: Long): Boolean {
        val primitive = element as? JsonPrimitive ?: return false
        return primitive.longOrNull == requestId || primitive.contentOrNull == requestId.toString()
    }

    private fun contentText(content: JsonElement?): String? = when (content) {
        is JsonObject -> content["text"].stringValue()
        is JsonArray -> content.mapNotNull(::contentText).joinToString("")
        is JsonPrimitive -> content.contentOrNull
        else -> null
    }

    private fun usageFrom(usage: JsonObject): AgentUsage {
        fun int(vararg keys: String): Int? = keys.firstNotNullOfOrNull { key ->
            usage[key].stringValue()?.toIntOrNull()
                ?: (usage[key] as? JsonPrimitive)?.longOrNull?.toInt()
        }
        val input = int("inputTokens", "input_tokens")
        val outputTokens = int("outputTokens", "output_tokens")
        return AgentUsage(
            inputTokens = input,
            outputTokens = outputTokens,
            totalTokens = int("totalTokens", "total_tokens") ?: if (input != null || outputTokens != null) {
                (input ?: 0) + (outputTokens ?: 0)
            } else {
                null
            },
        )
    }

    private fun buildPrompt(systemPrompt: String, userInput: String): String = buildString {
        if (systemPrompt.isNotBlank()) {
            append(systemPrompt.trim())
            append("\n\n---\n\n")
        }
        append(userInput.trim())
    }

    private fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
}
