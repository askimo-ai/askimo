/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import io.askimo.core.chat.domain.ChatMessage
import io.askimo.core.chat.dto.TurnTimelineEntry
import io.askimo.core.chat.service.ChatSessionService
import io.askimo.core.context.MessageRole
import io.askimo.ui.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class ChatTurnRunnerTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val sessionManager = mock<SessionManager>()
    private val service = mock<ChatSessionService>()
    private val state = ChatUiState(initialDirective = null).apply { currentSessionId.value = "s1" }
    private val thinking = ThinkingIndicator(scope)
    private var turnsCompleted = 0
    private val runner = ChatTurnRunner(state, thinking, sessionManager, service, scope) { turnsCompleted++ }

    private val timeline = MutableStateFlow<List<TurnTimelineEntry>>(emptyList())
    private val isComplete = MutableStateFlow(false)
    private val savedMessage = MutableStateFlow<ChatMessage?>(null)
    private val thread = SessionManager.StreamingThread(
        threadId = "t1",
        sessionId = "s1",
        job = Job(),
        mutableTimeline = timeline,
        mutableIsComplete = isComplete,
        mutableHasFailed = MutableStateFlow(false),
        mutableSavedMessage = savedMessage,
    )

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    private fun stubSend(threadId: String?) {
        whenever(sessionManager.sendMessage(anyOrNull(), any(), any(), any(), any(), any(), anyOrNull(), any())).thenReturn(threadId)
    }

    @Test
    fun `a sent message streams into a bubble that becomes the saved reply`() {
        stubSend("t1")
        whenever(sessionManager.getActiveThread("s1")).thenReturn(thread)

        runner.send(projectId = null, mode = CreationMode.Chat, message = "Hi", attachments = emptyList(), enabledServerIds = emptySet())
        eventually { thinking.isThinking }

        timeline.value = listOf(TurnTimelineEntry.Token("Hel"), TurnTimelineEntry.Token("lo"))
        eventually { state.messages.lastOrNull()?.content == "Hello" }
        assertFalse(thinking.isThinking)
        assertNull(state.messages.last().id)

        savedMessage.value = ChatMessage(id = "ai-1", sessionId = "s1", role = MessageRole.ASSISTANT, content = "Hello")
        isComplete.value = true
        eventually { !state.isLoading }

        assertEquals(listOf(true, false), state.messages.map { it.isUser })
        assertEquals("ai-1", state.messages.last().id)
        assertTrue(state.completedTimelines.containsKey("ai-1"))
        assertEquals(1, turnsCompleted)
        verify(sessionManager).removeThread("s1")
    }

    @Test
    fun `a refused send shows an error and stops loading`() {
        stubSend(null)

        runner.send(projectId = null, mode = CreationMode.Chat, message = "Hi", attachments = emptyList(), enabledServerIds = emptySet())
        eventually { !state.isLoading }

        assertEquals("Please wait for the current response to complete before asking another question.", state.errorMessage)
        assertFalse(thinking.isThinking)
        assertEquals(listOf("Hi"), state.messages.map { it.content })
    }

    @Test
    fun `blank messages are not sent`() {
        runner.send(projectId = null, mode = CreationMode.Chat, message = "  ", attachments = emptyList(), enabledServerIds = emptySet())

        verifyNoInteractions(sessionManager)
        assertTrue(state.messages.isEmpty())
    }

    @Test
    fun `retry explains why a message cannot be retried`() {
        state.messages = listOf(userMessage("u1"), aiMessage("a1"))

        runner.retry("missing", emptySet())
        eventually { state.errorMessage != null }
        assertEquals("Cannot retry: message not found", state.errorMessage)

        runner.retry("u1", emptySet())
        eventually { state.errorMessage == "Cannot retry: not an AI message" }

        state.messages = listOf(aiMessage("a0"))
        runner.retry("a0", emptySet())
        eventually { state.errorMessage == "Cannot retry: no user message found" }
        verifyNoInteractions(service)
    }

    @Test
    fun `retry marks the reply outdated and streams the new one right after it`() {
        state.messages = listOf(userMessage("u1"), aiMessage("a1"), userMessage("u2"), aiMessage("a2"))
        stubSend("t1")
        whenever(sessionManager.getActiveThread("s1")).thenReturn(thread)

        runner.retry("a1", emptySet())
        eventually { state.messages.count { it.isOutdated } == 3 }

        timeline.value = listOf(TurnTimelineEntry.Token("again"))
        eventually { state.messages.getOrNull(2)?.content == "again" }

        assertEquals(listOf("u1", "a1", null, "u2", "a2"), state.messages.map { it.id })
        verify(service).markMessagesAsOutdatedAfter("s1", "a1")
    }

    @Test
    fun `cancel stops loading and the stream`() {
        state.isLoading = true
        thinking.start()

        runner.cancel()

        assertFalse(state.isLoading)
        assertFalse(thinking.isThinking)
        verify(sessionManager).stopStream("s1")
    }
}
