/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.AppConstants
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.EventSource
import io.askimo.core.event.EventType
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.error.IndexingErrorEvent
import io.askimo.core.event.error.IndexingErrorType
import io.askimo.core.event.error.LlamaServerStartFailedEvent
import io.askimo.core.event.error.ModelNotAvailableEvent
import io.askimo.core.event.error.SendMessageErrorEvent
import io.askimo.core.event.internal.NavigateToProviderSettingsEvent
import io.askimo.core.exception.AuthenticationException
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.exception.ExceptionMapper
import io.askimo.core.exception.ModelNotFoundChatException
import io.askimo.core.exception.ProviderNotConfiguredException
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ModelProvider
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.shell.state.AgentWindowController
import io.askimo.ui.shell.state.LocalAgentWindowController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class GlobalErrorHandlerTest {
    private val states = CopyOnWriteArrayList<ErrorDialogState>()
    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)
    private fun message(value: String) = "$value\n\n${text("error.report_bug_hint", "https://${AppConstants.DOMAIN}/forum/section/?s=help")}"

    private fun ComposeUiTest.next(event: Event): ErrorDialogState {
        val count = states.size
        runBlocking { EventBus.emit(event) }
        waitUntil(timeoutMillis = 5_000) { states.size > count }
        return states.last()
    }

    @Test
    fun `indexing errors preserve details and fallbacks`() = runComposeUiTest {
        setContent { globalErrorHandler { states += it } }
        waitForIdle()
        val missing = next(IndexingErrorEvent("p", IndexingErrorType.EMBEDDING_MODEL_NOT_FOUND))
        assertEquals(text("error.indexing.model_not_found.title"), missing.title)
        assertEquals(message(text("error.indexing.model_not_found.message", "unknown", "AI provider")), missing.message)
        val named = next(IndexingErrorEvent("p", IndexingErrorType.EMBEDDING_MODEL_NOT_FOUND, mapOf("modelName" to "embed", "provider" to "host")))
        assertEquals(message(text("error.indexing.model_not_found.message", "embed", "host")), named.message)
        val large = next(IndexingErrorEvent("p", IndexingErrorType.EMBEDDING_INPUT_TOO_LARGE, mapOf("message" to "raw")))
        assertEquals(text("error.indexing.input_too_large.title"), large.title)
        assertEquals(message(text("error.indexing.input_too_large.message", "unknown")), large.message)
        assertEquals("raw", large.details)
        val io = next(IndexingErrorEvent("p", IndexingErrorType.IO_ERROR))
        assertEquals(text("error.indexing.io_error.title"), io.title)
        assertEquals(message(text("error.indexing.io_error.message")), io.message)
        val unknown = next(IndexingErrorEvent("p", IndexingErrorType.UNKNOWN_ERROR, mapOf("message" to "custom")))
        assertEquals(text("error.indexing.unknown.title"), unknown.title)
        assertEquals(message("custom"), unknown.message)
        assertTrue(states.all { it.isVisible })
    }

    @Test
    fun `model server and generic errors preserve links and details`() = runComposeUiTest {
        setContent { globalErrorHandler { states += it } }
        waitForIdle()
        val embedding = next(ModelNotAvailableEvent(ModelProvider.OPENAI, "embed", true, "missing"))
        assertEquals(text("error.model.not_available.title.embedding"), embedding.title)
        assertEquals(message(text("error.model.not_available.message.embedding", "embed")), embedding.message)
        assertEquals(text("error.model.not_available.config_link"), embedding.linkText)
        assertEquals(text("error.model.not_available.config_url"), embedding.linkUrl)
        val chat = next(ModelNotAvailableEvent(ModelProvider.OPENAI, "chat", false, "missing"))
        assertEquals(text("error.model.not_available.title.chat"), chat.title)
        assertEquals(message(text("error.model.not_available.message.chat", "chat")), chat.message)
        assertNull(chat.linkText)
        assertNull(chat.linkUrl)
        val cause = IllegalStateException("server failed")
        for (isEmbedding in listOf(true, false)) {
            val server = next(LlamaServerStartFailedEvent("model.gguf", isEmbedding, cause))
            val key = if (isEmbedding) "error.llama_server.start_failed.title.embedding" else "error.llama_server.start_failed.title.chat"
            assertEquals(text(key), server.title)
            assertEquals(message(text("error.llama_server.start_failed.message", "model.gguf", "server failed")), server.message)
            assertEquals(cause.stackTraceToString(), server.details)
        }
        val generic = next(AppErrorEvent("Title", "Problem", IllegalStateException("cause")))
        assertEquals("Title", generic.title)
        assertEquals(message("Problem"), generic.message)
        assertEquals("cause", generic.details)
    }

    @Test
    fun `provider actions target the originating window and unrelated errors have no action`() = runComposeUiTest {
        val window = AskimoWindowId.Agent("agent-test")
        val collector = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            setContent {
                CompositionLocalProvider(LocalAskimoWindowId provides window) {
                    globalErrorHandler { states += it }
                }
            }
            waitForIdle()
            val failures = listOf(AuthenticationException("provider"), ProviderNotConfiguredException(), ModelNotFoundChatException("model"))
            for (failure in failures) {
                val state = next(SendMessageErrorEvent(failure))
                assertEquals(text("error.send_message.title"), state.title)
                assertEquals(message(ExceptionHandler.localizedMessage(ExceptionMapper.map(failure))), state.message)
                assertEquals(text("error.action.configure_provider"), state.actionLabel)
                assertNotNull(state.action)
                val navigation = collector.async(start = CoroutineStart.UNDISPATCHED) {
                    EventBus.internalEvents.filterIsInstance<NavigateToProviderSettingsEvent>().first()
                }
                runOnIdle { state.action?.invoke() }
                val event = runBlocking { withTimeout(5_000) { navigation.await() } }
                assertEquals(window.value, event.windowId)
            }
            val other = next(SendMessageErrorEvent(IllegalStateException("unrelated")))
            assertNull(other.actionLabel)
            assertNull(other.action)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `global events reach only their routed window and unknown errors are ignored`() = runComposeUiTest {
        val main = CopyOnWriteArrayList<ErrorDialogState>()
        val agent = CopyOnWriteArrayList<ErrorDialogState>()
        val controller = AgentWindowController()
        val agentId = AskimoWindowId.Agent("agent-test")
        setContent {
            CompositionLocalProvider(LocalAgentWindowController provides controller) {
                CompositionLocalProvider(LocalAskimoWindowId provides AskimoWindowId.Main) {
                    globalErrorHandler { main += it }
                }
                CompositionLocalProvider(LocalAskimoWindowId provides agentId) {
                    globalErrorHandler { agent += it }
                }
            }
        }
        waitForIdle()
        val unknown = object : Event {
            override val type = EventType.ERROR
            override val timestamp = Clock.System.now()
            override val source = EventSource.SYSTEM
            override fun getDetails() = "unknown"
        }
        runBlocking {
            EventBus.emit(unknown)
            EventBus.emit(IndexingErrorEvent("p", IndexingErrorType.IO_ERROR))
        }
        waitUntil(timeoutMillis = 5_000) { main.size == 1 }
        waitForIdle()
        assertEquals(text("error.indexing.io_error.title"), main.single().title)
        assertTrue(agent.isEmpty())
    }
}
