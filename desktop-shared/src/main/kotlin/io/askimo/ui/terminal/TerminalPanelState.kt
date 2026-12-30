/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jediterm.terminal.ui.JediTermWidget
import io.askimo.core.logging.logger
import io.askimo.ui.common.terminal.createTerminalWidget
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.common.workspace.ActiveWorkspace
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Color
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/**
 * The app's terminal panel state. Live shells survive hiding the panel and are closed when the
 * workspace changes; workspace tabs, visibility, and height persist only while Agent view is active.
 */
@Stable
class TerminalPanelState internal constructor(
    private val store: WorkspaceStateStore,
    private val windowId: String? = null,
    private val createWidget: (directory: String, backgroundColor: Color, foregroundColor: Color) -> JediTermWidget = { directory, background, foreground ->
        createTerminalWidget(background, foreground, directory, windowId).apply { start() }
    },
) {
    private val log = logger<TerminalPanelState>()
    private val sessions = mutableMapOf<String, JediTermWidget>()
    private var context: WorkspaceStateContext? = null
    private var isWorkspacePersistenceEnabled = false

    var isOpen by mutableStateOf(false)
        private set

    internal var panelHeight by mutableStateOf(DEFAULT_TERMINAL_PANEL_HEIGHT_DP.dp)
        private set

    internal val tabs = mutableStateListOf<TerminalTabState>()

    internal var selectedTabId by mutableStateOf<String?>(null)
        private set

    internal var selectedTool by mutableStateOf(TerminalPanelTool.TERMINAL)
        private set

    /** Changes on every [bind], so views of closed shells are recreated. */
    internal var generation by mutableStateOf(0)
        private set

    /** Survives workspace switches so a stale host request is not replayed in another workspace. */
    internal var lastHandledDirectoryRequestId: String? = null

    internal val defaultDirectory: File get() = terminalDefaultDirectory(context)

    internal val selectedTab: TerminalTabState?
        get() = tabs.firstOrNull { it.id == selectedTabId } ?: tabs.firstOrNull()

    fun open() {
        if (isOpen) return
        isOpen = true
        persist()
    }

    internal fun selectTool(tool: TerminalPanelTool) {
        if (selectedTool == tool) return
        selectedTool = tool
        persist()
    }

    /** Opens the panel on the Quick Runs tool; the tool appears only when the panel gets a Quick Run state. */
    fun showQuickRuns() {
        selectTool(TerminalPanelTool.QUICK_RUNS)
        open()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        persist()
    }

    internal fun disableWorkspacePersistence() {
        isWorkspacePersistenceEnabled = false
    }

    /**
     * Persists the terminal for [next]. Returning to the bound workspace keeps the live shells and
     * saves the terminal as it is now; another workspace closes them and restores its saved terminal.
     */
    internal suspend fun activateWorkspace(next: WorkspaceStateContext) {
        if (next == context) {
            isWorkspacePersistenceEnabled = true
            persist()
            return
        }
        val saved = withContext(Dispatchers.IO) { store.get(TerminalStateSection, next) }
        bind(next, saved)
    }

    internal fun bind(next: WorkspaceStateContext, saved: WorkspaceTerminalState) {
        closeSessions()
        generation++
        context = next
        isWorkspacePersistenceEnabled = true
        isOpen = saved.isPanelOpen
        panelHeight = saved.panelHeightDp.dp
        tabs.clear()
        tabs.addAll(saved.tabs)
        selectedTabId = saved.selectedTabId
        selectedTool = saved.tool
    }

    internal fun updateHeight(height: Dp) {
        panelHeight = height.coerceIn(MIN_TERMINAL_PANEL_HEIGHT_DP.dp, MAX_TERMINAL_PANEL_HEIGHT_DP.dp)
        persist()
    }

    internal fun select(tabId: String) {
        if (selectedTabId == tabId || tabs.none { it.id == tabId }) return
        selectedTabId = tabId
        persist()
    }

    internal fun ensureTab() {
        if (tabs.isEmpty()) addTab(defaultDirectory)
    }

    internal fun addTab(directory: File, title: String? = null): TerminalTabState {
        val tab = TerminalTabState(
            id = UUID.randomUUID().toString(),
            title = title ?: "Terminal ${tabs.size + 1}",
            directory = directory.absolutePath,
        )
        tabs.add(tab)
        selectedTabId = tab.id
        persist()
        return tab
    }

    internal fun rename(tabId: String, title: String) {
        val index = tabs.indexOfFirst { it.id == tabId }
        if (index == -1 || title.isBlank()) return
        tabs[index] = tabs[index].copy(title = title.trim())
        persist()
    }

    /** Closes a tab and its shell; closing the last tab replaces it with a fresh one. */
    internal fun closeTab(tabId: String) {
        val index = tabs.indexOfFirst { it.id == tabId }
        if (index == -1) return
        sessions.remove(tabId)?.let(::closeSession)
        tabs.removeAt(index)
        when {
            tabs.isEmpty() -> addTab(defaultDirectory, "Terminal 1")

            selectedTabId == tabId -> {
                selectedTabId = tabs[index.coerceAtMost(tabs.lastIndex)].id
                persist()
            }

            else -> persist()
        }
    }

    /** Returns the tab's live shell, starting it in the tab's directory on first use. */
    internal fun session(tab: TerminalTabState, backgroundColor: Color, foregroundColor: Color): JediTermWidget = sessions.getOrPut(tab.id) {
        val directory = File(tab.directory).takeIf(File::isDirectory) ?: defaultDirectory
        createWidget(directory.absolutePath, backgroundColor, foregroundColor)
    }

    internal fun dispose() {
        closeSessions()
    }

    private fun closeSessions() {
        sessions.values.forEach(::closeSession)
        sessions.clear()
    }

    private fun closeSession(widget: JediTermWidget) {
        try {
            widget.close()
        } catch (error: Exception) {
            log.debug("Failed to close terminal session", error)
        }
    }

    private fun persist() {
        val context = context?.takeIf { isWorkspacePersistenceEnabled } ?: return
        store.set(
            TerminalStateSection,
            context,
            WorkspaceTerminalState(
                isPanelOpen = isOpen,
                panelHeightDp = panelHeight.value.roundToInt(),
                tabs = tabs.toList(),
                selectedTabId = selectedTabId,
                tool = selectedTool,
            ),
        )
    }
}

/** Terminal panel state of one window, persisted for [activeWorkspace] only while its Agent view is active. */
@Composable
fun rememberTerminalPanelState(workspaceViewActive: Boolean, activeWorkspace: ActiveWorkspace): TerminalPanelState {
    val store = WorkspaceStateStore.shared
    val windowId = LocalAskimoWindowId.current.value
    val workspace by activeWorkspace.workspace.collectAsState()
    val state = remember(windowId) { TerminalPanelState(store, windowId) }
    val context = remember(workspace?.id, workspace?.path, store) {
        workspace?.let(::WorkspaceStateContext)
    }

    LaunchedEffect(workspaceViewActive, context, store) {
        state.disableWorkspacePersistence()
        if (workspaceViewActive && context != null) state.activateWorkspace(context)
    }
    DisposableEffect(state) {
        onDispose { state.dispose() }
    }
    return state
}
