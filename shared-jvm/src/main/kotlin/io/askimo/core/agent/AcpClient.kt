/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import io.askimo.core.agent.tooldisplay.AcpToolCallDisplays
import io.askimo.core.agent.tooldisplay.ToolInputs
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.logging.logger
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
 * Agent-specific settings for [AcpClient].
 *
 * @property agentName           Agent display name used in status, error and log messages.
 * @property clientCapabilitiesMeta Extra `_meta` sent in `initialize.clientCapabilities`.
 * @property authMethodIds       Methods for `authenticate` after `initialize`, in order of
 *                               preference; the first one the agent advertises is used.
 *                               Empty skips authentication.
 * @property nativeModes         Native session mode for each Askimo mode. Matched against the
 *                               advertised mode ids, which may be URLs ending in `#<name>`.
 * @property areManualPermissionsRequired Fail the turn unless the `allow_all` session option is `off`
 *                               (outside Autopilot), so the agent can't skip Askimo's approvals.
 * @property shouldCreateSessionWhenLoadFails Start a fresh session when `session/load` fails for a reason
 *                               other than authentication, instead of failing the turn.
 * @property toolIdentity        Reads the real tool name and kind of a `tool_call` update or a
 *                               permission request's `toolCall`, for agents that report every call
 *                               as kind `other`. Drives the permission category, "approve for this
 *                               session" rules and the tool-call row. `null` keeps the advertised
 *                               `kind` and `title`.
 */
internal data class AcpAgentProfile(
    val agentName: String,
    val clientCapabilitiesMeta: JsonObject? = null,
    val authMethodIds: List<String> = emptyList(),
    val nativeModes: Map<AgentMode, String> = emptyMap(),
    val areManualPermissionsRequired: Boolean = false,
    val shouldCreateSessionWhenLoadFails: Boolean = false,
    val toolIdentity: (JsonObject) -> AcpToolIdentity? = { null },
)

/**
 * What an ACP tool call really is, as [AcpAgentProfile.toolIdentity] reads it.
 *
 * @property name Stable tool name, used for "approve for this session" rules.
 * @property kind ACP `ToolKind` (`read`, `edit`, `execute`, `fetch`, `think`, `other`, …).
 */
internal data class AcpToolIdentity(val name: String, val kind: String)

/**
 * Synchronous Agent Client Protocol (JSON-RPC over stdio) client. While awaiting a request
 * response it keeps processing notifications and server requests, so permission prompts can be
 * answered during `session/prompt`. Permission requests go through [AgentRunOptions.permissionGate].
 */
internal class AcpClient(
    private val reader: BufferedReader,
    private val writer: BufferedWriter,
    private val cwd: String,
    private val profile: AcpAgentProfile,
    private val onToken: (String) -> Unit,
    private val onToolCall: (AgentToolCall) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onThinking: (String) -> Unit,
    private val onApprovalRequest: ((AgentApprovalRequest) -> Unit)?,
    private val onSessionId: (String) -> Unit,
    private val onUsage: (AgentUsage?) -> Unit,
    private val onError: (String) -> Unit,
    private val options: AgentRunOptions = AgentRunOptions(),
    private val onModeChanged: (AgentMode, String?) -> Unit = { _, _ -> },
    private val onAvailableCommands: (List<CopilotAvailableCommand>) -> Unit = {},
) {
    private val nextRequestId = AtomicLong(0)
    private val writeLock = Any()
    private val pendingApprovals = ConcurrentHashMap<String, AgentApprovalRequest>()
    private val output = StringBuilder()
    private var sessionId: String? = null
    private var availableCommands: List<CopilotAvailableCommand> = emptyList()
    private var allowAllValue: String? = null
    private var advertisedAuthMethods: List<String>? = null
    private var currentModeId: String? = null
    private var advertisedModeIds: List<String> = emptyList()
    private var modeConfigValues: List<String>? = null

    /**
     * True while `session/load` is in flight: the agent replays the whole earlier conversation as
     * `session/update` notifications before answering, and Askimo already shows those turns.
     */
    private var isReplayingHistory = false

    /** Why the agent rejected the last mode switch, if it did. */
    private var modeSwitchError: String? = null

    private val log = logger<AcpClient>()
    private val approvalContext = "agent=${profile.agentName} gate=${options.permissionGate.logId}"

    /** The mode this turn runs in; drops from Autopilot to Agent when Autopilot is unavailable. */
    @Volatile
    var turnMode: AgentMode = options.mode
        private set

    private val agentName get() = profile.agentName

    fun run(systemPrompt: String, userInput: String, resumeSessionId: String?): String {
        initialize()
        authenticate()
        val (session, sessionResult) = openSession(resumeSessionId)
        sessionId = session
        onSessionId(session)
        updateSessionState(sessionResult)
        applyMode(session)
        logPermissionState()
        verifyPermissionMode(sessionResult)

        val prompt = if (userInput.trimStart().startsWith("/")) userInput.trim() else buildPrompt(systemPrompt, userInput)
        val result = runPrompt(session, prompt)
        verifyPermissionMode()
        val usageObject = result["usage"] as? JsonObject
        onUsage(usageObject?.let(::usageFrom))
        return output.toString().trimEnd()
    }

    fun discover(): List<AgentSlashEntry> {
        initialize()
        authenticate()
        val sessionResult = newSession()
        val session = sessionResult["sessionId"].stringValue()
            ?: error("$agentName ACP session/new response did not contain a sessionId")
        sessionId = session
        updateSessionState(sessionResult)
        verifyPermissionMode(sessionResult)
        return try {
            runPrompt(session, "/skills list")
            drainPendingMessages(500)
            verifyPermissionMode()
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

            verifyPermissionMode()
            CopilotSkillDiscoveryParser.buildEntries(availableCommands, listedSkills, locations)
        } finally {
            closeSession(session)
            sessionId = null
        }
    }

    fun cancel() {
        val currentSessionId = sessionId
        if (currentSessionId != null) {
            runCatching {
                notify(
                    "session/cancel",
                    buildJsonObject { put("sessionId", currentSessionId) },
                )
            }.onFailure { onError("Failed to send $agentName cancellation request: ${it.message ?: it.javaClass.simpleName}") }
        }
        cancelPendingApprovals()
    }

    /** Denies every approval card still waiting for the user. */
    fun cancelPendingApprovals() {
        pendingApprovals.values.toList().forEach { it.resolve(AgentPermissionGate.ACTION_DENY) }
        pendingApprovals.clear()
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

    private fun initialize() {
        val result = request(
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
                        profile.clientCapabilitiesMeta?.let { put("_meta", it) }
                    },
                )
            },
        )
        advertisedAuthMethods = (result["authMethods"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.get("id").stringValue() }
        notify("initialized", JsonObject(emptyMap()))
    }

    private fun authenticate() {
        val advertised = advertisedAuthMethods
        val methodId = profile.authMethodIds.firstOrNull { advertised == null || it in advertised } ?: return
        try {
            request("authenticate", buildJsonObject { put("methodId", methodId) })
        } catch (e: AgentAuthenticationRequiredException) {
            throw e
        } catch (e: IllegalStateException) {
            throw AgentAuthenticationRequiredException(e.message ?: "$agentName authentication failed", e)
        }
    }

    private fun openSession(resumeSessionId: String?): Pair<String, JsonObject> {
        if (resumeSessionId.isNullOrBlank()) {
            log.debug("Agent approval: {} session/new", approvalContext)
            val result = newSession()
            val id = result["sessionId"].stringValue()
                ?: error("$agentName ACP session/new response did not contain a sessionId")
            return id to result
        }
        log.debug("Agent approval: {} session/load", approvalContext)
        val loaded = try {
            loadSession(resumeSessionId)
        } catch (e: AgentAuthenticationRequiredException) {
            throw e
        } catch (e: IllegalStateException) {
            if (!profile.shouldCreateSessionWhenLoadFails) throw e
            onStatus("Could not resume the previous $agentName session; starting a new one.")
            null
        }
        if (loaded == null) return openSession(null)
        return (loaded["sessionId"].stringValue() ?: resumeSessionId) to loaded
    }

    private fun newSession(): JsonObject = request(
        method = "session/new",
        params = buildJsonObject {
            put("cwd", cwd)
            put("mcpServers", buildJsonArray {})
        },
    )

    private fun loadSession(resumeSessionId: String): JsonObject {
        isReplayingHistory = true
        return try {
            request(
                method = "session/load",
                params = buildJsonObject {
                    put("sessionId", resumeSessionId)
                    put("cwd", cwd)
                    put("mcpServers", buildJsonArray {})
                },
            )
        } finally {
            isReplayingHistory = false
        }
    }

    /**
     * Puts the session in the native mode for [turnMode]. Autopilot falls back to Agent when the
     * agent doesn't offer it or refuses the switch (e.g. an organization policy); any other mode
     * that can't be applied fails the turn rather than running with more permissions.
     */
    private fun applyMode(session: String) {
        val native = profile.nativeModes[turnMode] ?: return
        if (trySwitchMode(session, native)) return

        if (turnMode == AgentMode.AUTOPILOT) {
            // The mode notice explains the fallback; the agent's raw refusal is only logged.
            modeSwitchError?.let { log.warn("{} refused to switch to its '{}' mode: {}", agentName, native, it) }
            turnMode = AgentMode.AGENT
            onModeChanged(AgentMode.AGENT, LocalizationManager.getString("agents.mode.autopilot.blocked", agentName))
            val agentNative = profile.nativeModes[AgentMode.AGENT] ?: return
            if (trySwitchMode(session, agentNative) || !hasAdvertisedModes()) return
            failModeSwitch(agentNative)
        }
        if (turnMode == AgentMode.AGENT && !hasAdvertisedModes()) return
        failModeSwitch(native)
    }

    private fun failModeSwitch(native: String): Nothing {
        modeSwitchError?.let { error("$agentName refused to switch to its '$native' mode: $it") }
        error("$agentName does not offer its '$native' mode, which Askimo needs for ${turnMode.name.lowercase()} mode")
    }

    /** Returns `true` when the session is (now) in [native] mode. */
    private fun trySwitchMode(session: String, native: String): Boolean {
        modeSwitchError = null
        if (currentModeId?.let { matchesMode(it, native) } == true) return true
        val configValues = modeConfigValues
        val target = (configValues ?: advertisedModeIds).firstOrNull { matchesMode(it, native) } ?: return false
        return try {
            if (configValues != null) {
                val result = request(
                    "session/set_config_option",
                    buildJsonObject {
                        put("sessionId", session)
                        put("configId", MODE_OPTION_ID)
                        put("value", target)
                    },
                )
                (result["configOptions"] as? JsonArray)?.let(::updateConfigOptions)
            } else {
                request(
                    "session/set_mode",
                    buildJsonObject {
                        put("sessionId", session)
                        put("modeId", target)
                    },
                )
            }
            currentModeId = target
            true
        } catch (e: AgentAuthenticationRequiredException) {
            throw e
        } catch (e: IllegalStateException) {
            modeSwitchError = e.message ?: "unknown error"
            false
        }
    }

    private fun hasAdvertisedModes(): Boolean = modeConfigValues != null || advertisedModeIds.isNotEmpty()

    private fun matchesMode(modeId: String, native: String): Boolean = modeId.equals(native, ignoreCase = true) || modeId.endsWith("#$native", ignoreCase = true)

    private fun updateSessionState(sessionResult: JsonObject) {
        (sessionResult["modes"] as? JsonObject)?.let { modes ->
            advertisedModeIds = (modes["availableModes"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.get("id").stringValue() }
            modes["currentModeId"].stringValue()?.let { currentModeId = it }
        }
        (sessionResult["configOptions"] as? JsonArray)?.let(::updateConfigOptions)
    }

    private fun updateConfigOptions(options: JsonArray) {
        val objects = options.filterIsInstance<JsonObject>()
        objects.firstOrNull { it["id"].stringValue() == "allow_all" }
            ?.get("currentValue").stringValue()
            ?.let { allowAllValue = it }
        objects.firstOrNull { it["id"].stringValue() == MODE_OPTION_ID }?.let { modeOption ->
            modeConfigValues = optionValues(modeOption["options"])
            modeOption["currentValue"].stringValue()?.let { currentModeId = it }
        }
    }

    /** Values of a select option; options may be flat or grouped (`{group, options: [...]}`). */
    private fun optionValues(element: JsonElement?): List<String> = (element as? JsonArray).orEmpty().flatMap { item ->
        if (item is JsonObject) {
            item["value"].stringValue()?.let { listOf(it) } ?: optionValues(item["options"])
        } else {
            emptyList()
        }
    }

    private fun logPermissionState() {
        val nativeMode = currentModeId?.let { id -> profile.nativeModes.values.firstOrNull { matchesMode(id, it) } ?: "other" }
        val allowAll = when (allowAllValue) {
            null, "off", "on" -> allowAllValue
            else -> "other"
        }
        log.debug("Agent approval: {} requested={} mode={} native={} allow_all={}", approvalContext, options.mode, turnMode, nativeMode, allowAll)
    }

    private fun verifyPermissionMode(sessionResult: JsonObject) {
        if (!profile.areManualPermissionsRequired || turnMode == AgentMode.AUTOPILOT) return
        if (sessionResult["configOptions"] !is JsonArray && allowAllValue == null) {
            error("$agentName ACP did not advertise session permission settings")
        }
        verifyPermissionMode()
    }

    private fun verifyPermissionMode() {
        if (!profile.areManualPermissionsRequired || turnMode == AgentMode.AUTOPILOT) return
        val value = allowAllValue
            ?: error("$agentName ACP did not report the effective allow_all permission setting")
        check(value == "off") {
            "$agentName ACP permission mode is '$value'; Askimo requires manual mode ('off')"
        }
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
                    if (messageText.contains("authentication required", ignoreCase = true) || code == AUTH_REQUIRED_CODE) {
                        throw AgentAuthenticationRequiredException("$agentName ACP $method failed ($code): $messageText")
                    }
                    error("$agentName ACP $method failed ($code): $messageText")
                }
                val result = message["result"]
                if (result == null || result is JsonNull) return JsonObject(emptyMap())
                return result as? JsonObject
                    ?: error("$agentName ACP $method response did not contain an object result")
            }

            val serverMethod = message["method"].stringValue()
            if (serverMethod != null) {
                handleServerMessage(message, serverMethod)
            }
        }
    }

    private fun readMessage(): JsonObject {
        val line = reader.readLine() ?: throw IOException("$agentName ACP closed stdout before completing a request")
        return runCatching { Json.parseToJsonElement(line) as? JsonObject }
            .getOrNull()
            ?: error("$agentName ACP emitted malformed JSON-RPC: $line")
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
        val kind = update["sessionUpdate"].stringValue()
        if (isReplayingHistory && kind in TRANSCRIPT_UPDATES) return

        when (kind) {
            "available_commands_update" -> {
                availableCommands = CopilotSkillDiscoveryParser.parseAvailableCommands(update["availableCommands"])
                onAvailableCommands(availableCommands)
            }

            "config_option_update" -> {
                val previousMode = currentModeId
                val previousAllowAll = allowAllValue
                (update["configOptions"] as? JsonArray)?.let(::updateConfigOptions)
                if (currentModeId != previousMode || allowAllValue != previousAllowAll) logPermissionState()
            }

            "current_mode_update" -> {
                val mode = (update["currentModeId"] ?: update["modeId"]).stringValue()
                if (mode != null && mode != currentModeId) {
                    currentModeId = mode
                    logPermissionState()
                }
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
                val described = profile.toolIdentity(update)
                    ?.let { JsonObject(update + ("kind" to JsonPrimitive(it.kind))) }
                    ?: update
                log.debug(
                    "Agent approval: {} tool_call call={} category={}",
                    approvalContext,
                    update["toolCallId"].stringValue()?.hashCode(),
                    ToolCategory.fromAcpKind(described["kind"].stringValue()),
                )
                onToolCall(
                    AgentToolCall(
                        name = update["title"].stringValue() ?: update["kind"].stringValue() ?: "tool",
                        rawInput = update["rawInput"]?.takeUnless { it is JsonNull }?.toString(),
                        display = AcpToolCallDisplays.from(described),
                    ),
                )
            }

            "tool_call_update" -> {
                val status = update["status"].stringValue()
                if (status == "failed") {
                    onStatus("$agentName tool call was rejected or failed")
                }
            }

            else -> Unit
        }
    }

    private fun handlePermissionRequest(id: JsonElement?, params: JsonObject) {
        val requestId = id ?: error("$agentName ACP permission request did not include a JSON-RPC ID")
        val requestKey = requestId.toString()
        val toolCall = params["toolCall"] as? JsonObject
            ?: error("$agentName ACP permission request did not include a toolCall")
        log.debug(
            "Agent approval: {} session/request_permission call={} request={}",
            approvalContext,
            toolCall["toolCallId"].stringValue()?.hashCode(),
            requestKey.hashCode(),
        )
        val options = (params["options"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        fun optionId(kind: String) = options.firstOrNull { it["kind"].stringValue() == kind }?.get("optionId").stringValue()
        val allowOnce = optionId("allow_once")
        val rejectOnce = optionId("reject_once")

        val respond: (Boolean, String?) -> Unit = { allowed, _ ->
            pendingApprovals.remove(requestKey)
            val selected = if (allowed) allowOnce else rejectOnce
            if (allowed && selected == null) {
                onStatus("$agentName did not offer a one-time approval; the action was denied.")
            }
            val outcome = when {
                allowed && selected != null -> selectedOutcome(selected)
                rejectOnce != null -> selectedOutcome(rejectOnce)
                else -> buildJsonObject { put("outcome", "cancelled") }
            }
            try {
                write(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", requestId)
                        put("result", buildJsonObject { put("outcome", outcome) })
                    },
                )
                log.debug("Agent approval: {} request={} sent allow_once={}", approvalContext, requestKey.hashCode(), allowed && selected != null)
            } catch (_: IOException) {
                log.debug("Agent approval: {} request={} reply failed (I/O)", approvalContext, requestKey.hashCode())
            }
        }

        val approval = this.options.permissionGate.handle(
            mode = turnMode,
            request = toolRequest(toolCall),
            requestId = requestKey,
            agentName = agentName,
            onApprovalRequest = onApprovalRequest,
            onStatus = onStatus,
            respond = respond,
        )
        if (approval != null && !approval.isResolved) pendingApprovals[requestKey] = approval
    }

    private fun selectedOutcome(optionId: String) = buildJsonObject {
        put("outcome", "selected")
        put("optionId", optionId)
    }

    private fun toolRequest(toolCall: JsonObject): AgentToolRequest {
        val rawInput = toolCall["rawInput"] as? JsonObject
        val title = toolCall["title"].stringValue()
        val identity = profile.toolIdentity(toolCall)
        val kind = identity?.kind ?: toolCall["kind"].stringValue()
        val toolName = title ?: toolCall["name"].stringValue() ?: kind ?: "tool"
        return AgentToolRequest(
            toolName = toolName,
            category = ToolCategory.fromAcpKind(kind),
            detail = toolCall["rawInput"]?.takeUnless { it is JsonNull }?.toString(),
            ruleName = identity?.name ?: toolCall["name"].stringValue() ?: toolName,
            command = ToolInputs.command(rawInput),
            paths = pathsOf(toolCall, rawInput),
        )
    }

    private fun pathsOf(toolCall: JsonObject, rawInput: JsonObject?): List<String> {
        val paths = linkedSetOf<String>()
        (toolCall["locations"] as? JsonArray).orEmpty().forEach { location ->
            (location as? JsonObject)?.get("path").stringValue()?.let(paths::add)
        }
        rawInput?.let { input ->
            ToolInputs.PATH_KEYS.forEach { key -> input[key].stringValue()?.let(paths::add) }
            for (value in input.values) {
                val text = value.stringValue() ?: continue
                text.lineSequence().forEach { line ->
                    PATCH_FILE_LINE.matchEntire(line.trim())?.let { paths += it.groupValues[2].trim() }
                }
            }
        }
        return paths.filter { it.isNotBlank() }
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
        null -> null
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

    private fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())

    private companion object {
        const val MODE_OPTION_ID = "mode"
        const val AUTH_REQUIRED_CODE = "-32000"
        val TRANSCRIPT_UPDATES = setOf("user_message_chunk", "agent_message_chunk", "agent_thought_chunk", "tool_call", "tool_call_update", "plan")
        val PATCH_FILE_LINE = Regex("^\\*\\*\\* (Add File|Update File|Delete File|Move to): (.+)$")
    }
}
