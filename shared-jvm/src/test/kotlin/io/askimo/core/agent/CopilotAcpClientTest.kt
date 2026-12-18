/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class CopilotAcpClientTest {

    @Test
    fun `new session streams content and maps an allow action back to ACP`() {
        val result = exercisePrompt(approve = true)

        assertEquals("Ready", result.output)
        assertEquals("session-1", result.sessionId)
        assertEquals(12, result.usage?.inputTokens)
        assertEquals(5, result.usage?.outputTokens)
        assertTrue(result.promptText.contains("system context\n\n---\n\nuser goal"))
        assertEquals(listOf("Ready"), result.tokens)
        assertEquals("git push", result.toolNames.single())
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
    fun `discovers custom skills and closes the temporary ACP session`() {
        val serverInput = PipedReader(32_768)
        val clientOutput = PipedWriter(serverInput)
        val clientInput = PipedReader(32_768)
        val serverOutput = PipedWriter(clientInput)
        val serverReader = BufferedReader(serverInput)
        val serverWriter = BufferedWriter(serverOutput)
        val client = CopilotAcpClient(
            reader = BufferedReader(clientInput),
            writer = BufferedWriter(clientOutput),
            cwd = "/tmp/acp-discovery-test",
            onToken = {},
            onToolCall = { _, _ -> },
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
            assertTrue(entries.first { it.name == "project-review" }.invocable)
            assertEquals("/tmp/work/.github/skills/project-review/SKILL.md", entries.first { it.name == "project-review" }.location)
            assertEquals(AgentSlashSource.AGENT_BUILTIN, entries.first { it.name == "built-in-guide" }.source)
            assertFalse(entries.first { it.name == "built-in-guide" }.invocable)
            assertEquals("discovery-session", closedSession.get())
        } finally {
            server.cancel(true)
            serverReader.close()
            serverWriter.close()
            clientInput.close()
            clientOutput.close()
        }
    }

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
        val toolNames = mutableListOf<String>()
        val selectedRequest = AtomicReference<AgentApprovalRequest?>()
        val requestAvailable = CountDownLatch(1)
        val selectedOptionId = AtomicReference<String?>()
        val promptText = AtomicReference<String?>()
        val loadedSession = AtomicReference(false)
        val sessionId = AtomicReference<String?>()
        val usage = AtomicReference<AgentUsage?>()

        val client = CopilotAcpClient(
            reader = BufferedReader(clientInput),
            writer = BufferedWriter(clientOutput),
            cwd = "/tmp/acp-test",
            onToken = tokens::add,
            onToolCall = { name, _ -> toolNames += name },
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
            selectedOptionId.set(permissionResponse["result"]!!.jsonObject()["optionId"]!!.jsonPrimitiveContent())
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
            toolNames = toolNames,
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

    private data class ProbeResult(
        val output: String,
        val sessionId: String?,
        val usage: AgentUsage?,
        val tokens: List<String>,
        val toolNames: List<String>,
        val promptText: String,
        val selectedOptionId: String?,
        val selectedEffect: String,
        val loadedSession: Boolean,
        val failureMessage: String?,
    )
}
