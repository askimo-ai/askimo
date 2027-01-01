/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.agent.tool.ToolSpecification
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.Content
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.invocation.InvocationContext
import dev.langchain4j.memory.ChatMemory
import dev.langchain4j.model.chat.response.ChatResponse
import dev.langchain4j.model.chat.response.PartialResponse
import dev.langchain4j.model.chat.response.PartialResponseContext
import dev.langchain4j.model.chat.response.PartialThinking
import dev.langchain4j.model.chat.response.PartialThinkingContext
import dev.langchain4j.model.chat.response.PartialToolCall
import dev.langchain4j.model.chat.response.PartialToolCallContext
import dev.langchain4j.service.TokenStream
import dev.langchain4j.service.tool.BeforeToolExecution
import dev.langchain4j.service.tool.ToolExecution
import io.askimo.core.context.AppContext
import io.askimo.core.context.ExecutionMode
import io.askimo.core.exception.ToolExecutionException
import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolSource
import io.askimo.core.util.AskimoHome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.BiConsumer
import java.util.function.Consumer
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Regression tests for the tool-approval guardrail in [sendStreamingMessageWithCallback]:
 * on denial/timeout, every unresolved `tool_use` request from the current AI turn must get a
 * synthetic [ToolExecutionResultMessage] appended to [ChatMemory] — not just the single request
 * whose approval callback happened to fire — otherwise Anthropic rejects the next turn with
 * "tool_use ids were found without tool_result blocks" for the sibling request(s).
 *
 * Uses a hand-rolled [TokenStream] fake (not a model/network call) so the full approval
 * control-flow inside `sendStreamingMessageWithCallback` runs for real, driven synchronously
 * by the test.
 */
class ChatClientExtensionsToolApprovalTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var testBaseScope: AskimoHome.TestBaseScope

    @BeforeEach
    fun setUp() {
        testBaseScope = AskimoHome.withTestBase(tempDir)
        AppContext.reset()
        AppContext.initialize(ExecutionMode.STATELESS_MODE)
    }

    @AfterEach
    fun tearDown() {
        AppContext.reset()
        testBaseScope.close()
    }

    /** Minimal recording [ChatMemory] fake — only [add] is exercised by the code under test. */
    private class FakeChatMemory : ChatMemory {
        val added = mutableListOf<ChatMessage>()
        override fun id(): Any = "test-session"
        override fun add(message: ChatMessage) {
            added += message
        }
        override fun messages(): List<ChatMessage> = added
        override fun clear() = added.clear()
    }

    /** Minimal, synchronous [TokenStream] fake: records handlers, drives them on [start]. */
    private class FakeTokenStream(private val drive: FakeTokenStream.() -> Unit) : TokenStream {
        var completeResponseHandler: Consumer<ChatResponse>? = null
        var beforeToolExecutionHandler: Consumer<BeforeToolExecution>? = null
        var toolExecutedHandler: Consumer<ToolExecution>? = null
        var errorHandler: Consumer<Throwable>? = null

        override fun onPartialResponse(partialResponseHandler: Consumer<String>) = this
        override fun onPartialThinking(partialThinkingHandler: Consumer<PartialThinking>) = this
        override fun onPartialResponseWithContext(handler: BiConsumer<PartialResponse, PartialResponseContext>) = this
        override fun onPartialThinkingWithContext(handler: BiConsumer<PartialThinking, PartialThinkingContext>) = this
        override fun onPartialToolCallWithContext(handler: BiConsumer<PartialToolCall, PartialToolCallContext>) = this
        override fun onRetrieved(contentHandler: Consumer<List<dev.langchain4j.rag.content.Content>>) = this
        override fun beforeToolExecution(beforeToolExecutionHandler: Consumer<BeforeToolExecution>): TokenStream {
            this.beforeToolExecutionHandler = beforeToolExecutionHandler
            return this
        }
        override fun onToolExecuted(toolExecuteHandler: Consumer<ToolExecution>): TokenStream {
            this.toolExecutedHandler = toolExecuteHandler
            return this
        }
        override fun onCompleteResponse(completeResponseHandler: Consumer<ChatResponse>): TokenStream {
            this.completeResponseHandler = completeResponseHandler
            return this
        }
        override fun onError(errorHandler: Consumer<Throwable>): TokenStream {
            this.errorHandler = errorHandler
            return this
        }
        override fun ignoreErrors() = this
        override fun start() = drive()
    }

    private fun toolRequest(id: String, name: String) = ToolExecutionRequest.builder()
        .id(id)
        .name(name)
        .arguments("{}")
        .build()

    /** A [ToolConfig] requiring approval, matching [name] — needed so the guardrail actually triggers. */
    private fun requireApprovalConfig(name: String) = ToolConfig(
        specification = ToolSpecification.builder().name(name).build(),
        category = ToolCategory.DATABASE,
        strategy = 0,
        source = ToolSource.ASKIMO_BUILTIN,
        approvalPolicy = ToolApprovalPolicy.REQUIRE_APPROVAL,
    )

    /**
     * A [ToolConfig] with the given [category] and [approvalPolicy], matching [name] — used to
     * exercise the `effectivePolicy` resolution (category default vs. explicit override) in
     * isolation from the approval guardrail itself.
     */
    private fun toolConfigWith(
        name: String,
        category: ToolCategory,
        approvalPolicy: ToolApprovalPolicy,
    ) = ToolConfig(
        specification = ToolSpecification.builder().name(name).build(),
        category = category,
        strategy = 0,
        source = ToolSource.ASKIMO_BUILTIN,
        approvalPolicy = approvalPolicy,
    )

    private fun beforeToolExecution(request: ToolExecutionRequest) = BeforeToolExecution.builder()
        .request(request)
        .invocationContext(InvocationContext.builder().build())
        .build()

    @Test
    fun `denying one of two parallel tool calls appends synthetic results for both`() {
        val chatMemory = FakeChatMemory()
        val requestA = toolRequest("call_A", "toolA")
        val requestB = toolRequest("call_B", "toolB")

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                // Simulates LangChain4j's real behavior: the AiMessage requesting both parallel
                // tool calls is persisted to chatMemory *before* beforeToolExecution fires for
                // any of its requests — `onCompleteResponse` is the terminal callback and would
                // only fire *after* all tool rounds complete, so it must NOT be invoked here;
                // denial aborts the turn before a final response is ever produced.
                chatMemory.add(AiMessage.from(listOf(requestA, requestB)))
                // Framework invokes beforeToolExecution for the first request; denial aborts
                // the loop before toolB's beforeToolExecution ever fires.
                beforeToolExecutionHandler?.accept(beforeToolExecution(requestA))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("toolA"), requireApprovalConfig("toolB")),
                onToolApprovalRequired = { _, _, _, deny -> deny() },
                chatMemory = chatMemory,
            )
        }

        // Both sibling tool_use ids must have a matching tool_result — not just requestA's.
        val resultIds = chatMemory.added.filterIsInstance<ToolExecutionResultMessage>().map { it.id() }
        assertTrue(requestA.id() in resultIds, "Expected a tool_result for requestA (${requestA.id()}), got: $resultIds")
        assertTrue(requestB.id() in resultIds, "Expected a tool_result for requestB (${requestB.id()}), got: $resultIds")
    }

    @Test
    fun `denying the only tool call appends exactly one synthetic result`() {
        val chatMemory = FakeChatMemory()
        val request = toolRequest("call_solo", "toolSolo")

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                // Simulates LangChain4j persisting the tool-calling AiMessage to chatMemory
                // before beforeToolExecution fires — see comment in the test above.
                chatMemory.add(AiMessage.from(listOf(request)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(request))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("toolSolo")),
                onToolApprovalRequired = { _, _, _, deny -> deny() },
                chatMemory = chatMemory,
            )
        }

        val resultIds = chatMemory.added.filterIsInstance<ToolExecutionResultMessage>().map { it.id() }
        assertTrue(resultIds == listOf(request.id()), "Expected exactly one tool_result for ${request.id()}, got: $resultIds")
    }

    @Test
    fun `approval timeout appends synthetic results for all pending requests`() {
        val chatMemory = FakeChatMemory()
        val requestA = toolRequest("call_A", "toolA")
        val requestB = toolRequest("call_B", "toolB")

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                // Simulates LangChain4j persisting the tool-calling AiMessage before
                // beforeToolExecution fires — see comment in the denial test above.
                chatMemory.add(AiMessage.from(listOf(requestA, requestB)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(requestA))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("toolA"), requireApprovalConfig("toolB")),
                // Never invokes approve/deny — forces the timeout branch, independent from
                // the denial branch exercised by the tests above.
                onToolApprovalRequired = { _, _, _, _ -> },
                // Tiny timeout so this test doesn't actually wait out the real 120s default.
                toolApprovalTimeoutMs = 50L,
                chatMemory = chatMemory,
            )
        }

        // Both sibling tool_use ids must have a matching tool_result — not just requestA's.
        val resultIds = chatMemory.added.filterIsInstance<ToolExecutionResultMessage>().map { it.id() }
        assertTrue(requestA.id() in resultIds, "Expected a tool_result for requestA (${requestA.id()}), got: $resultIds")
        assertTrue(requestB.id() in resultIds, "Expected a tool_result for requestB (${requestB.id()}), got: $resultIds")
    }

    /**
     * Companion to the test above: a sibling whose `beforeToolExecution` already fired
     * `onToolStarted` (creating a RUNNING timeline entry) must also get an `onToolFinished`
     * notification on timeout/denial — not just a synthetic `chatMemory` result — otherwise its
     * RUNNING entry is never flipped to DONE/failed in the persisted timeline.
     */
    @Test
    fun `approval timeout notifies onToolFinished for every pending sibling request`() {
        val chatMemory = FakeChatMemory()
        val requestA = toolRequest("call_A", "toolA")
        val requestB = toolRequest("call_B", "toolB")
        val finishedIds = mutableListOf<String>()

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(requestA, requestB)))
                // Simulates both siblings already having started (e.g. the model requested
                // both in parallel and the framework invoked beforeToolExecution for each
                // before either finished) — only requestB then blocks on approval and times out.
                beforeToolExecutionHandler?.accept(beforeToolExecution(requestA))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("toolA"), requireApprovalConfig("toolB")),
                onToolApprovalRequired = { _, _, _, _ -> },
                onToolFinished = { id, _, _, _, _ -> finishedIds += id },
                toolApprovalTimeoutMs = 50L,
                chatMemory = chatMemory,
            )
        }

        assertEquals(
            setOf(requestA.id(), requestB.id()),
            finishedIds.toSet(),
            "Expected onToolFinished for every pending sibling request, got: $finishedIds",
        )
    }

    /**
     * `onToolApprovalTimedOut` must fire immediately on timeout — before awaiting
     * `onToolFinishedAwaitable`'s completion future, which can itself block for up to
     * `toolApprovalTimeoutMs`. Otherwise a caller clearing UI state in `onToolApprovalTimedOut`
     * would see it stay visible for up to twice the configured timeout.
     *
     * Runs the call under test on a separate executor and coordinates via a latch/a
     * test-controlled [CompletableFuture] — not elapsed-time margins — so this can't flake
     * under a loaded CI worker: `future` only completes when *this test* completes it, so an
     * implementation that actually awaits it is guaranteed to still be blocked (task not done)
     * right after `onToolFinishedAwaitable` fires, while one that ignores the returned future
     * completes almost immediately regardless of scheduling delays.
     */
    @Test
    fun `approval timeout invokes onToolApprovalTimedOut before awaiting onToolFinishedAwaitable, both exactly once`() {
        val chatMemory = FakeChatMemory()
        val request = toolRequest("call_solo", "toolTimeout")
        val invocationOrder = mutableListOf<String>()
        var toolFinishedCalls = 0
        var timedOutCalls = 0
        var toolFinishedHasFailed: Boolean? = null

        val awaitableInvoked = CountDownLatch(1)
        val future = CompletableFuture<Unit>()

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(request)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(request))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        val executor = Executors.newSingleThreadExecutor()
        try {
            val callTask = executor.submit {
                assertFailsWith<ToolExecutionException> {
                    chatClient.sendStreamingMessageWithCallback(
                        userContents = listOf(),
                        resolvedTools = listOf(requireApprovalConfig("toolTimeout")),
                        // Never invokes approve/deny — forces the timeout branch.
                        onToolApprovalRequired = { _, _, _, _ -> },
                        onToolFinishedAwaitable = { _, _, _, _, hasFailed ->
                            toolFinishedCalls++
                            toolFinishedHasFailed = hasFailed
                            invocationOrder += "onToolFinishedAwaitable"
                            awaitableInvoked.countDown()
                            future
                        },
                        onToolApprovalTimedOut = {
                            timedOutCalls++
                            invocationOrder += "onToolApprovalTimedOut"
                        },
                        // Large relative to the latch/executor coordination below: the completion
                        // await inside the implementation must not self-timeout before this test
                        // explicitly completes `future` — see the isDone check further down.
                        toolApprovalTimeoutMs = 1000L,
                        chatMemory = chatMemory,
                    )
                }
            }

            assertTrue(
                awaitableInvoked.await(5, TimeUnit.SECONDS),
                "Timed out waiting for onToolFinishedAwaitable to be invoked",
            )

            // `future` is still incomplete at this point (we only complete it below), so a caller
            // that actually awaits it must still be blocked — not yet done — no matter how slow
            // this check runs under CI load.
            assertTrue(
                !callTask.isDone,
                "Expected the call to still be blocked awaiting onToolFinishedAwaitable's future, " +
                    "but it already completed — meaning the future was never actually awaited",
            )

            future.complete(Unit)
            callTask.get(5, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }

        assertEquals(1, toolFinishedCalls, "Expected onToolFinishedAwaitable to be invoked exactly once, got $toolFinishedCalls")
        assertEquals(1, timedOutCalls, "Expected onToolApprovalTimedOut to be invoked exactly once, got $timedOutCalls")
        assertEquals(true, toolFinishedHasFailed, "Expected onToolFinishedAwaitable's hasFailed to be true on timeout")
        assertEquals(
            listOf("onToolApprovalTimedOut", "onToolFinishedAwaitable"),
            invocationOrder,
            "Expected onToolApprovalTimedOut to fire immediately on timeout, before awaiting onToolFinishedAwaitable's completion future",
        )
    }

    /**
     * `id` ([ToolExecutionRequest.id]) must correlate `onToolStarted`/`onToolFinished` pairs, not
     * `(toolName, arguments)` — the model can issue the exact same tool with identical arguments
     * twice in one parallel batch, which `(toolName, arguments)` can't disambiguate but each
     * call's unique id can.
     */
    @Test
    fun `onToolStarted and onToolFinished correlate by id, not toolName plus arguments`() {
        val chatMemory = FakeChatMemory()
        // Same tool name AND same arguments — only the id differs between the two calls.
        val requestA = toolRequest("call_1", "duplicateTool")
        val requestB = toolRequest("call_2", "duplicateTool")

        val startedIds = mutableListOf<String>()
        val finishedIds = mutableListOf<String>()

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(requestA, requestB)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(requestA))
                beforeToolExecutionHandler?.accept(beforeToolExecution(requestB))
                toolExecutedHandler?.accept(
                    ToolExecution.builder().request(requestB).result("result-B")
                        .invocationContext(InvocationContext.builder().build()).build(),
                )
                toolExecutedHandler?.accept(
                    ToolExecution.builder().request(requestA).result("result-A")
                        .invocationContext(InvocationContext.builder().build()).build(),
                )
                completeResponseHandler?.accept(
                    ChatResponse.builder().aiMessage(AiMessage.from("done")).build(),
                )
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        chatClient.sendStreamingMessageWithCallback(
            userContents = listOf(),
            onToolStarted = { id, _, _ -> startedIds += id },
            onToolFinished = { id, _, _, _, _ -> finishedIds += id },
            chatMemory = chatMemory,
        )

        assertEquals(listOf("call_1", "call_2"), startedIds, "Expected both distinct call ids to be reported as started")
        assertEquals(listOf("call_2", "call_1"), finishedIds, "Expected both distinct call ids to be reported as finished, in completion order")
    }

    /**
     * Companion to the timeout test above: denial must still notify `onToolFinishedAwaitable` (so UI
     * state like a RUNNING tool entry gets flipped to DONE/failed) but must NOT invoke
     * `onToolApprovalTimedOut` — that callback exists solely to clear pending-approval UI state
     * left behind by a timeout, which never applies on an explicit deny.
     */
    @Test
    fun `approval denial invokes onToolFinishedAwaitable but never onToolApprovalTimedOut`() {
        val chatMemory = FakeChatMemory()
        val request = toolRequest("call_deny", "toolDeny")
        var toolFinishedCalls = 0
        var timedOutCalls = 0
        var toolFinishedHasFailed: Boolean? = null

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(request)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(request))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("toolDeny")),
                onToolApprovalRequired = { _, _, _, deny -> deny() },
                onToolFinishedAwaitable = { _, _, _, _, hasFailed ->
                    toolFinishedCalls++
                    toolFinishedHasFailed = hasFailed
                    CompletableFuture.completedFuture(Unit)
                },
                onToolApprovalTimedOut = {
                    timedOutCalls++
                },
                chatMemory = chatMemory,
            )
        }

        assertEquals(1, toolFinishedCalls, "Expected onToolFinishedAwaitable to be invoked exactly once on denial, got $toolFinishedCalls")
        assertEquals(true, toolFinishedHasFailed, "Expected onToolFinishedAwaitable's hasFailed to be true on denial")
        assertEquals(0, timedOutCalls, "onToolApprovalTimedOut must never fire on explicit denial, got $timedOutCalls calls")
    }

    @Test
    fun `denial after a sibling already finished terminates only the unfinished requests`() {
        val chatMemory = FakeChatMemory()
        val autoRequest = toolRequest("call_auto", "autoTool")
        val deniedRequest = toolRequest("call_denied", "deniedTool")
        val pendingRequest = toolRequest("call_pending", "pendingTool")
        val finished = mutableListOf<Pair<String, Boolean>>()

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(autoRequest, deniedRequest, pendingRequest)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(autoRequest))
                toolExecutedHandler?.accept(
                    ToolExecution.builder().request(autoRequest).result("auto-result")
                        .invocationContext(InvocationContext.builder().build()).build(),
                )
                beforeToolExecutionHandler?.accept(beforeToolExecution(deniedRequest))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("deniedTool"), requireApprovalConfig("pendingTool")),
                onToolApprovalRequired = { _, _, _, deny -> deny() },
                onToolFinished = { id, _, _, _, hasFailed -> finished += id to hasFailed },
                chatMemory = chatMemory,
            )
        }

        val resultIds = chatMemory.added.filterIsInstance<ToolExecutionResultMessage>().map { it.id() }
        assertEquals(listOf("call_denied", "call_pending"), resultIds.sorted())
        assertEquals(
            listOf("call_auto" to false, "call_denied" to true, "call_pending" to true),
            finished.sortedBy { it.first },
            "The finished sibling is reported once, by its own execution",
        )
    }

    @Test
    fun `without chat memory a denial still finishes the current request`() {
        val request = toolRequest("call_no_memory", "toolNoMemory")
        val finished = mutableListOf<Pair<String, String?>>()

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                beforeToolExecutionHandler?.accept(beforeToolExecution(request))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        val error = assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("toolNoMemory")),
                onToolApprovalRequired = { _, _, _, deny -> deny() },
                onToolFinished = { id, _, _, result, _ -> finished += id to result },
            )
        }

        assertEquals(listOf("call_no_memory"), finished.map { it.first })
        assertTrue(finished.single().second.orEmpty().isNotBlank(), "The denial message is reported as the result")
        assertEquals("toolNoMemory", error.toolName)
        assertEquals(finished.single().second, error.errorDetails)
    }

    @Test
    @Timeout(10, unit = TimeUnit.SECONDS)
    fun `a throwing approval callback is treated as a denial, not a timeout`() {
        val chatMemory = FakeChatMemory()
        val requestA = toolRequest("call_A", "toolA")
        val requestB = toolRequest("call_B", "toolB")
        val finishedIds = mutableListOf<String>()
        var timedOutCalls = 0

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(requestA, requestB)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(requestA))
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        assertFailsWith<ToolExecutionException> {
            chatClient.sendStreamingMessageWithCallback(
                userContents = listOf(),
                resolvedTools = listOf(requireApprovalConfig("toolA"), requireApprovalConfig("toolB")),
                onToolApprovalRequired = { _, _, _, _ -> error("approval UI failed") },
                onToolApprovalTimedOut = { timedOutCalls++ },
                onToolFinished = { id, _, _, _, _ -> finishedIds += id },
                // A timeout would outlast the test's @Timeout.
                toolApprovalTimeoutMs = 60_000L,
                chatMemory = chatMemory,
            )
        }

        val resultIds = chatMemory.added.filterIsInstance<ToolExecutionResultMessage>().map { it.id() }
        assertEquals(listOf("call_A", "call_B"), resultIds.sorted())
        assertEquals(listOf("call_A", "call_B"), finishedIds.sorted())
        assertEquals(0, timedOutCalls)
    }

    // ── effectivePolicy resolution (ToolApprovalPolicy x ToolCategory) ──────────────────────

    /**
     * Drives a single tool call end-to-end (before → executed → complete response) and records
     * whether [onToolApprovalRequired] was invoked — i.e. whether the resolved `effectivePolicy`
     * for [toolConfig] required approval. Approves immediately if asked, so the call always
     * completes successfully and never throws.
     */
    private fun runSingleToolCallAndCheckApprovalRequested(toolConfig: ToolConfig): Boolean {
        val chatMemory = FakeChatMemory()
        val request = toolRequest("call_1", toolConfig.specification.name())
        var approvalRequested = false

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(request)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(request))
                toolExecutedHandler?.accept(
                    ToolExecution.builder().request(request).result("ok")
                        .invocationContext(InvocationContext.builder().build()).build(),
                )
                completeResponseHandler?.accept(
                    ChatResponse.builder().aiMessage(AiMessage.from("done")).build(),
                )
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        chatClient.sendStreamingMessageWithCallback(
            userContents = listOf(),
            resolvedTools = listOf(toolConfig),
            onToolApprovalRequired = { _, _, approve, _ ->
                approvalRequested = true
                approve()
            },
            chatMemory = chatMemory,
        )

        return approvalRequested
    }

    @Test
    fun `DEFAULT policy on a mutating category (FILE_WRITE) tool requires approval`() {
        val toolConfig = toolConfigWith("writeFile", ToolCategory.FILE_WRITE, ToolApprovalPolicy.DEFAULT)
        assertTrue(
            runSingleToolCallAndCheckApprovalRequested(toolConfig),
            "Expected DEFAULT policy to inherit FILE_WRITE's category default (REQUIRE_APPROVAL)",
        )
    }

    @Test
    fun `DEFAULT policy on a mutating category (EXECUTE) tool requires approval`() {
        val toolConfig = toolConfigWith("runCommand", ToolCategory.EXECUTE, ToolApprovalPolicy.DEFAULT)
        assertTrue(
            runSingleToolCallAndCheckApprovalRequested(toolConfig),
            "Expected DEFAULT policy to inherit EXECUTE's category default (REQUIRE_APPROVAL)",
        )
    }

    @Test
    fun `DEFAULT policy on a non-mutating category (DATABASE) tool runs without approval`() {
        val toolConfig = toolConfigWith("queryDb", ToolCategory.DATABASE, ToolApprovalPolicy.DEFAULT)
        assertTrue(
            !runSingleToolCallAndCheckApprovalRequested(toolConfig),
            "Expected DEFAULT policy on a non-mutating category to auto-run without approval",
        )
    }

    @Test
    fun `ALWAYS_AUTO policy bypasses approval even for a mutating category (FILE_WRITE) tool`() {
        val toolConfig = toolConfigWith("writeFile", ToolCategory.FILE_WRITE, ToolApprovalPolicy.ALWAYS_AUTO)
        assertTrue(
            !runSingleToolCallAndCheckApprovalRequested(toolConfig),
            "Expected ALWAYS_AUTO to override FILE_WRITE's category default and skip approval",
        )
    }

    @Test
    fun `ALWAYS_AUTO policy bypasses approval even for a mutating category (EXECUTE) tool`() {
        val toolConfig = toolConfigWith("runCommand", ToolCategory.EXECUTE, ToolApprovalPolicy.ALWAYS_AUTO)
        assertTrue(
            !runSingleToolCallAndCheckApprovalRequested(toolConfig),
            "Expected ALWAYS_AUTO to override EXECUTE's category default and skip approval",
        )
    }

    @Test
    fun `REQUIRE_APPROVAL policy forces approval even on a non-mutating category (DATABASE) tool`() {
        val toolConfig = toolConfigWith("queryDb", ToolCategory.DATABASE, ToolApprovalPolicy.REQUIRE_APPROVAL)
        assertTrue(
            runSingleToolCallAndCheckApprovalRequested(toolConfig),
            "Expected an explicit REQUIRE_APPROVAL override to always require approval, regardless of category",
        )
    }

    @Test
    fun `no onToolApprovalRequired callback means no tool ever pauses for approval`() {
        // Even a FILE_WRITE/DEFAULT tool (which would otherwise require approval) must run
        // freely when the caller never supplied an onToolApprovalRequired callback at all —
        // this is the "approval checks disabled" escape hatch used by callers that don't wire
        // up an approval UI (e.g. CLI/non-interactive contexts).
        val chatMemory = FakeChatMemory()
        val request = toolRequest("call_1", "writeFile")
        val toolConfig = toolConfigWith("writeFile", ToolCategory.FILE_WRITE, ToolApprovalPolicy.DEFAULT)

        val chatClient = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream {
                chatMemory.add(AiMessage.from(listOf(request)))
                beforeToolExecutionHandler?.accept(beforeToolExecution(request))
                toolExecutedHandler?.accept(
                    ToolExecution.builder().request(request).result("ok")
                        .invocationContext(InvocationContext.builder().build()).build(),
                )
                completeResponseHandler?.accept(
                    ChatResponse.builder().aiMessage(AiMessage.from("done")).build(),
                )
            }

            override fun sendMessage(prompt: String): String = error("not used")
        }

        // Must complete without throwing — i.e. the tool ran without ever pausing for approval,
        // since no onToolApprovalRequired callback was supplied. (FakeTokenStream doesn't wire
        // up onPartialResponse, so the returned text itself isn't asserted here.)
        chatClient.sendStreamingMessageWithCallback(
            userContents = listOf(),
            resolvedTools = listOf(toolConfig),
            chatMemory = chatMemory,
        )
    }
}
