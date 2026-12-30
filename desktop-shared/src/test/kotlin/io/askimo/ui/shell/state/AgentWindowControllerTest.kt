/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.state

import io.askimo.core.agent.domain.Workspace
import io.askimo.core.event.Event
import io.askimo.core.event.EventScope
import io.askimo.core.event.EventSource
import io.askimo.core.event.EventType
import io.askimo.core.event.internal.AgentRunCompletedEvent
import io.askimo.core.event.internal.RunCodeEvent
import io.askimo.ui.agent.state.AgentHostStart
import io.askimo.ui.common.window.AskimoWindowId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant

class AgentWindowControllerTest {

    private val api = Workspace(id = "api", name = "api", path = "/work/backend/api")
    private val web = Workspace(id = "web", name = "web", path = "/work/web")

    @Test
    fun `opening and closing windows tracks entries and the active window`() {
        val controller = AgentWindowController()
        controller.openInNewWindow(api)
        controller.openInNewWindow(null)
        val (first, second) = controller.windows

        assertEquals(AgentHostStart.Open(api), first.start)
        assertEquals(AgentHostStart.Empty, second.start)

        controller.onWindowFocused(first.id)
        assertEquals(first.id, controller.activeWindowId)

        controller.close(first.id)
        assertEquals(listOf(second), controller.windows)
        assertEquals(AskimoWindowId.Main, controller.activeWindowId)

        controller.onWindowFocused(first.id)
        assertEquals(AskimoWindowId.Main, controller.activeWindowId)
    }

    @Test
    fun `closing a window with a running workspace asks first, then cancels the run`() {
        val running = mutableSetOf("api")
        val cancelled = mutableListOf<String>()
        val released = mutableListOf<String>()
        val controller = AgentWindowController(
            isWorkspaceRunning = { it in running },
            cancelRuns = { cancelled += it },
            releaseWorkspace = { released += it },
        )
        controller.openInNewWindow(api)
        controller.openInNewWindow(web)
        val (apiWindow, webWindow) = controller.windows

        controller.requestClose(apiWindow.id)
        assertEquals(apiWindow.id, controller.pendingClose)
        controller.dismissClose()
        assertNull(controller.pendingClose)
        assertEquals(listOf(apiWindow, webWindow), controller.windows)

        controller.requestClose(apiWindow.id)
        controller.confirmClose()
        assertEquals(listOf("api"), cancelled)
        assertEquals(listOf(webWindow), controller.windows)
        assertEquals(listOf(api.path), released)

        controller.requestClose(webWindow.id)
        assertNull(controller.pendingClose)
        assertEquals(emptyList(), controller.windows)
        assertEquals(listOf("api"), cancelled)
    }

    @Test
    fun `closing a window keeps the workspace's buffers while another window shows it`() {
        val released = mutableListOf<String>()
        val controller = AgentWindowController(releaseWorkspace = { released += it })
        controller.updateWorkspace(AskimoWindowId.Main, api)
        controller.openInNewWindow(api)

        controller.close(controller.windows.single().id)

        assertEquals(emptyList(), released)
    }

    @Test
    fun `quitting asks first only while agents are running`() {
        var runningCount = 2
        var quits = 0
        val controller = AgentWindowController(onQuit = { quits++ }, runningAgentCount = { runningCount })

        controller.requestQuit()
        assertEquals(2, controller.pendingQuitRunCount)
        assertEquals(0, quits)
        controller.dismissQuit()
        assertNull(controller.pendingQuitRunCount)

        controller.requestQuit()
        controller.confirmQuit()
        assertEquals(1, quits)
        assertNull(controller.pendingQuitRunCount)

        runningCount = 0
        controller.requestQuit()
        assertNull(controller.pendingQuitRunCount)
        assertEquals(2, quits)
    }

    @Test
    fun `closing all cancels every run and closes every window without asking`() {
        var cancelled = 0
        val released = mutableListOf<String>()
        val controller = AgentWindowController(
            runningAgentCount = { 1 },
            isWorkspaceRunning = { true },
            cancelAllRuns = { cancelled++ },
            releaseWorkspace = { released += it },
        )
        controller.openInNewWindow(api)
        controller.openInNewWindow(web)
        controller.requestQuit()

        controller.closeAll()

        assertEquals(1, cancelled)
        assertEquals(emptyList(), controller.windows)
        assertNull(controller.pendingClose)
        assertNull(controller.pendingQuitRunCount)
        assertEquals(listOf(api.path, web.path), released)
    }

    @Test
    fun `open windows are bucketed for analytics`() {
        assertEquals(listOf("1", "2", "3+", "3+"), listOf(1, 2, 3, 12).map(::openWindowsBucket))
    }

    @Test
    fun `global events and untargeted events go to the main window`() {
        val controller = AgentWindowController()
        controller.openInNewWindow(api)

        assertEquals(setOf(AskimoWindowId.Main), controller.route(TestEvent(scope = EventScope.GLOBAL)))
        assertEquals(setOf(AskimoWindowId.Main), controller.route(TestEvent()))
        assertEquals(setOf(AskimoWindowId.Main), controller.route(RunCodeEvent(code = "ls", language = "bash")))
    }

    @Test
    fun `window-targeted events go to their window, or main once it is closed`() {
        val controller = AgentWindowController()
        controller.openInNewWindow(api)
        val id = controller.windows.single().id
        val event = RunCodeEvent(code = "ls", language = "bash", windowId = id.value)

        assertEquals(setOf<AskimoWindowId>(id), controller.route(event))

        controller.close(id)
        assertEquals(setOf(AskimoWindowId.Main), controller.route(event))
    }

    @Test
    fun `workspace-targeted events go to every window showing the workspace`() {
        val controller = AgentWindowController()
        controller.openInNewWindow(api)
        controller.openInNewWindow(api)
        controller.openInNewWindow(web)
        val (first, second, third) = controller.windows.map { it.id }

        assertEquals(setOf<AskimoWindowId>(first, second), controller.route(AgentRunCompletedEvent("api")))

        controller.updateWorkspace(AskimoWindowId.Main, web)
        assertEquals(setOf(AskimoWindowId.Main, third), controller.route(AgentRunCompletedEvent("web")))
        assertEquals(setOf(AskimoWindowId.Main), controller.route(AgentRunCompletedEvent("other")))
    }

    @Test
    fun `untargeted errors go to the active window`() {
        val controller = AgentWindowController()
        controller.openInNewWindow(api)
        val id = controller.windows.single().id
        controller.onWindowFocused(id)

        assertEquals(setOf<AskimoWindowId>(id), controller.route(TestEvent(type = EventType.ERROR)))
        assertEquals(setOf(AskimoWindowId.Main), controller.route(TestEvent(type = EventType.ERROR, scope = EventScope.GLOBAL)))
    }

    @Test
    fun `titles name the workspace and disambiguate equal names by parent folder`() {
        val controller = AgentWindowController()
        controller.openInNewWindow(api)
        controller.openInNewWindow(null)
        val (first, empty) = controller.windows.map { it.id }

        assertEquals("api — Askimo", controller.titleOf(first))
        assertEquals("Askimo", controller.titleOf(empty))
        assertEquals("Askimo", controller.titleOf(AskimoWindowId.Main))

        controller.updateWorkspace(empty, Workspace(id = "api2", name = "api", path = "/work/mobile/api"))
        assertEquals("api (backend) — Askimo", controller.titleOf(first))
        assertEquals("api (mobile) — Askimo", controller.titleOf(empty))
    }

    private data class TestEvent(
        override val type: EventType = EventType.USER,
        override val scope: EventScope = EventScope.WINDOW,
        override val timestamp: Instant = Clock.System.now(),
        override val source: EventSource = EventSource.SYSTEM,
    ) : Event {
        override fun getDetails(): String = "test"
    }
}
