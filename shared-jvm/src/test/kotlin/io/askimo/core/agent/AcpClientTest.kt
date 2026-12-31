/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.PipedReader
import java.io.PipedWriter
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class AcpClientTest {

    @Test
    fun `new session streams content and maps an allow action back to ACP`() {
        val result = exercisePrompt(approve = true)

        assertEquals("Ready", result.output)
        assertEquals("session-1", result.sessionId)
        assertEquals(12, result.usage?.inputTokens)
        assertEquals(5, result.usage?.outputTokens)
        assertTrue(result.promptText.contains("system context\n\n---\n\nuser goal"))
        assertEquals(listOf("Ready"), result.tokens)
        assertEquals(
            AgentToolCall(
                name = "git push",
                rawInput = """{"command":"git push"}""",
                display = ToolCallDisplay(ToolCallKind.EXECUTE, subject = "git push"),
            ),
            result.toolCalls.single(),
        )
        assertEquals("ALLOW", result.selectedEffect)
    }

    @Test
    fun `denial is sent as the advertised ACP option`() {
        val result = exercisePrompt(approve = false)

        assertEquals("reject_once", result.selectedOptionId)
        assertEquals("DENY", result.selectedEffect)
    }

    @Test
    fun `missing host callback denies a permission request`() {
        val result = exercisePrompt(approve = false, provideApprovalCallback = false)

        assertEquals("reject_once", result.selectedOptionId)
        assertEquals("DENY", result.selectedEffect)
    }

    @Test
    fun `fails the turn if Copilot changes allow all mode during the prompt`() {
        val result = exercisePrompt(approve = false, allowAllAfterPrompt = true)

        assertTrue(result.failureMessage.orEmpty().contains("requires manual mode"))
    }

    @Test
    fun `loads a prior session when ACP omits the session ID from load response`() {
        val result = exercisePrompt(approve = true, resumeSessionId = "prior-session")

        assertEquals("prior-session", result.sessionId)
        assertTrue(result.loadedSession)
    }

    @Test
    fun `approval diagnostics distinguish tool notifications from permission decisions without exposing their contents`() {
        val messages = CopyOnWriteArrayList<String>()
        val writers = Logger.config.logWriterList
        Logger.addLogWriter(object : LogWriter() {
            override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                if (severity == Severity.Debug && (tag == "AcpClient" || tag == "AgentPermissionGate")) messages += message
            }
        })
        try {
            exercisePrompt(approve = true, resumeSessionId = "private-session")
        } finally {
            Logger.setLogWriters(writers)
        }

        assertTrue(messages.any { "session/load" in it })
        assertTrue(messages.any { "mode=AGENT" in it && "allow_all=off" in it })
        assertTrue(messages.any { "tool_call" in it && "category=EXECUTE" in it })
        assertTrue(messages.any { "session/request_permission" in it })
        assertTrue(messages.any { "decision=ask" in it })
        assertTrue(messages.any { it.endsWith("action=allow") })
        assertTrue(messages.any { "allow_once=true" in it })
        for (privateValue in listOf("private-session", "/tmp/acp-test", "system context", "user goal", "git push", "permission-1", "call-1")) {
            assertFalse(messages.any { privateValue in it })
        }
    }

    @Test
    fun `discovers custom skills and closes the temporary ACP session`() {
        val serverInput = PipedReader(32_768)
        val clientOutput = PipedWriter(serverInput)
        val clientInput = PipedReader(32_768)
        val serverOutput = PipedWriter(clientInput)
        val serverReader = BufferedReader(serverInput)
        val serverWriter = BufferedWriter(serverOutput)
        val client = AcpClient(
            reader = BufferedReader(clientInput),
            writer = BufferedWriter(clientOutput),
            cwd = "/tmp/acp-discovery-test",
            profile = CopilotAgent.ACP_PROFILE,
            onToken = {},
            onToolCall = {},
            onStatus = {},
            onThinking = {},
            onApprovalRequest = null,
            onSessionId = {},
            onUsage = {},
            onError = {},
        )
        val closedSession = AtomicReference<String?>()
        val server = CompletableFuture.runAsync {
            val initialize = readRequest(serverReader, "initialize")
            respond(serverWriter, initialize["id"]!!, """{"protocolVersion":1}""")
            readNotification(serverReader, "initialized")

            val newSession = readRequest(serverReader, "session/new")
            serverWriter.write(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"discovery-session","update":{"sessionUpdate":"available_commands_update","availableCommands":[{"name":"project-review","description":"Review the project","input":{"hint":"focus"}}]}}}""",
            )
            serverWriter.newLine()
            serverWriter.flush()
            respond(serverWriter, newSession["id"]!!, sessionResult("discovery-session"))

            val listPrompt = readRequest(serverReader, "session/prompt")
            assertEquals(
                "/skills list",
                listPrompt["params"]!!.jsonObject()["prompt"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content,
            )
            sendTextUpdate(serverWriter, "Available Skills\n\nproject:\n  - project-review\n    Reviews the workspace\n\nbuiltin:\n  - built-in-guide\n    Internal helper")
            respond(serverWriter, listPrompt["id"]!!, """{"stopReason":"end_turn"}""")

            val infoPrompt = readRequest(serverReader, "session/prompt")
            assertEquals(
                "/skills info project-review",
                infoPrompt["params"]!!.jsonObject()["prompt"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content,
            )
            sendTextUpdate(serverWriter, "Skill: project-review\n\nSource: Project\nLocation: /tmp/work/.github/skills/project-review/SKILL.md")
            respond(serverWriter, infoPrompt["id"]!!, """{"stopReason":"end_turn"}""")

            val close = readRequest(serverReader, "session/close")
            closedSession.set(close["params"]!!.jsonObject()["sessionId"]!!.jsonPrimitive.content)
            respond(serverWriter, close["id"]!!, "{}")
        }

        try {
            val entries = CompletableFuture.supplyAsync { client.discover() }.get(10, TimeUnit.SECONDS)
            server.get(10, TimeUnit.SECONDS)

            assertEquals(2, entries.size)
            assertEquals(AgentSlashSource.AGENT_PROJECT, entries.first { it.name == "project-review" }.source)
            assertTrue(entries.first { it.name == "project-review" }.isInvocable)
            assertEquals("/tmp/work/.github/skills/project-review/SKILL.md", entries.first { it.name == "project-review" }.location)
            assertEquals(AgentSlashSource.AGENT_BUILTIN, entries.first { it.name == "built-in-guide" }.source)
            assertFalse(entries.first { it.name == "built-in-guide" }.isInvocable)
            assertEquals("discovery-session", closedSession.get())
        } finally {
            server.cancel(true)
            serverReader.close()
            serverWriter.close()
            clientInput.close()
            clientOutput.close()
        }
    }

    @Test
    fun `plan mode switches the session mode and denies a command without asking`() {
        val cards = mutableListOf<AgentApprovalRequest>()
        val probe = runScripted(
            options = AgentRunOptions(mode = AgentMode.PLAN),
            onApprovalRequest = cards::add,
            sessionResult = """{"sessionId":"s1","modes":{"currentModeId":"$MODE_URL#agent",""" +
                """"availableModes":[{"id":"$MODE_URL#agent"},{"id":"$MODE_URL#plan"}]},$ALLOW_ALL_OFF}""",
        ) { reader, writer ->
            val setMode = readRequest(reader, "session/set_mode")
            assertEquals("$MODE_URL#plan", setMode.param("modeId"))
            respond(writer, setMode["id"]!!, "{}")

            val prompt = readRequest(reader, "session/prompt")
            sendPermissionRequest(writer, kind = "execute", command = "npm test")
            assertEquals("reject_once", selectedOption(readMessage(reader)))
            respond(writer, prompt["id"]!!, """{"stopReason":"end_turn"}""")
        }

        assertTrue(probe.result.isSuccess, probe.result.exceptionOrNull()?.message)
        assertTrue(cards.isEmpty())
        assertEquals(1, probe.statuses.size)
    }

    @Test
    fun `autopilot falls back to agent mode when the agent refuses it`() {
        val probe = runScripted(
            options = AgentRunOptions(mode = AgentMode.AUTOPILOT),
            sessionResult = """{"sessionId":"s1","configOptions":[{"id":"allow_all","currentValue":"off"},""" +
                """{"id":"mode","currentValue":"$MODE_URL#agent","options":[{"value":"$MODE_URL#agent"},{"value":"$MODE_URL#autopilot"}]}]}""",
        ) { reader, writer ->
            val setOption = readRequest(reader, "session/set_config_option")
            assertEquals("mode", setOption.param("configId"))
            assertEquals("$MODE_URL#autopilot", setOption.param("value"))
            writer.write("""{"jsonrpc":"2.0","id":${setOption["id"]},"error":{"code":-32603,"message":"disabled by policy"}}""")
            writer.newLine()
            writer.flush()

            val prompt = readRequest(reader, "session/prompt")
            respond(writer, prompt["id"]!!, """{"stopReason":"end_turn"}""")
        }

        assertTrue(probe.result.isSuccess, probe.result.exceptionOrNull()?.message)
        assertEquals(AgentMode.AGENT, probe.modeChanges.single().first)
        assertTrue(probe.modeChanges.single().second != null)
        assertTrue(probe.errors.isEmpty(), probe.errors.toString())
    }

    @Test
    fun `read-only mode fails instead of running when the agent has no matching mode`() {
        val probe = runScripted(
            options = AgentRunOptions(mode = AgentMode.ASK),
            sessionResult = """{"sessionId":"s1",$ALLOW_ALL_OFF}""",
        ) { _, _ -> }

        assertTrue(probe.result.isFailure)
        assertFalse(probe.promptSent)
    }

    @Test
    fun `authenticates with the first advertised method and starts a new session when load fails`() {
        val profile = AcpAgentProfile(
            agentName = "Test agent",
            authMethodIds = listOf("gemini-api-key", "oauth-personal"),
            nativeModes = mapOf(AgentMode.AGENT to "default"),
            shouldCreateSessionWhenLoadFails = true,
        )
        val probe = runScripted(
            options = AgentRunOptions(),
            profile = profile,
            resumeSessionId = "old-session",
            authMethods = """[{"id":"oauth-personal"}]""",
            sessionResult = """{"sessionId":"new-session","modes":{"currentModeId":"default","availableModes":[{"id":"default"},{"id":"plan"}]}}""",
            beforeSession = { reader, writer ->
                val authenticate = readRequest(reader, "authenticate")
                assertEquals("oauth-personal", authenticate.param("methodId"))
                respond(writer, authenticate["id"]!!, "{}")
                val load = readRequest(reader, "session/load")
                writer.write("""{"jsonrpc":"2.0","id":${load["id"]},"error":{"code":-32603,"message":"unknown conversation"}}""")
                writer.newLine()
                writer.flush()
            },
        ) { reader, writer ->
            val prompt = readRequest(reader, "session/prompt")
            respond(writer, prompt["id"]!!, """{"stopReason":"end_turn"}""")
        }

        assertTrue(probe.result.isSuccess, probe.result.exceptionOrNull()?.message)
        assertEquals("new-session", probe.sessionId)
    }

    @Test
    fun `ignores the conversation replayed while loading a session`() {
        val probe = runScripted(
            options = AgentRunOptions(),
            sessionResult = "{}",
            resumeSessionId = "prior-session",
            expectNewSession = false,
            beforeSession = { reader, writer ->
                val load = readRequest(reader, "session/load")
                sendTextUpdate(writer, "old answer")
                writer.write(
                    """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"prior-session",""" +
                        """"update":{"sessionUpdate":"tool_call","toolCallId":"t1","title":"echo old","kind":"execute"}}}""",
                )
                writer.newLine()
                writer.flush()
                respond(writer, load["id"]!!, """{$ALLOW_ALL_OFF}""")
            },
        ) { reader, writer ->
            val prompt = readRequest(reader, "session/prompt")
            sendTextUpdate(writer, "new answer")
            respond(writer, prompt["id"]!!, """{"stopReason":"end_turn"}""")
        }

        assertEquals("new answer", probe.result.getOrThrow())
        assertTrue(probe.toolCalls.isEmpty())
    }

    @Test
    fun `goose agent mode asks for every call and remembers an approved command by program`() {
        val cards = mutableListOf<AgentApprovalRequest>()
        val probe = runScripted(
            options = AgentRunOptions(mode = AgentMode.AGENT),
            profile = GooseAgent.ACP_PROFILE,
            onApprovalRequest = { card ->
                cards += card
                card.resolve(AgentPermissionGate.ACTION_ALLOW_SESSION)
            },
            sessionResult = """{"sessionId":"s1","configOptions":[{"id":"mode","currentValue":"smart_approve",""" +
                """"options":[{"value":"auto"},{"value":"approve"},{"value":"smart_approve"}]}]}""",
        ) { reader, writer ->
            val setMode = readRequest(reader, "session/set_config_option")
            assertEquals("mode", setMode.param("configId"))
            assertEquals("approve", setMode.param("value"))
            respond(writer, setMode["id"]!!, "{}")

            val prompt = readRequest(reader, "session/prompt")
            writer.write(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call",""" +
                    """"toolCallId":"t1","title":"Updating the greeting","rawInput":{"path":"hello.txt","before":"hi","after":"hello"},""" +
                    """"_meta":{"goose":{"toolCall":{"toolName":"developer__edit","extensionName":"developer"}}}}}}""",
            )
            writer.newLine()
            writer.flush()
            sendGoosePermissionRequest(writer, id = "p1", command = "npm test")
            assertEquals("allow_once", selectedOption(readMessage(reader)))
            sendGoosePermissionRequest(writer, id = "p2", command = "npm test -- --watch")
            assertEquals("allow_once", selectedOption(readMessage(reader)))
            respond(writer, prompt["id"]!!, """{"stopReason":"end_turn"}""")
        }

        assertTrue(probe.result.isSuccess, probe.result.exceptionOrNull()?.message)
        assertEquals("developer: shell · npm test", cards.single().toolName)
        assertEquals(ToolCallDisplay(ToolCallKind.EDIT, paths = listOf("hello.txt")), probe.toolCalls.single().display)
    }

    @Test
    fun `goose ask mode lets read-only shell commands reach a card and denies everything else`() {
        val cards = mutableListOf<AgentApprovalRequest>()
        val probe = runScripted(
            options = AgentRunOptions(mode = AgentMode.ASK),
            profile = GooseAgent.ACP_PROFILE,
            onApprovalRequest = { card ->
                cards += card
                card.resolve(AgentPermissionGate.ACTION_ALLOW)
            },
            sessionResult = """{"sessionId":"s1","configOptions":[{"id":"mode","currentValue":"auto",""" +
                """"options":[{"value":"auto"},{"value":"approve"},{"value":"smart_approve"}]}]}""",
        ) { reader, writer ->
            val setMode = readRequest(reader, "session/set_config_option")
            assertEquals("approve", setMode.param("value"))
            respond(writer, setMode["id"]!!, "{}")

            val prompt = readRequest(reader, "session/prompt")
            sendGoosePermissionRequest(writer, id = "p1", command = "rg -n main src | head")
            assertEquals("allow_once", selectedOption(readMessage(reader)))
            sendGoosePermissionRequest(writer, id = "p2", command = "rm -rf build")
            assertEquals("reject_once", selectedOption(readMessage(reader)))
            respond(writer, prompt["id"]!!, """{"stopReason":"end_turn"}""")
        }

        assertTrue(probe.result.isSuccess, probe.result.exceptionOrNull()?.message)
        assertEquals("developer: shell · rg -n main src | head", cards.single().toolName)
    }

    /** Permission request as Goose sends it: kind `other` and a `<extension>: <tool> · <detail>` title. */
    private fun sendGoosePermissionRequest(writer: BufferedWriter, id: String, command: String) {
        writer.write(
            """{"jsonrpc":"2.0","id":"$id","method":"session/request_permission","params":{"sessionId":"s1",""" +
                """"toolCall":{"toolCallId":"$id","title":"developer: shell · $command","kind":"other","status":"pending",""" +
                """"rawInput":{"command":"$command"}},"options":[{"optionId":"allow_always","kind":"allow_always","name":"allow_always"},""" +
                """{"optionId":"allow_once","kind":"allow_once","name":"allow_once"},{"optionId":"reject_once","kind":"reject_once","name":"reject_once"},""" +
                """{"optionId":"reject_always","kind":"reject_always","name":"reject_always"}]}}""",
        )
        writer.newLine()
        writer.flush()
    }

    /**
     * Runs one turn against a scripted ACP server: `initialize`, optional [beforeSession] steps,
     * `session/new` answered with [sessionResult], then [script].
     */
    private fun runScripted(
        options: AgentRunOptions,
        sessionResult: String,
        profile: AcpAgentProfile = CopilotAgent.ACP_PROFILE,
        resumeSessionId: String? = null,
        authMethods: String = "[]",
        onApprovalRequest: ((AgentApprovalRequest) -> Unit)? = null,
        expectNewSession: Boolean = true,
        beforeSession: (BufferedReader, BufferedWriter) -> Unit = { _, _ -> },
        script: (BufferedReader, BufferedWriter) -> Unit,
    ): ScriptedResult {
        val serverInput = PipedReader(32_768)
        val clientOutput = PipedWriter(serverInput)
        val clientInput = PipedReader(32_768)
        val serverOutput = PipedWriter(clientInput)
        val serverReader = BufferedReader(serverInput)
        val serverWriter = BufferedWriter(serverOutput)
        val statuses = java.util.concurrent.CopyOnWriteArrayList<String>()
        val toolCalls = java.util.concurrent.CopyOnWriteArrayList<AgentToolCall>()
        val errors = java.util.concurrent.CopyOnWriteArrayList<String>()
        val modeChanges = java.util.concurrent.CopyOnWriteArrayList<Pair<AgentMode, String?>>()
        val sessionId = AtomicReference<String?>()
        val promptSent = java.util.concurrent.atomic.AtomicBoolean(false)

        val client = AcpClient(
            reader = BufferedReader(clientInput),
            writer = BufferedWriter(clientOutput),
            cwd = "/tmp/acp-test",
            profile = profile,
            onToken = {},
            onToolCall = { toolCalls += it },
            onStatus = statuses::add,
            onThinking = {},
            onApprovalRequest = onApprovalRequest,
            onSessionId = sessionId::set,
            onUsage = {},
            onError = errors::add,
            options = options,
            onModeChanged = { mode, reason -> modeChanges += mode to reason },
        )
        val server = CompletableFuture.runAsync {
            val initialize = readRequest(serverReader, "initialize")
            respond(serverWriter, initialize["id"]!!, """{"protocolVersion":1,"authMethods":$authMethods}""")
            readNotification(serverReader, "initialized")
            beforeSession(serverReader, serverWriter)
            if (expectNewSession) {
                val newSession = readRequest(serverReader, "session/new")
                respond(serverWriter, newSession["id"]!!, sessionResult)
            }
            script(serverReader, serverWriter)
        }
        val run = CompletableFuture.supplyAsync {
            runCatching { client.run("system", "goal", resumeSessionId) }
        }
        try {
            val result = run.get(10, TimeUnit.SECONDS)
            server.get(10, TimeUnit.SECONDS)
            clientOutput.close()
            while (true) {
                val line = runCatching { serverReader.readLine() }.getOrNull() ?: break
                if (line.contains("\"session/prompt\"")) promptSent.set(true)
            }
            return ScriptedResult(result, statuses, modeChanges, sessionId.get(), promptSent.get(), toolCalls, errors)
        } finally {
            run.cancel(true)
            server.cancel(true)
            serverReader.close()
            serverWriter.close()
            clientInput.close()
            clientOutput.close()
        }
    }

    private fun sendPermissionRequest(writer: BufferedWriter, kind: String, command: String) {
        writer.write(
            """{"jsonrpc":"2.0","id":"permission-1","method":"session/request_permission","params":{"sessionId":"s1",""" +
                """"toolCall":{"kind":"$kind","toolCallId":"call-1","title":"$command","rawInput":{"command":"$command"}},""" +
                """"options":[{"optionId":"allow_once","kind":"allow_once","name":"Allow once"},{"optionId":"reject_once","kind":"reject_once","name":"Deny"}]}}""",
        )
        writer.newLine()
        writer.flush()
    }

    private fun selectedOption(response: JsonObject): String = response["result"]!!.jsonObject()["outcome"]!!.jsonObject()["optionId"]!!.jsonPrimitiveContent()

    private fun JsonObject.param(name: String): String = this["params"]!!.jsonObject()[name]!!.jsonPrimitiveContent()

    private data class ScriptedResult(
        val result: Result<String>,
        val statuses: List<String>,
        val modeChanges: List<Pair<AgentMode, String?>>,
        val sessionId: String?,
        val promptSent: Boolean,
        val toolCalls: List<AgentToolCall>,
        val errors: List<String>,
    )

    private fun exercisePrompt(
        approve: Boolean,
        resumeSessionId: String? = null,
        provideApprovalCallback: Boolean = true,
        allowAllAfterPrompt: Boolean = false,
    ): ProbeResult {
        val serverInput = PipedReader(32_768)
        val clientOutput = PipedWriter(serverInput)
        val clientInput = PipedReader(32_768)
        val serverOutput = PipedWriter(clientInput)
        val serverReader = BufferedReader(serverInput)
        val serverWriter = BufferedWriter(serverOutput)
        val tokens = mutableListOf<String>()
        val toolCalls = mutableListOf<AgentToolCall>()
        val selectedRequest = AtomicReference<AgentApprovalRequest?>()
        val requestAvailable = CountDownLatch(1)
        val selectedOptionId = AtomicReference<String?>()
        val promptText = AtomicReference<String?>()
        val loadedSession = AtomicReference(false)
        val sessionId = AtomicReference<String?>()
        val usage = AtomicReference<AgentUsage?>()

        val client = AcpClient(
            reader = BufferedReader(clientInput),
            writer = BufferedWriter(clientOutput),
            cwd = "/tmp/acp-test",
            profile = CopilotAgent.ACP_PROFILE,
            onToken = tokens::add,
            onToolCall = toolCalls::add,
            onStatus = {},
            onThinking = {},
            onApprovalRequest = if (provideApprovalCallback) {
                { request ->
                    selectedRequest.set(request)
                    requestAvailable.countDown()
                }
            } else {
                null
            },
            onSessionId = sessionId::set,
            onUsage = usage::set,
            onError = {},
        )

        val server = CompletableFuture.runAsync {
            val initialize = readRequest(serverReader, "initialize")
            respond(serverWriter, initialize["id"]!!, """{"protocolVersion":1}""")
            readNotification(serverReader, "initialized")

            if (resumeSessionId == null) {
                val newSession = readRequest(serverReader, "session/new")
                respond(serverWriter, newSession["id"]!!, sessionResult("session-1"))
            } else {
                val loadSession = readRequest(serverReader, "session/load")
                loadedSession.set(true)
                assertEquals(resumeSessionId, loadSession["params"]!!.jsonObject()["sessionId"]!!.jsonPrimitiveContent())
                respond(serverWriter, loadSession["id"]!!, sessionResult(sessionId = null))
            }

            val prompt = readRequest(serverReader, "session/prompt")
            val text = prompt["params"]!!.jsonObject()["prompt"]!!
                .jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
            promptText.set(text)
            serverWriter.write(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"session-1","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Ready"}}}}""",
            )
            serverWriter.newLine()
            serverWriter.write(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"session-1","update":{"sessionUpdate":"tool_call","title":"git push","kind":"execute","rawInput":{"command":"git push"}}}}""",
            )
            serverWriter.newLine()
            serverWriter.write(
                """{"jsonrpc":"2.0","id":"permission-1","method":"session/request_permission","params":{"sessionId":"session-1","toolCall":{"kind":"execute","toolCallId":"call-1","title":"git push","rawInput":{"command":"git push"}},"options":[{"optionId":"allow_once","kind":"allow_once","name":"Allow once"},{"optionId":"reject_once","kind":"reject_once","name":"Deny"}]}}""",
            )
            serverWriter.newLine()
            serverWriter.flush()

            val permissionResponse = readMessage(serverReader)
            selectedOptionId.set(selectedOption(permissionResponse))
            if (allowAllAfterPrompt) {
                serverWriter.write(
                    """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"session-1","update":{"sessionUpdate":"config_option_update","configOptions":[{"id":"allow_all","currentValue":"on"}]}}}""",
                )
                serverWriter.newLine()
                serverWriter.flush()
            }
            respond(
                serverWriter,
                prompt["id"]!!,
                """{"stopReason":"end_turn","usage":{"inputTokens":12,"outputTokens":5,"totalTokens":17}}""",
            )
        }

        val run = CompletableFuture.supplyAsync {
            runCatching { client.run("system context", "user goal", resumeSessionId) }
        }
        try {
            if (provideApprovalCallback) {
                assertTrue(requestAvailable.await(10, TimeUnit.SECONDS), "ACP permission request was not delivered")
                val request = checkNotNull(selectedRequest.get())
                val expectedEffect = if (approve) AgentApprovalEffect.ALLOW else AgentApprovalEffect.DENY
                val action = request.actions.first { it.effect == expectedEffect }
                assertTrue(request.resolve(action.id))
                assertFalse(request.resolve(action.id))
            }

            val result = run.get(10, TimeUnit.SECONDS)
            if (!allowAllAfterPrompt) assertEquals("Ready", result.getOrThrow())
            server.get(10, TimeUnit.SECONDS)
            if (allowAllAfterPrompt) {
                assertTrue(result.isFailure)
            }
        } finally {
            run.cancel(true)
            server.cancel(true)
            serverReader.close()
            serverWriter.close()
            clientInput.close()
            clientOutput.close()
        }

        return ProbeResult(
            output = run.getNow(Result.success(""))?.getOrDefault("").orEmpty(),
            sessionId = sessionId.get(),
            usage = usage.get(),
            tokens = tokens,
            toolCalls = toolCalls,
            promptText = promptText.get().orEmpty(),
            selectedOptionId = selectedOptionId.get(),
            selectedEffect = if (approve && provideApprovalCallback) "ALLOW" else "DENY",
            loadedSession = loadedSession.get(),
            failureMessage = run.getNow(Result.success(""))?.exceptionOrNull()?.message,
        )
    }

    private fun readRequest(reader: BufferedReader, method: String): JsonObject {
        while (true) {
            val message = readMessage(reader)
            if (message["method"]?.jsonPrimitiveContent() == method) return message
        }
    }

    private fun readNotification(reader: BufferedReader, method: String) {
        while (true) {
            val message = readMessage(reader)
            if (message["method"]?.jsonPrimitiveContent() == method) return
        }
    }

    private fun readMessage(reader: BufferedReader): JsonObject = Json.parseToJsonElement(checkNotNull(reader.readLine())).jsonObject()

    private fun respond(writer: BufferedWriter, id: kotlinx.serialization.json.JsonElement, result: String) {
        writer.write("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
        writer.newLine()
        writer.flush()
    }

    private fun sendTextUpdate(writer: BufferedWriter, text: String) {
        writer.write(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "session/update")
                put(
                    "params",
                    buildJsonObject {
                        put("sessionId", "discovery-session")
                        put(
                            "update",
                            buildJsonObject {
                                put("sessionUpdate", "agent_message_chunk")
                                put(
                                    "content",
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", text)
                                    },
                                )
                            },
                        )
                    },
                )
            }.toString(),
        )
        writer.newLine()
        writer.flush()
    }

    private fun sessionResult(sessionId: String?): String = buildString {
        append('{')
        if (sessionId != null) append(""""sessionId":"$sessionId",""")
        append(""""configOptions":[{"id":"allow_all","currentValue":"off"}]}""")
    }

    private fun kotlinx.serialization.json.JsonElement.jsonObject(): JsonObject = this as? JsonObject ?: error("Expected JSON object: $this")

    private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveContent(): String = (this as? kotlinx.serialization.json.JsonPrimitive)?.content
        ?: error("Expected JSON primitive: $this")

    private companion object {
        const val MODE_URL = "https://agentclientprotocol.com/protocol/session-modes"
        const val ALLOW_ALL_OFF = "\"configOptions\":[{\"id\":\"allow_all\",\"currentValue\":\"off\"}]"
    }

    private data class ProbeResult(
        val output: String,
        val sessionId: String?,
        val usage: AgentUsage?,
        val tokens: List<String>,
        val toolCalls: List<AgentToolCall>,
        val promptText: String,
        val selectedOptionId: String?,
        val selectedEffect: String,
        val loadedSession: Boolean,
        val failureMessage: String?,
    )
}
