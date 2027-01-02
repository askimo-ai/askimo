/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.image.Image
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.Content
import dev.langchain4j.model.chat.response.ChatResponse
import dev.langchain4j.model.chat.response.PartialResponse
import dev.langchain4j.model.chat.response.PartialResponseContext
import dev.langchain4j.model.chat.response.PartialThinking
import dev.langchain4j.model.chat.response.PartialThinkingContext
import dev.langchain4j.model.chat.response.PartialToolCall
import dev.langchain4j.model.chat.response.PartialToolCallContext
import dev.langchain4j.model.chat.response.StreamingHandle
import dev.langchain4j.model.image.ImageModel
import dev.langchain4j.model.output.Response
import dev.langchain4j.service.TokenStream
import dev.langchain4j.service.tool.BeforeToolExecution
import dev.langchain4j.service.tool.ToolExecution
import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.chat.dto.ChatMessageDTO
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.service.ChatDirectiveService
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.chat.service.SessionChatContext
import io.askimo.core.context.AppContext
import io.askimo.core.context.AppContextParams
import io.askimo.core.context.ExecutionMode
import io.askimo.core.context.MessageRole
import io.askimo.core.memory.TokenAwareSummarizingMemory
import io.askimo.core.providers.ChatClient
import io.askimo.core.providers.ConfigurationErrorException
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.NoopProviderSettings
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.ProxyChatContext
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.chat.CreationMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.BiConsumer
import java.util.function.Consumer
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@AskimoTestHome
class SessionManagerSendMessageTest {
    private lateinit var appContext: AppContext
    private val service = mock<ChatSessionService>()
    private val directiveService = mock<ChatDirectiveService>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var manager: SessionManager
    private val userMessage = ChatMessageDTO(id = "user-1", content = "Question", isUser = true, timestamp = null)
    private val savedMessageId = AtomicReference<String>()

    @BeforeEach
    fun setUp() {
        AppContext.reset()
        appContext = AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams.noOp())
        manager = SessionManager(service, scope, directiveService)
        whenever(service.prepareContextAndGetPromptForChat(any(), any(), any())).thenReturn(emptyList())
        whenever(service.saveAiResponse(any(), any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), any()))
            .doAnswer { call ->
                savedMessageId.set(call.getArgument(2))
                ChatMessage(
                    id = "saved",
                    sessionId = call.getArgument(0),
                    role = MessageRole.ASSISTANT,
                    content = call.getArgument(1),
                    isFailed = call.getArgument(3),
                    contentBlocks = call.getArgument(8),
                )
            }
    }

    @AfterEach
    fun tearDown() {
        manager.getActiveThread("s1")?.let {
            if (!it.isComplete.value) manager.stopStream("s1")
            runBlocking { withTimeout(5_000) { it.job.join() } }
        }
        scope.cancel()
        AppContext.reset()
    }

    private fun send(mode: CreationMode = CreationMode.Chat): String? = manager.sendMessage(null, mode, "s1", userMessage, true)

    private fun useStream(drive: FakeTokenStream.() -> Unit) {
        val client = object : ChatClient {
            override fun sendMessageStreaming(userContents: List<Content>): TokenStream = FakeTokenStream(drive)
            override fun sendMessage(prompt: String): String = error("not used")
        }
        whenever(service.getOrCreateContextForSession("s1"))
            .thenReturn(SessionChatContext(client, mock<TokenAwareSummarizingMemory>()))
    }

    private fun await(thread: SessionManager.StreamingThread) {
        runBlocking { withTimeout(5_000) { thread.job.join() } }
    }

    @Test
    fun `first send persists selected session settings before preparing the prompt`() {
        whenever(service.prepareContextAndGetPromptForChat(any(), any(), any())).thenThrow(IllegalStateException("setup"))
        assertFailsWith<IllegalStateException> {
            manager.sendMessage(null, CreationMode.Chat, "s1", userMessage, true, setOf("server"), "directive", listOf("collection"))
        }
        val order = inOrder(service)
        order.verify(service).createSession(any())
        order.verify(service).updateSessionDirective("s1", "directive")
        order.verify(service).updateSessionActiveResourceCollections("s1", listOf("collection"))
        order.verify(service).updateSessionEnabledMcpServers("s1", listOf("server"))
        order.verify(service).prepareContextAndGetPromptForChat("s1", userMessage, true)
        assertNull(manager.getActiveThread("s1"))
    }

    @Test
    fun `failed prompt setup releases reservation for retry`() {
        manager.setActiveSession("s1")
        whenever(service.prepareContextAndGetPromptForChat(any(), any(), any()))
            .thenThrow(IllegalStateException("setup"))
            .thenReturn(emptyList())
        useStream { complete("recovered") }
        assertFailsWith<IllegalStateException> { send() }
        assertNull(manager.getActiveThread("s1"))
        assertNotNull(send())
        val thread = assertNotNull(manager.getActiveThread("s1"))
        await(thread)
        assertEquals("recovered", thread.savedMessage.value?.content)
    }

    @Test
    fun `second send is rejected while first reserves the session during prompt setup`() {
        manager.setActiveSession("s1")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        useStream { complete("done") }
        whenever(service.prepareContextAndGetPromptForChat(any(), any(), any())).doAnswer {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            emptyList<Content>()
        }
        try {
            val first = executor.submit<String?> { send() }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertNull(send())
            release.countDown()
            assertNotNull(first.get(5, TimeUnit.SECONDS))
            await(assertNotNull(manager.getActiveThread("s1")))
            verify(service, times(1)).prepareContextAndGetPromptForChat("s1", userMessage, true)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `successful stream persists ordered text and completed tool before publishing completion`() {
        manager.setActiveSession("s1")
        useStream {
            token("intro")
            tool()
            token("outro")
            complete()
        }
        assertNotNull(send())
        val thread = assertNotNull(manager.getActiveThread("s1"))
        await(thread)
        val saved = assertNotNull(thread.savedMessage.value)
        assertTrue(thread.isComplete.value)
        assertEquals("introoutro", saved.content)
        assertEquals(3, saved.contentBlocks.size)
        assertEquals("intro", (saved.contentBlocks[0] as TurnTimelineEntry.Token).text)
        assertEquals(ToolCallStatus.DONE, (saved.contentBlocks[1] as TurnTimelineEntry.Tool).toolCall.status)
        assertEquals("outro", (saved.contentBlocks[2] as TurnTimelineEntry.Token).text)
        assertEquals(thread, manager.getActiveThread("s1"))
    }

    @Test
    fun `stop after partial output persists drained content without failure`() {
        manager.setActiveSession("s1")
        val emitted = CountDownLatch(1)
        useStream {
            token("partial")
            emitted.countDown()
        }
        assertNotNull(send())
        val thread = assertNotNull(manager.getActiveThread("s1"))
        assertTrue(emitted.await(5, TimeUnit.SECONDS))
        manager.stopStream("s1")
        await(thread)
        val saved = assertNotNull(thread.savedMessage.value)
        assertEquals("partial", saved.content)
        assertFalse(saved.isFailed)
        assertEquals(listOf(TurnTimelineEntry.Token("partial")), saved.contentBlocks)
        assertTrue(thread.isComplete.value)
        assertNull(manager.getActiveThread("s1"))
    }

    @Test
    fun `fast configuration failure keeps saved failed reply available to subscriber`() {
        manager.setActiveSession("s1")
        whenever(service.getOrCreateContextForSession("s1")).thenThrow(ConfigurationErrorException("Bad configuration"))
        assertNotNull(send())
        val thread = assertNotNull(manager.getActiveThread("s1"))
        await(thread)
        assertTrue(thread.isComplete.value)
        assertEquals("Bad configuration", thread.savedMessage.value?.content)
        assertEquals(true, thread.savedMessage.value?.isFailed)
        assertEquals(thread, manager.getActiveThread("s1"))
    }

    @Test
    fun `failure drains partial output before saving failed reply`() {
        manager.setActiveSession("s1")
        useStream {
            token("partial")
            throw ConfigurationErrorException("Bad configuration")
        }
        assertNotNull(send())
        val thread = assertNotNull(manager.getActiveThread("s1"))
        await(thread)
        val saved = assertNotNull(thread.savedMessage.value)
        assertTrue(saved.isFailed)
        assertEquals("Bad configuration", saved.content)
        assertEquals(listOf(TurnTimelineEntry.Token("partial")), saved.contentBlocks)
        assertTrue(thread.isComplete.value)
    }

    @Test
    fun `proxy correlation identifiers reach the stream and persisted response`() {
        manager.setActiveSession("s1")
        appContext.params.providerInstances.add(ProviderInstance("proxy", "Proxy", ModelProvider.ASKIMO_PRO, NoopProviderSettings))
        appContext.params.currentInstanceId = "proxy"
        whenever(service.getActiveServerManagedCollectionIds("s1")).thenReturn(listOf("collection"))
        val context = AtomicReference<ProxyChatContext.Context>()
        useStream {
            context.set(ProxyChatContext.get())
            complete("answer")
        }
        assertNotNull(send())
        val thread = assertNotNull(manager.getActiveThread("s1"))
        await(thread)
        val captured = assertNotNull(context.get())
        assertEquals("s1", captured.sessionId)
        assertEquals("user-1", captured.userMessageId)
        assertEquals(listOf("collection"), captured.collectionIds)
        assertTrue(captured.assistantMessageId.isNotBlank())
        assertEquals(captured.assistantMessageId, savedMessageId.get())
    }

    @Test
    fun `image generation saves markdown with source and completes`() {
        manager.setActiveSession("s1")
        val image = Image.builder().url("https://example.test/image.png").base64Data("ZmFrZQ==").mimeType("image/png").build()
        val imageModel = mock<ImageModel>()
        whenever(imageModel.generate("Question")).thenReturn(Response.from(image))
        AppContext::class.java.getDeclaredField("cachedImageModel").apply { isAccessible = true }.set(appContext, imageModel)
        assertNotNull(send(CreationMode.Image))
        val thread = assertNotNull(manager.getActiveThread("s1"))
        await(thread)
        assertEquals("![Generated Image](data:image/png;base64,ZmFrZQ==)\n\n[Source](https://example.test/image.png)", thread.savedMessage.value?.content)
        assertTrue(thread.isComplete.value)
    }

    private class FakeTokenStream(private val drive: FakeTokenStream.() -> Unit) : TokenStream {
        private lateinit var partial: BiConsumer<PartialResponse, PartialResponseContext>
        private lateinit var complete: Consumer<ChatResponse>
        private lateinit var beforeTool: Consumer<BeforeToolExecution>
        private lateinit var afterTool: Consumer<ToolExecution>
        private val handle = object : StreamingHandle {
            private var cancelled = false
            override fun cancel() {
                cancelled = true
            }
            override fun isCancelled() = cancelled
        }
        fun token(text: String) = partial.accept(PartialResponse(text), PartialResponseContext(handle))
        fun complete(text: String? = null) {
            if (text != null) token(text)
            complete.accept(ChatResponse.builder().aiMessage(AiMessage.from(text ?: "done")).build())
        }
        fun tool() {
            val request = ToolExecutionRequest.builder().id("call-1").name("search").arguments("{}").build()
            val started = mock<BeforeToolExecution>()
            val finished = mock<ToolExecution>()
            whenever(started.request()).thenReturn(request)
            whenever(finished.request()).thenReturn(request)
            whenever(finished.result()).thenReturn("result")
            beforeTool.accept(started)
            afterTool.accept(finished)
        }
        override fun onPartialResponse(handler: Consumer<String>) = this
        override fun onPartialResponseWithContext(handler: BiConsumer<PartialResponse, PartialResponseContext>): TokenStream {
            partial = handler
            return this
        }
        override fun onPartialThinkingWithContext(handler: BiConsumer<PartialThinking, PartialThinkingContext>) = this
        override fun onPartialToolCallWithContext(handler: BiConsumer<PartialToolCall, PartialToolCallContext>) = this
        override fun onPartialThinking(handler: Consumer<PartialThinking>) = this
        override fun onRetrieved(handler: Consumer<List<dev.langchain4j.rag.content.Content>>) = this
        override fun beforeToolExecution(handler: Consumer<BeforeToolExecution>): TokenStream {
            beforeTool = handler
            return this
        }
        override fun onToolExecuted(handler: Consumer<ToolExecution>): TokenStream {
            afterTool = handler
            return this
        }
        override fun onCompleteResponse(handler: Consumer<ChatResponse>): TokenStream {
            complete = handler
            return this
        }
        override fun onError(handler: Consumer<Throwable>) = this
        override fun ignoreErrors() = this
        override fun start() = drive()
    }
}
