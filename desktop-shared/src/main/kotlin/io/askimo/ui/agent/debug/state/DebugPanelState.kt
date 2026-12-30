/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.debug.DebugAdapter
import io.askimo.core.debug.DebugSourceResolver
import io.askimo.core.debug.DebugState
import io.askimo.core.debug.jdi.JdiSourceResolver
import io.askimo.core.language.CodeLanguage
import io.askimo.core.logging.logger
import io.askimo.core.run.RunService
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.debug.model.sourcePosition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Path

/**
 * The debug runs of one Agent host, by the id of the Quick Run tab that holds their output. The host reports the
 * program's launch, end and close; this attaches a debugger to the program, feeds what it learns about breakpoints to
 * [breakpointStore], and says where the program is stopped through [executionPoint].
 */
@Stable
class DebugPanelState internal constructor(
    private val breakpointStore: BreakpointStore,
    private val scope: CoroutineScope,
    private val adapterFor: (CodeLanguage) -> DebugAdapter? = { RunService.shared.debugAdapter(it) },
    private val sourcesFor: (Path) -> DebugSourceResolver = ::JdiSourceResolver,
) {
    private val log = logger<DebugPanelState>()
    private val lock = Any()
    private val runsById = mutableStateMapOf<String, DebugRun>()
    private val collectors = hashMapOf<String, Job>()
    private val mutableExecutionPoint = MutableStateFlow<ExecutionPoint?>(null)

    // Guarded by `lock`: which run's breakpoint statuses the editor shows, and what each run last reported.
    private var statusOwner: String? = null
    private var revision = 0L
    private val lastShown = hashMapOf<String, Pair<Long, Int>>()

    /** Where a program is stopped in the workspace, or null. It is the run that stopped last when several are stopped. */
    val executionPoint: StateFlow<ExecutionPoint?> = mutableExecutionPoint.asStateFlow()

    /** The debug run of the Quick Run tab [sessionId], or null when that tab isn't a debug run. */
    fun run(sessionId: String): DebugRun? = runsById[sessionId]

    /** Attaches to the program of tab [sessionId] that waits on [port]. Any run the tab had before is closed first. */
    fun attach(sessionId: String, port: Int, language: CodeLanguage, workspaceRoot: File) {
        val adapter = adapterFor(language)
        if (adapter == null) {
            log.warn("No debug adapter for {}", language)
            return
        }
        close(sessionId)
        val session = adapter.attach(port, sourcesFor(workspaceRoot.toPath()), breakpointStore.breakpoints)
        val run = DebugRun(sessionId, session)
        synchronized(lock) {
            runsById[sessionId] = run
            statusOwner = sessionId
            collectors[sessionId] = scope.launch {
                launch { run.state.collect { state -> onState(run, state) } }
                launch { session.breakpointStatus.collect { statuses -> reportStatuses(sessionId, statuses) } }
            }
        }
    }

    /** The program's process ended. A run that was still waiting to connect never will; the pane says so. */
    fun processEnded(sessionId: String) {
        val run = runsById[sessionId] ?: return
        if (run.state.value is DebugState.Connecting) run.hasExitedEarly = true
        run.close()
    }

    /** Disconnects from tab [sessionId]'s program, which keeps going, and forgets the run. */
    fun close(sessionId: String) {
        val run = synchronized(lock) {
            runsById.remove(sessionId)?.also {
                collectors.remove(sessionId)?.cancel()
                release(sessionId)
            }
        }
        run?.close()
    }

    fun closeAll() {
        runsById.keys.toList().forEach(::close)
    }

    private fun onState(run: DebugRun, state: DebugState) {
        synchronized(lock) {
            if (runsById[run.sessionId] === run) {
                when (state) {
                    is DebugState.Paused -> showStop(run.sessionId, state)
                    is DebugState.Ended -> release(run.sessionId)
                    DebugState.Connecting, DebugState.Running -> hideStop(run.sessionId)
                }
            }
        }
    }

    private fun showStop(sessionId: String, state: DebugState.Paused) {
        val stop = state.stop to state.selected
        if (lastShown[sessionId] == stop && mutableExecutionPoint.value?.sessionId == sessionId) return
        lastShown[sessionId] = stop
        val position = state.frames.getOrNull(state.selected)?.sourcePosition()
        if (position == null) {
            hideStop(sessionId)
        } else {
            mutableExecutionPoint.value = ExecutionPoint(sessionId, position.first, position.second, ++revision)
        }
    }

    private fun hideStop(sessionId: String) {
        lastShown.remove(sessionId)
        if (mutableExecutionPoint.value?.sessionId == sessionId) mutableExecutionPoint.value = null
    }

    /** The run is over: its stop and its say about breakpoints no longer count. */
    private fun release(sessionId: String) {
        hideStop(sessionId)
        if (statusOwner == sessionId) {
            statusOwner = null
            breakpointStore.clearStatuses()
        }
    }

    private fun reportStatuses(sessionId: String, statuses: Map<Breakpoint, BreakpointStatus>) {
        synchronized(lock) {
            if (statusOwner == sessionId && runsById.containsKey(sessionId)) breakpointStore.reportStatuses(statuses)
        }
    }
}

/** The debug runs of one Agent host. Every debugger disconnects when the host leaves the composition. */
@Composable
fun rememberDebugPanelState(breakpointStore: BreakpointStore): DebugPanelState {
    val scope = remember(breakpointStore) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    val state = remember(breakpointStore, scope) { DebugPanelState(breakpointStore, scope) }
    DisposableEffect(state) {
        onDispose {
            state.closeAll()
            scope.cancel()
        }
    }
    return state
}
