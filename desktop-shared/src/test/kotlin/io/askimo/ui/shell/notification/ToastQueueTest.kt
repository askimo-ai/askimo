/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import io.askimo.core.event.Event
import io.askimo.core.event.EventPresentation
import io.askimo.core.event.EventSeverity
import io.askimo.core.event.EventSource
import io.askimo.core.event.EventText
import io.askimo.core.event.EventToastContent
import io.askimo.core.event.EventType
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.core.event.user.AgentFailureEvent
import io.askimo.core.event.user.AgentFailureOperation
import io.askimo.core.i18n.LocalizationManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ToastQueueTest {

    @Test
    fun `fills visible slots then promotes queued toasts in fifo order`() {
        val queue = ToastQueue(maxVisible = 2)
        queue.enqueue(toast("first"))
        queue.enqueue(toast("second"))
        queue.enqueue(toast("third"))

        assertEquals(listOf("first", "second"), queue.snapshot().visible.map { it.id })
        assertEquals(listOf("third"), queue.snapshot().pending.map { it.id })

        queue.dismiss("first")

        assertEquals(listOf("second", "third"), queue.snapshot().visible.map { it.id })
        assertEquals(emptyList(), queue.snapshot().pending)
    }

    @Test
    fun `replaces duplicate toast content without changing its queue position`() {
        val queue = ToastQueue(maxVisible = 1)
        queue.enqueue(toast("visible"))
        queue.enqueue(toast("pending"))
        queue.enqueue(toast("pending", title = "Updated"))

        assertEquals("visible", queue.snapshot().visible.single().id)
        assertEquals("Updated", queue.snapshot().pending.single().title.key)
    }

    @Test
    fun `event presentation defaults preserve user events and hide internal events`() {
        assertEquals(EventPresentation.NOTIFICATION, TestEvent(EventType.USER).presentation)
        assertEquals(EventPresentation.NONE, TestEvent(EventType.INTERNAL).presentation)
        assertEquals(EventPresentation.NONE, TestEvent(EventType.ERROR).presentation)
        assertEquals(EventSeverity.INFO, TestEvent(EventType.USER).severity)
    }

    @Test
    fun `agent failures are eligible for both surfaces and carry terminal action`() {
        val event = AgentFailureEvent(
            agentId = "copilot",
            agentName = "Copilot",
            operation = AgentFailureOperation.SLASH_DISCOVERY,
            errorMessage = "Authentication required",
            isAuthenticationRequired = true,
            configurationHint = "Run copilot login",
            configurationCommand = "copilot login",
        )

        assertEquals(EventPresentation.BOTH, event.presentation)
        assertEquals(EventSeverity.WARNING, event.severity)
        val toast = assertNotNull(event.toastContent)
        assertEquals(event.notificationId, toast.id)
        assertEquals(event.severity, toast.severity)
        assertEquals("event.agent.authentication.required", toast.title.key)
        val action = assertNotNull(toast.action)
        assertEquals("agents.setup.action", action.label.key)
        assertEquals(listOf("Copilot"), action.label.arguments)
        assertEquals("copilot login", action.tooltip)
        val runCodeEvent = assertIs<RunCodeEvent>(action.event)
        assertEquals("copilot login", runCodeEvent.code)
        assertEquals(true, runCodeEvent.canExecute)
        assertEquals(LocalizationManager.getString("agents.setup.terminal.title", "Copilot"), runCodeEvent.terminalTitle)
    }

    @Test
    fun `agent failures offer setup whatever the error when the agent has a setup command`() {
        val event = AgentFailureEvent(
            agentId = "goose",
            agentName = "Goose",
            operation = AgentFailureOperation.RUN,
            errorMessage = "Please check your account with your provider to add more credits",
            isAuthenticationRequired = false,
            configurationCommand = "goose configure",
        )

        val action = assertNotNull(assertNotNull(event.toastContent).action)
        assertEquals("agents.setup.action", action.label.key)
        assertEquals("goose configure", assertIs<RunCodeEvent>(action.event).code)
    }

    @Test
    fun `agent failures without a setup command offer no action`() {
        val event = AgentFailureEvent(
            agentId = "claude",
            agentName = "Claude",
            operation = AgentFailureOperation.RUN,
            errorMessage = "Authentication required",
            isAuthenticationRequired = true,
        )

        assertNull(assertNotNull(event.toastContent).action)
    }

    @Test
    fun `agent execution failures use error severity`() {
        val event = AgentFailureEvent(
            agentId = "agent",
            agentName = "Agent",
            operation = AgentFailureOperation.RUN,
            errorMessage = "Run failed",
            isAuthenticationRequired = false,
        )

        assertEquals(EventSeverity.ERROR, event.severity)
        assertEquals(event.severity, assertNotNull(event.toastContent).severity)
    }

    private fun toast(id: String, title: String = id): EventToastContent = EventToastContent(
        id = id,
        title = EventText(title),
        message = EventText("message"),
        severity = EventSeverity.INFO,
    )

    private data class TestEvent(
        override val type: EventType,
        override val timestamp: kotlin.time.Instant = kotlin.time.Clock.System.now(),
    ) : Event {
        override val source = EventSource.SYSTEM
        override fun getDetails(): String = "test"
    }
}
