/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.state

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.event.Event
import io.askimo.core.event.EventScope
import io.askimo.core.event.EventType
import io.askimo.core.event.WindowTargetedEvent
import io.askimo.core.event.WorkspaceTargetedEvent
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.model.workspaceDisplayName
import io.askimo.ui.agent.run.state.AgentRunManager
import io.askimo.ui.agent.state.AgentHostStart
import io.askimo.ui.common.window.AgentWindowLauncher
import io.askimo.ui.common.window.AskimoWindowId
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.awt.Frame
import java.awt.Rectangle
import java.awt.Window

/** One open Agent window and the workspace it was opened with. */
@Immutable
data class AgentWindowEntry(
    val id: AskimoWindowId.Agent,
    val start: AgentHostStart,
)

/** Main-window actions that an Agent window asks for, e.g. from its menu; the main window comes to front first. */
enum class MainWindowCommand {
    SHOW_ABOUT,
    SHOW_SETTINGS,
    SHOW_SKILLS_SETTINGS,
    SHOW_PROVIDER_SETTINGS,
    ADD_PROVIDER,
    SHOW_UPDATE_DETAILS,
    CHECK_FOR_UPDATES,
    NEW_PROJECT,
    SEARCH_IN_SESSIONS,
    NAVIGATE_TO_DISCOVER,
    NAVIGATE_TO_BOOKMARKS,
    INVALIDATE_CACHES,
    EXPORT_BACKUP,
    IMPORT_BACKUP,
    SHOW_GETTING_STARTED,
    CLEAR_PREFERENCES,
    SHOW_SYSTEM_DIAGNOSTICS,
    SUPPORT_ASKIMO,
    SHARE_FEEDBACK,
    SHOW_KEYBOARD_SHORTCUTS,
}

/**
 * Owns the app's Agent windows: which are open, which window is active, which workspace each shows,
 * and which window presents an event (see [route]). Lives for the whole app, in the main window's scope.
 *
 * Closing a window ([requestClose]) and quitting ([requestQuit]) ask first while agents are running;
 * the window that shows the question reads [pendingClose] or [pendingQuitRunCount].
 */
@Stable
class AgentWindowController(
    private val onQuit: () -> Unit = {},
    private val runningAgentCount: () -> Int = { AgentRunManager.runningCount() },
    private val isWorkspaceRunning: (String) -> Boolean = { AgentRunManager.isWorkspaceRunning(it) },
    private val cancelRuns: (String) -> Unit = { AgentRunManager.cancelRuns(it) },
    private val cancelAllRuns: () -> Unit = { AgentRunManager.cancelAllRuns() },
    private val releaseWorkspace: (String) -> Unit = { AgentWorkspaceDocumentSessions.removeCleanAtOrBelow(it) },
) : AgentWindowLauncher {
    private val openWindows = mutableStateListOf<AgentWindowEntry>()
    private val workspaces = mutableStateMapOf<AskimoWindowId, Workspace?>()
    private val awtWindows = mutableMapOf<AskimoWindowId, Window>()
    private val mainCommandFlow = MutableSharedFlow<MainWindowCommand>(extraBufferCapacity = 16)

    /** Open Agent windows, oldest first. */
    val windows: List<AgentWindowEntry> get() = openWindows

    /** The window that last had OS focus; the main window until another one is focused. */
    var activeWindowId: AskimoWindowId by mutableStateOf(AskimoWindowId.Main)
        private set

    /** The Agent window waiting for the user to confirm stopping its workspace's run before it closes. */
    var pendingClose: AskimoWindowId.Agent? by mutableStateOf(null)
        private set

    /** Running agents the user is asked about before quitting; null when no Quit is waiting. */
    var pendingQuitRunCount: Int? by mutableStateOf(null)
        private set

    /** Requests the main window carries out; see [runInMain]. */
    val mainCommands: SharedFlow<MainWindowCommand> = mainCommandFlow.asSharedFlow()

    override fun openInNewWindow(workspace: Workspace?) {
        val entry = AgentWindowEntry(
            id = AskimoWindowId.Agent(),
            start = workspace?.let(AgentHostStart::Open) ?: AgentHostStart.Empty,
        )
        workspaces[entry.id] = workspace
        openWindows += entry
        Analytics.track(AnalyticsEvent.AGENT_WINDOW_OPENED, mapOf("open_windows" to openWindowsBucket(openWindows.size)))
    }

    /** Closes [id] at once, or asks first ([pendingClose]) when its workspace has a run in progress. */
    fun requestClose(id: AskimoWindowId.Agent) {
        val workspace = workspaces[id]
        if (workspace != null && isWorkspaceRunning(workspace.id)) {
            pendingClose = id
            focus(id)
        } else {
            close(id)
        }
    }

    /** Stops the run of the window waiting in [pendingClose], also in other windows showing it, and closes it. */
    fun confirmClose() {
        val id = pendingClose ?: return
        pendingClose = null
        workspaces[id]?.let { cancelRuns(it.id) }
        close(id)
    }

    fun dismissClose() {
        pendingClose = null
    }

    /** Closes [id] without asking. Clean editor buffers of its workspace go unless another window shows it. */
    fun close(id: AskimoWindowId.Agent) {
        if (!isOpen(id)) return
        val workspace = workspaces[id]
        openWindows.removeAll { it.id == id }
        workspaces.remove(id)
        awtWindows.remove(id)
        if (activeWindowId == id) activeWindowId = AskimoWindowId.Main
        if (pendingClose == id) pendingClose = null
        if (workspace != null && workspaces.values.none { it?.path == workspace.path }) {
            releaseWorkspace(workspace.path)
        }
    }

    /** Agent runs in progress across all windows, including the main one. */
    fun runningCount(): Int = runningAgentCount()

    /** Sign-out: stops every run, in every window, and closes every Agent window without asking. */
    fun closeAll() {
        cancelAllRuns()
        pendingQuitRunCount = null
        openWindows.map { it.id }.forEach(::close)
    }

    fun isOpen(id: AskimoWindowId): Boolean = id == AskimoWindowId.Main || openWindows.any { it.id == id }

    /** Records the workspace [id] now shows, for titles and [route]. */
    fun updateWorkspace(id: AskimoWindowId, workspace: Workspace?) {
        if (isOpen(id)) workspaces[id] = workspace
    }

    fun workspaceOf(id: AskimoWindowId): Workspace? = workspaces[id]

    /** `<workspace name> — Askimo` for Agent windows (`Askimo` while empty); the main window stays `Askimo`. */
    fun titleOf(id: AskimoWindowId): String {
        if (id == AskimoWindowId.Main) return APP_TITLE
        val workspace = workspaces[id] ?: return APP_TITLE
        val others = openWindows.filter { it.id != id }.mapNotNull { workspaces[it.id] }
        return "${workspaceDisplayName(workspace, others)} — $APP_TITLE"
    }

    fun registerWindow(id: AskimoWindowId, window: Window) {
        awtWindows[id] = window
    }

    fun unregisterWindow(id: AskimoWindowId, window: Window) {
        if (awtWindows[id] === window) awtWindows.remove(id)
    }

    /** The on-screen bounds of [id], or null when it has no registered window. */
    fun boundsOf(id: AskimoWindowId): Rectangle? = awtWindows[id]?.bounds

    fun onWindowFocused(id: AskimoWindowId) {
        if (isOpen(id)) activeWindowId = id
    }

    /** Brings [id] to front, restoring it if minimized. */
    fun focus(id: AskimoWindowId) {
        val window = awtWindows[id] ?: return
        if (window is Frame && window.extendedState and Frame.ICONIFIED != 0) {
            window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
        }
        window.toFront()
        window.requestFocus()
    }

    fun focusMain() {
        focus(AskimoWindowId.Main)
    }

    /** Brings the main window to front and asks it to run [command]. */
    fun runInMain(command: MainWindowCommand) {
        focusMain()
        mainCommandFlow.tryEmit(command)
    }

    /** Quits at once, or asks first ([pendingQuitRunCount]) while agents are running in any window. */
    fun requestQuit() {
        val running = runningAgentCount()
        if (running > 0) pendingQuitRunCount = running else onQuit()
    }

    fun confirmQuit() {
        pendingQuitRunCount = null
        onQuit()
    }

    fun dismissQuit() {
        pendingQuitRunCount = null
    }

    /**
     * The windows that present [event]: [EventScope.GLOBAL] events go to the main window; window-targeted
     * events to that window (the main window once it is closed); workspace-targeted events to every window
     * showing that workspace (the main window when none does); other errors to the active window; anything
     * else to the main window.
     */
    fun route(event: Event): Set<AskimoWindowId> {
        if (event.scope == EventScope.GLOBAL) return MAIN_ONLY
        val windowId = (event as? WindowTargetedEvent)?.windowId
        if (windowId != null) {
            return setOf(openWindowIds().firstOrNull { it.value == windowId } ?: AskimoWindowId.Main)
        }
        val workspaceId = (event as? WorkspaceTargetedEvent)?.workspaceId
        if (workspaceId != null) {
            return openWindowIds().filter { workspaces[it]?.id == workspaceId }.toSet().ifEmpty { MAIN_ONLY }
        }
        return if (event.type == EventType.ERROR) setOf(activeWindowId) else MAIN_ONLY
    }

    /** True when [windowId] presents [event]; see [route]. */
    fun presents(windowId: AskimoWindowId, event: Event): Boolean = windowId in route(event)

    private fun openWindowIds(): List<AskimoWindowId> = listOf(AskimoWindowId.Main) + openWindows.map { it.id }

    private companion object {
        const val APP_TITLE = "Askimo"
        val MAIN_ONLY: Set<AskimoWindowId> = setOf(AskimoWindowId.Main)
    }
}

/** The `open_windows` analytics bucket for [count] open Agent windows: `1`, `2` or `3+`. */
internal fun openWindowsBucket(count: Int): String = when {
    count <= 1 -> "1"
    count == 2 -> "2"
    else -> "3+"
}

/** The app's [AgentWindowController]; null in apps without Agent windows. */
val LocalAgentWindowController = staticCompositionLocalOf<AgentWindowController?> { null }
