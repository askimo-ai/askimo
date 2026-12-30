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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.analytics.Analytics
import io.askimo.core.analytics.AnalyticsEvent
import io.askimo.core.language.CodeLanguage
import io.askimo.core.logging.logger
import io.askimo.core.run.RunTargetKind
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.model.QuickRunMenuState
import io.askimo.ui.agent.quickrun.model.QuickRunState
import io.askimo.ui.agent.quickrun.model.resolveQuickRunWorkingDirectory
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
import java.nio.file.InvalidPathException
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
    private val targetPlanner: QuickRunTargetPlanner = QuickRunTargetPlanner(),
    private val debugListener: QuickRunDebugListener? = null,
) {
    private val stateScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ownerJob: Job? = if (scope == null) stateScope.coroutineContext[Job] else null
    private val log = logger<QuickRunPanelState>()
    private val sessionMutex = Mutex()
    private val disposalMutex = Mutex()
    private val disposed = AtomicBoolean(false)
    private val sessionsById = linkedMapOf<String, QuickRunSession>()
    private val mutableSessions = mutableStateListOf<QuickRunSession>()

    /** Temporary sessions, started from a file rather than a saved Quick Run, by session id. */
    private val transientTargets = mutableStateMapOf<String, QuickRunTargetKey>()

    /** For each debug session, the job that tells the listener when its process has ended. */
    private val debugWatchers = hashMapOf<String, Job>()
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

    internal var isManageDialogRequested by mutableStateOf(false)
        private set

    /** Ids of the open temporary sessions, which run a target from a file and aren't saved. */
    internal val transientSessionIds: Set<String> get() = transientTargets.keys

    /** Whether [sessionId] is a debug run: its program waits for a debugger, so it can't be saved as a Quick Run. */
    internal fun isDebugSession(sessionId: String): Boolean = transientTargets[sessionId]?.isDebug == true

    /** A run the Run menu, editor or file tree asked for; the header starts it, since it holds the terminal colors. */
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
                    if (workspaceContext == context) {
                        quickRunStore.state.collect { state ->
                            sessionMutex.withLock { synchronizeSessionsLocked(context, state.items) }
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

    /**
     * Runs the target at [QuickRunStartRequest.Target.offset] in a temporary session, or selects its session when it
     * is already starting or running.
     */
    internal fun runTarget(
        request: QuickRunStartRequest.Target,
        terminalBackground: Color = Color.BLACK,
        terminalForeground: Color = Color.WHITE,
    ): Job = stateScope.launch {
        val key = targetPlanner.keyAt(request.file, request.offset, request.isDebug)
        sessionMutex.withLock {
            runTargetLocked(key, terminalBackground, terminalForeground, QuickRunLaunchAction.START)
        }
    }

    /**
     * Saves, detects and plans [key] again, then starts it in its tab, replacing the tab's previous session. A run
     * that can't be prepared shows Failed with the reason in that tab. A debug run tells the listener to attach to its
     * port once the process starts.
     */
    private suspend fun runTargetLocked(
        key: QuickRunTargetKey,
        terminalBackground: Color,
        terminalForeground: Color,
        action: QuickRunLaunchAction,
    ) {
        check(!disposed.get()) { "Quick Run panel state has been disposed." }
        val context = requireReadyWorkspace()
        val id = key.sessionId
        val previous = sessionsById[id]
        if (action == QuickRunLaunchAction.START && previous?.isActive == true) {
            selectedSessionId = id
            return
        }
        val prepared = targetPlanner.prepare(key)
        val session = sessionFactory(prepared.quickRun, context.root, stateScope, terminalBackground, terminalForeground)
        val previousIndex = previous?.let(mutableSessions::indexOf) ?: -1
        if (previous != null) withContext(NonCancellable) { previous.close() }
        endDebugLocked(id)
        if (previousIndex >= 0) mutableSessions[previousIndex] = session else mutableSessions.add(session)
        sessionsById[id] = session
        transientTargets[id] = key
        selectedSessionId = id
        val failure = prepared.failure
        if (failure != null) {
            session.fail(failure)
        } else {
            session.start()
            val debugPort = prepared.debugPort
            val language = prepared.language
            if (debugPort != null && language != null) launchDebugLocked(id, session, debugPort, language, context.root)
            onLaunch(QuickRunLaunch(action, prepared.kind, prepared.buildSystemId, isDebug = key.isDebug))
        }
    }

    private fun launchDebugLocked(id: String, session: QuickRunSession, port: Int, language: CodeLanguage, root: File) {
        val listener = debugListener ?: return
        listener.onLaunch(QuickRunDebugLaunch(id, port, language, root))
        debugWatchers[id] = stateScope.launch {
            session.statuses.first { it != QuickRunStatus.Starting && it != QuickRunStatus.Running }
            listener.onProcessEnded(id)
        }
    }

    /** Stops watching [sessionId]'s process and tells the listener to let go of its debug session, if it has one. */
    private suspend fun endDebugLocked(sessionId: String) {
        val watcher = debugWatchers.remove(sessionId) ?: return
        withContext(NonCancellable) { watcher.cancelAndJoin() }
        debugListener?.onClosed(sessionId)
    }

    /** Selects a currently open session without starting or stopping its process. */
    internal fun selectSession(sessionId: String) {
        if (sessionId in sessionsById) selectedSessionId = sessionId
    }

    /** Opens Add Quick Run, filled in from the temporary session [fromSessionId] when it is one. A debug run can't be saved. */
    internal fun requestAddQuickRun(fromSessionId: String? = null) {
        val template = fromSessionId?.takeIf { it in transientTargets && !isDebugSession(it) }?.let(sessionsById::get)
        dialogRequest = if (fromSessionId != null && template != null) {
            QuickRunDialogRequest.AddFrom(template.quickRun, fromSessionId)
        } else {
            QuickRunDialogRequest.Add
        }
    }

    internal fun requestManageQuickRuns() {
        if (quickRunStore.isReady.value) isManageDialogRequested = true
    }

    internal fun dismissManageQuickRuns() {
        isManageDialogRequested = false
    }

    internal fun requestStart(quickRunId: String) {
        startRequest = QuickRunStartRequest.Saved(quickRunId)
    }

    /** Asks the header to run the target at [offset] in [file]; a null [offset] runs the file's primary target. */
    internal fun requestRunTarget(file: File, offset: Int?) {
        startRequest = QuickRunStartRequest.Target(file, offset)
    }

    /** Like [requestRunTarget], but starts the program with a debugger attached. */
    internal fun requestDebugTarget(file: File, offset: Int?) {
        startRequest = QuickRunStartRequest.Target(file, offset, isDebug = true)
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

    /**
     * Saves [quickRun]. When it was made from the temporary session [replacingSessionId] and still launches the same
     * way (command, working directory, environment), that session becomes the Quick Run's session.
     */
    internal suspend fun saveQuickRun(quickRun: QuickRun, replacingSessionId: String? = null): QuickRun {
        val saved = sessionMutex.withLock {
            val context = requireReadyWorkspace()
            val items = quickRunStore.state.value.items
            val updated = if (items.any { it.id == quickRun.id }) {
                items.map { if (it.id == quickRun.id) quickRun else it }
            } else {
                items + quickRun
            }
            quickRunStore.save(updated)
            val stored = quickRunStore.state.value.items.first { it.id == quickRun.id }
            val temporary = replacingSessionId?.takeIf { it in transientTargets }?.let(sessionsById::get)
            if (replacingSessionId != null && temporary != null && temporary.quickRun.launchesLike(stored, context.root)) {
                sessionsById.remove(replacingSessionId)
                transientTargets.remove(replacingSessionId)
                sessionsById[stored.id] = temporary
                temporary.rebind(stored)
                if (selectedSessionId == replacingSessionId) selectedSessionId = stored.id
            }
            synchronizeSessionsLocked(context, updated)
            stored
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
        transientTargets[quickRunId]?.let { key ->
            runTargetLocked(key, terminalBackground, terminalForeground, QuickRunLaunchAction.RESTART)
            return
        }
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
            removeShutdownHook(shutdownHook)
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
            isManageDialogRequested = false
            startRequest = null
            workspaceContext = next
        }
    }

    private suspend fun synchronizeSessionsLocked(context: WorkspaceStateContext, quickRuns: List<QuickRun>) {
        if (workspaceContext != context) return
        val current = quickRuns.associateBy { it.id }
        val obsolete = sessionsById.keys - current.keys - transientTargets.keys
        for (id in obsolete) {
            val removed = sessionsById[id] ?: continue
            removeSessionLocked(id, removed)
        }
    }

    private suspend fun removeSessionLocked(quickRunId: String, session: QuickRunSession) {
        withContext(NonCancellable) { session.close() }
        endDebugLocked(quickRunId)
        sessionsById.remove(quickRunId)
        transientTargets.remove(quickRunId)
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
        debugWatchers.keys.toList().forEach { endDebugLocked(it) }
        sessionsById.clear()
        transientTargets.clear()
        mutableSessions.clear()
        selectedSessionId = null
    }
}

private fun removeShutdownHook(hook: Thread) {
    try {
        Runtime.getRuntime().removeShutdownHook(hook)
    } catch (_: IllegalStateException) {
        // The JVM is already shutting down; the registered hook is running cleanup.
    }
}

/** A debug run just started: its program waits on [port] for a debugger, and [workspaceRoot] holds its sources. */
data class QuickRunDebugLaunch(
    val sessionId: String,
    val port: Int,
    val language: CodeLanguage,
    val workspaceRoot: File,
)

/**
 * What the host does about the debug runs of its Quick Runs, so the Quick Runs don't depend on the debugger. A run's
 * tab id is its [QuickRunDebugLaunch.sessionId]; a restart reports [onClosed] for the old launch before [onLaunch] for the new one.
 */
interface QuickRunDebugListener {
    /** The program of a debug run was started; attach to it. */
    fun onLaunch(launch: QuickRunDebugLaunch)

    /** The process of [sessionId] has ended, was stopped, or failed to start. */
    fun onProcessEnded(sessionId: String)

    /** The tab of [sessionId] closed or restarted, or the workspace changed. */
    fun onClosed(sessionId: String)
}

internal sealed interface QuickRunDialogRequest {
    data object Add : QuickRunDialogRequest

    data class Edit(val quickRunId: String) : QuickRunDialogRequest

    data class Delete(val quickRunId: String) : QuickRunDialogRequest

    /** Add, filled in from the temporary session [sessionId], which runs [quickRun]. */
    data class AddFrom(val quickRun: QuickRun, val sessionId: String) : QuickRunDialogRequest
}

/** A request to start a run. Each request is a new instance, so asking for the same run twice counts. */
internal sealed interface QuickRunStartRequest {
    /** A saved Quick Run picked in the Run menu. */
    class Saved(val quickRunId: String) : QuickRunStartRequest

    /**
     * The target at [offset] in [file], from the editor or the file tree; null runs the file's primary target. A
     * [isDebug] run waits for a debugger.
     */
    class Target(val file: File, val offset: Int?, val isDebug: Boolean = false) : QuickRunStartRequest
}

internal enum class QuickRunLaunchAction(val analyticsValue: String) {
    START("start"),
    RESTART("restart"),
}

/** A process launch. [targetKind] and [buildSystemId] are set for runs of a target in a file. */
internal data class QuickRunLaunch(
    val action: QuickRunLaunchAction,
    val targetKind: RunTargetKind? = null,
    val buildSystemId: String? = null,
    val isDebug: Boolean = false,
) {
    /** Only the kinds of launch, target and build tool; never names, commands, environment or paths. */
    val analyticsProperties: Map<String, String>
        get() = buildMap {
            put("action", action.analyticsValue)
            put("origin", if (targetKind == null) "saved" else "target")
            targetKind?.let { put("kind", it.name.lowercase()) }
            buildSystemId?.let { put("build", it) }
            if (targetKind != null) put("mode", if (isDebug) "debug" else "run")
        }

    companion object {
        val START = QuickRunLaunch(QuickRunLaunchAction.START)
        val RESTART = QuickRunLaunch(QuickRunLaunchAction.RESTART)
    }
}

private val QuickRunSession.isActive: Boolean
    get() = status == QuickRunStatus.Starting || status == QuickRunStatus.Running

private fun trackQuickRunLaunch(launch: QuickRunLaunch) {
    Analytics.track(AnalyticsEvent.QUICK_RUN_STARTED, launch.analyticsProperties)
}

/** Whether [other] runs the same command in the same directory with the same environment. */
private fun QuickRun.launchesLike(other: QuickRun, root: File): Boolean = command == other.command &&
    useShellEnvironment == other.useShellEnvironment &&
    env == other.env &&
    resolvedDirectory(root)?.let { it == other.resolvedDirectory(root) } == true

private fun QuickRun.resolvedDirectory(root: File): File? = try {
    resolveQuickRunWorkingDirectory(workingDirectory, root).absoluteFile.normalize()
} catch (_: InvalidPathException) {
    null
}

/** The active workspace's Quick Runs, most recently run first. */
@Composable
internal fun QuickRunPanelState.recentQuickRuns(): List<QuickRun> {
    val quickRunState by quickRuns.collectAsState()
    val runTimes by lastRunAt.collectAsState()
    return remember(quickRunState.items, runTimes) { quickRunState.items.sortedByLastRun(runTimes) }
}

/** What the Run menu needs to enable its actions without listing saved Quick Run names. */
@Composable
internal fun QuickRunPanelState.quickRunMenuState(): QuickRunMenuState {
    val isReady by quickRunsReady.collectAsState()
    return QuickRunMenuState(
        isReady = isReady,
        hasRunning = sessions.any { it.isActive },
    )
}

/**
 * Quick Runs of one Agent host, following [activeWorkspace]; sessions stop when the host leaves the composition.
 * [debugListener] hears about the host's debug runs.
 */
@Composable
fun rememberQuickRunPanelState(activeWorkspace: ActiveWorkspace, debugListener: QuickRunDebugListener? = null): QuickRunPanelState {
    val windowId = LocalAskimoWindowId.current.value
    val storeScope = remember(activeWorkspace) { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    val state = remember(activeWorkspace, windowId, debugListener) {
        QuickRunPanelState(
            quickRunStore = QuickRunStore(WorkspaceStateStore.shared, activeWorkspace.workspace, storeScope),
            activeWorkspace = activeWorkspace.workspace,
            windowId = windowId,
            debugListener = debugListener,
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
