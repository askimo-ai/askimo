/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.logging.logger
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.model.QuickRunMenuItem
import io.askimo.ui.agent.quickrun.model.QuickRunMenuState
import io.askimo.ui.agent.quickrun.model.QuickRunState
import io.askimo.ui.agent.quickrun.model.sortedByLastRun
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.common.workspace.ActiveWorkspace
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.awt.Color
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@Stable
class QuickRunPanelState internal constructor(
    private val quickRunStore: QuickRunStore,
    private val activeWorkspace: StateFlow<Workspace?>,
    scope: CoroutineScope? = null,
    windowId: String? = null,
    private val sessionFactory: (QuickRun, File, CoroutineScope, Color, Color) -> QuickRunSession =
        { quickRun, root, sessionScope, background, foreground ->
            QuickRunSession(
                quickRun,
                root,
                terminalBackground = background,
                terminalForeground = foreground,
                scope = sessionScope,
                windowId = windowId,
            )
        },
    installShutdownHook: Boolean = true,
    private val onLaunch: (QuickRunLaunch) -> Unit = ::trackQuickRunLaunch,
) {
    private val stateScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ownerJob: Job? = if (scope == null) stateScope.coroutineContext[Job] else null
    private val log = logger<QuickRunPanelState>()
    private val sessionMutex = Mutex()
    private val disposalMutex = Mutex()
    private val disposed = AtomicBoolean(false)
    private val sessionsById = linkedMapOf<String, QuickRunSession>()
    private val mutableSessions = mutableStateListOf<QuickRunSession>()
    private var workspaceContext by mutableStateOf<WorkspaceStateContext?>(null)
    private var workspaceObserver: Job? = null
    private val shutdownHook = Thread(
        {
            runBlocking {
                try {
                    disposeAndJoin()
                } catch (error: Exception) {
                    if (error is CancellationException) currentCoroutineContext().ensureActive()
                    log.warn("Could not stop Quick Run sessions during application shutdown", error)
                }
            }
        },
        "quick-run-shutdown",
    )

    internal val quickRuns: StateFlow<QuickRunState> get() = quickRunStore.state
    internal val quickRunsReady: StateFlow<Boolean> get() = quickRunStore.isReady

    /** The host's workspace; null until one is chosen, and Quick Runs never become ready without one. */
    internal val workspace: StateFlow<Workspace?> get() = activeWorkspace
    internal val lastRunAt: StateFlow<Map<String, Long>> get() = quickRunStore.lastRunAt
    internal val sessions: List<QuickRunSession> get() = mutableSessions
    internal val activeWorkspaceContext: WorkspaceStateContext? get() = workspaceContext
    internal val workspaceRoot: File? get() = workspaceContext?.root

    internal var dialogRequest by mutableStateOf<QuickRunDialogRequest?>(null)
        private set

    /** A Quick Run the Run menu asked to start; the header starts it, since it holds the terminal colors. */
    internal var startRequest by mutableStateOf<QuickRunStartRequest?>(null)
        private set

    internal var selectedSessionId by mutableStateOf<String?>(null)
        private set

    internal val selectedSession: QuickRunSession?
        get() = sessionsById[selectedSessionId] ?: mutableSessions.firstOrNull()

    internal val runningCount: Int
        get() = mutableSessions.count {
            it.status == QuickRunStatus.Starting || it.status == QuickRunStatus.Running
        }

    init {
        if (installShutdownHook) Runtime.getRuntime().addShutdownHook(shutdownHook)
        workspaceObserver = stateScope.launch {
            activeWorkspace.collectLatest { workspace ->
                val context = workspace?.let(::WorkspaceStateContext)
                switchWorkspace(context)
                if (context != null) {
                    quickRunStore.loadedWorkspaceContext.filter { it == context }.first()
                    if (currentWorkspaceContext() == context) {
                        quickRunStore.state.collect { state ->
                            synchronizeSessions(context, state.items)
                        }
                    }
                }
            }
        }
    }

    /** Starts a Quick Run, or selects its existing session if it is already starting or running. */
    internal fun start(
        quickRunId: String,
        terminalBackground: Color = Color.BLACK,
        terminalForeground: Color = Color.WHITE,
    ): Job = stateScope.launch { startAndJoin(quickRunId, terminalBackground, terminalForeground) }

    internal suspend fun startAndJoin(
        quickRunId: String,
        terminalBackground: Color = Color.BLACK,
        terminalForeground: Color = Color.WHITE,
    ) {
        sessionMutex.withLock {
            check(!disposed.get()) { "Quick Run panel state has been disposed." }
            val context = requireReadyWorkspace()
            val quickRun = quickRunStore.state.value.items.firstOrNull { it.id == quickRunId }
                ?: error("Quick Run not found in the active workspace: $quickRunId")
            var session = sessionsById[quickRunId]
            if (session != null && session.quickRun != quickRun) {
                if (session.isActive) {
                    selectedSessionId = quickRunId
                    quickRunStore.recordRun(quickRunId)
                    return
                }
                removeSessionLocked(quickRunId, session)
                session = null
            }
            val shouldLaunch = session == null || !session.isActive
            if (session == null) {
                session = sessionFactory(
                    quickRun,
                    context.root,
                    stateScope,
                    terminalBackground,
                    terminalForeground,
                )
                sessionsById[quickRunId] = session
                mutableSessions.add(session)
            }
            selectedSessionId = quickRunId
            quickRunStore.recordRun(quickRunId)
            session.start()
            if (shouldLaunch) onLaunch(QuickRunLaunch.START)
        }
    }

    /** Selects a currently open session without starting or stopping its process. */
    internal fun selectSession(sessionId: String) {
        if (sessionId in sessionsById) selectedSessionId = sessionId
    }

    internal fun requestAddQuickRun() {
        dialogRequest = QuickRunDialogRequest.Add
    }

    internal fun requestStart(quickRunId: String) {
        startRequest = QuickRunStartRequest(quickRunId)
    }

    internal fun consumeStartRequest(request: QuickRunStartRequest) {
        if (startRequest === request) startRequest = null
    }

    internal fun dismissStartRequest() {
        startRequest = null
    }

    internal fun requestEditQuickRun(quickRunId: String) {
        if (quickRunStore.state.value.items.any { it.id == quickRunId }) {
            dialogRequest = QuickRunDialogRequest.Edit(quickRunId)
        }
    }

    internal fun requestDeleteQuickRun(quickRunId: String) {
        if (quickRunStore.state.value.items.any { it.id == quickRunId }) {
            dialogRequest = QuickRunDialogRequest.Delete(quickRunId)
        }
    }

    internal fun dismissQuickRunDialog() {
        dialogRequest = null
    }

    internal suspend fun saveQuickRun(quickRun: QuickRun): QuickRun {
        val saved = sessionMutex.withLock {
            val context = requireReadyWorkspace()
            val items = quickRunStore.state.value.items
            val updated = if (items.any { it.id == quickRun.id }) {
                items.map { if (it.id == quickRun.id) quickRun else it }
            } else {
                items + quickRun
            }
            quickRunStore.save(updated)
            synchronizeSessionsLocked(context, updated)
            quickRunStore.state.value.items.first { it.id == quickRun.id }
        }
        return saved
    }

    internal suspend fun deleteQuickRun(quickRunId: String) {
        sessionMutex.withLock {
            val context = requireReadyWorkspace()
            val updated = quickRunStore.state.value.items.filterNot { it.id == quickRunId }
            if (updated.size == quickRunStore.state.value.items.size) return
            quickRunStore.save(updated)
            synchronizeSessionsLocked(context, updated)
        }
    }

    internal fun closeSession(quickRunId: String): Job = stateScope.launch {
        sessionMutex.withLock {
            sessionsById[quickRunId]?.let { session -> removeSessionLocked(quickRunId, session) }
        }
    }

    internal fun stop(quickRunId: String): Job = stateScope.launch {
        sessionMutex.withLock { sessionsById[quickRunId]?.stopAndJoin() }
    }

    internal fun restart(
        quickRunId: String,
        terminalBackground: Color = Color.BLACK,
        terminalForeground: Color = Color.WHITE,
    ): Job = stateScope.launch {
        sessionMutex.withLock { restartLocked(quickRunId, terminalBackground, terminalForeground) }
    }

    private suspend fun restartLocked(quickRunId: String, terminalBackground: Color, terminalForeground: Color) {
        val current = quickRunStore.state.value.items.firstOrNull { it.id == quickRunId } ?: return
        var session = sessionsById[quickRunId] ?: return
        if (session.quickRun != current) {
            removeSessionLocked(quickRunId, session)
            session = sessionFactory(
                current,
                requireReadyWorkspace().root,
                stateScope,
                terminalBackground,
                terminalForeground,
            )
            sessionsById[quickRunId] = session
            mutableSessions.add(session)
        }
        selectedSessionId = quickRunId
        quickRunStore.recordRun(quickRunId)
        session.restart()
        onLaunch(QuickRunLaunch.RESTART)
    }

    /** Stops every starting or running process. The sessions stay open with their output, as after Stop. */
    internal fun stopRunning(): Job = stateScope.launch { stopRunningAndJoin() }

    internal suspend fun stopRunningAndJoin() {
        sessionMutex.withLock {
            coroutineScope {
                sessionsById.values.filter { it.isActive }.forEach { session -> launch { session.stopAndJoin() } }
            }
        }
    }

    /** Stops and closes all sessions. The sessions list is cleared after cleanup completes. */
    internal fun stopAll(): Job = stateScope.launch { stopAllAndJoin() }

    internal suspend fun stopAllAndJoin() {
        sessionMutex.withLock { closeSessionsLocked() }
    }

    internal suspend fun disposeAndJoin() {
        disposalMutex.withLock {
            if (!disposed.compareAndSet(false, true)) return
            workspaceObserver?.cancelAndJoin()
            stopAllAndJoin()
            removeShutdownHook()
            ownerJob?.cancel()
        }
    }

    internal fun dispose() {
        stateScope.launch { disposeAndJoin() }
    }

    private suspend fun switchWorkspace(next: WorkspaceStateContext?) {
        sessionMutex.withLock {
            if (workspaceContext == next) return
            closeSessionsLocked()
            dialogRequest = null
            startRequest = null
            workspaceContext = next
        }
    }

    private suspend fun synchronizeSessions(context: WorkspaceStateContext, quickRuns: List<QuickRun>) {
        sessionMutex.withLock {
            synchronizeSessionsLocked(context, quickRuns)
        }
    }

    private suspend fun synchronizeSessionsLocked(context: WorkspaceStateContext, quickRuns: List<QuickRun>) {
        if (workspaceContext != context) return
        val current = quickRuns.associateBy { it.id }
        val obsolete = sessionsById.keys - current.keys
        for (id in obsolete) {
            val removed = sessionsById[id] ?: continue
            removeSessionLocked(id, removed)
        }
    }

    private suspend fun removeSessionLocked(quickRunId: String, session: QuickRunSession) {
        withContext(NonCancellable) { session.close() }
        sessionsById.remove(quickRunId)
        mutableSessions.remove(session)
        if (selectedSessionId == quickRunId) selectedSessionId = mutableSessions.firstOrNull()?.run { quickRun.id }
    }

    private fun requireReadyWorkspace(): WorkspaceStateContext {
        val context = requireNotNull(workspaceContext) { "Quick Runs require an active workspace." }
        check(
            activeWorkspace.value?.let(::WorkspaceStateContext) == context &&
                quickRunStore.loadedWorkspaceContext.value == context &&
                quickRunStore.isReady.value,
        ) {
            "Quick Runs are still loading for the active workspace."
        }
        return context
    }

    private suspend fun closeSessionsLocked() {
        val sessions = sessionsById.values.toList()
        withContext(NonCancellable) {
            sessions.forEach { session ->
                try {
                    session.close()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    log.warn("Could not close Quick Run session {}", session.quickRun.id, error)
                }
            }
        }
        sessionsById.clear()
        mutableSessions.clear()
        selectedSessionId = null
    }

    private fun currentWorkspaceContext(): WorkspaceStateContext? = workspaceContext

    private fun removeShutdownHook() {
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook)
        } catch (_: IllegalStateException) {
            // The JVM is already shutting down; the registered hook is running cleanup.
        }
    }
}

internal sealed interface QuickRunDialogRequest {
    data object Add : QuickRunDialogRequest

    data class Edit(val quickRunId: String) : QuickRunDialogRequest

    data class Delete(val quickRunId: String) : QuickRunDialogRequest
}

/** A Run menu request to start [quickRunId]. Each request is a new instance, so picking the same item twice counts. */
internal class QuickRunStartRequest(val quickRunId: String)

internal enum class QuickRunLaunch(val analyticsAction: String) {
    START("start"),
    RESTART("restart"),
}

private val QuickRunSession.isActive: Boolean
    get() = status == QuickRunStatus.Starting || status == QuickRunStatus.Running

/** Reports only the launch kind; command text, environment, and paths never leave the client. */
private fun trackQuickRunLaunch(launch: QuickRunLaunch) {
    Analytics.track(AnalyticsEvent.QUICK_RUN_STARTED, mapOf("action" to launch.analyticsAction))
}

/** The active workspace's Quick Runs, most recently run first. */
@Composable
internal fun QuickRunPanelState.recentQuickRuns(): List<QuickRun> {
    val quickRunState by quickRuns.collectAsState()
    val runTimes by lastRunAt.collectAsState()
    return remember(quickRunState.items, runTimes) { quickRunState.items.sortedByLastRun(runTimes) }
}

/** What the Run menu shows for these Quick Runs. */
@Composable
internal fun QuickRunPanelState.quickRunMenuState(): QuickRunMenuState {
    val isReady by quickRunsReady.collectAsState()
    val quickRuns = recentQuickRuns()
    val runningIds = sessions.filter { it.isActive }.mapTo(HashSet()) { it.quickRun.id }
    return QuickRunMenuState(
        isReady = isReady,
        items = quickRuns.map { QuickRunMenuItem(it.id, it.name, isRunning = it.id in runningIds) },
    )
}

/** Quick Runs of one Agent host, following [activeWorkspace]; sessions stop when the host leaves the composition. */
@Composable
fun rememberQuickRunPanelState(activeWorkspace: ActiveWorkspace): QuickRunPanelState {
    val windowId = LocalAskimoWindowId.current.value
    val storeScope = remember(activeWorkspace) { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    val state = remember(activeWorkspace, windowId) {
        QuickRunPanelState(
            quickRunStore = QuickRunStore(WorkspaceStateStore.shared, activeWorkspace.workspace, storeScope),
            activeWorkspace = activeWorkspace.workspace,
            windowId = windowId,
        )
    }
    DisposableEffect(state) {
        onDispose {
            state.dispose()
            storeScope.cancel()
        }
    }
    return state
}
