/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jediterm.terminal.ui.JediTermWidget
import com.pty4j.PtyProcess
import io.askimo.core.agent.service.QuickRunEnvironmentResolver
import io.askimo.core.agent.service.processDescendants
import io.askimo.core.agent.service.stopProcessTree
import io.askimo.core.logging.logger
import io.askimo.core.terminal.service.getShellCommand
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.model.quickRunShellCommand
import io.askimo.ui.agent.quickrun.model.resolveQuickRunWorkingDirectory
import io.askimo.ui.common.terminal.PtyTtyConnector
import io.askimo.ui.common.terminal.createTerminalWidget
import io.askimo.ui.common.terminal.startTerminalProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.awt.Color
import java.io.File
import java.nio.file.InvalidPathException

internal sealed interface QuickRunStatus {
    data object Starting : QuickRunStatus

    data object Running : QuickRunStatus

    data class Exited(val code: Int) : QuickRunStatus

    data object Stopped : QuickRunStatus

    data class Failed(val message: String) : QuickRunStatus
}

internal class QuickRunSession(
    quickRun: QuickRun,
    workspaceRoot: File,
    private val environmentResolver: QuickRunEnvironmentResolver = QuickRunEnvironmentResolver.shared,
    private val terminalBackground: Color = Color.BLACK,
    private val terminalForeground: Color = Color.WHITE,
    private val scope: CoroutineScope = applicationScope,
    private val windowId: String? = null,
) {
    private val log = logger<QuickRunSession>()
    private val operationMutex = Mutex()
    private var watcher: Job? = null
    private var runGeneration = 0L
    private var stoppingGeneration: Long? = null
    private var hasStarted = false

    /** What this session runs. Only [rebind] changes it, when a temporary run is saved as this Quick Run. */
    var quickRun: QuickRun by mutableStateOf(quickRun.copy(env = quickRun.env.toList()))
        private set
    val workspaceRoot: File = workspaceRoot.absoluteFile.normalize()

    private val statusState = mutableStateOf<QuickRunStatus>(QuickRunStatus.Starting)
    private val mutableStatuses = MutableStateFlow<QuickRunStatus>(QuickRunStatus.Starting)

    var status: QuickRunStatus
        get() = statusState.value
        private set(value) {
            statusState.value = value
            mutableStatuses.value = value
        }

    /** [status] as a flow, for code that isn't composing. */
    val statuses: StateFlow<QuickRunStatus> = mutableStatuses.asStateFlow()

    var runCount by mutableIntStateOf(0)
        private set

    var widget by mutableStateOf<JediTermWidget?>(null)
        private set

    var resolvedWorkingDirectory by mutableStateOf<File?>(null)
        private set

    var fallbackNotice by mutableStateOf<String?>(null)
        private set

    @Volatile
    private var process: PtyProcess? = null

    @Volatile
    private var connector: PtyTtyConnector? = null

    val processId: Long?
        get() = process?.let { current ->
            try {
                current.pid()
            } catch (_: UnsupportedOperationException) {
                null
            }
        }

    /** Starts a new process unless this session is already starting or running. */
    fun start() {
        scope.launch {
            operationMutex.withLock {
                val isAlreadyRunning = (status == QuickRunStatus.Starting && hasStarted) || status == QuickRunStatus.Running
                if (!isAlreadyRunning) startLocked()
            }
        }
    }

    /** Stops the process with Ctrl+C, then terminates and force-kills any remaining process tree. */
    fun stop() {
        scope.launch { stopAndJoin() }
    }

    /** Stops the current process and starts a fresh process in the same session. */
    fun restart() {
        scope.launch {
            operationMutex.withLock {
                stopLocked()
                discardWidget()
                startLocked()
            }
        }
    }

    /** Stops and releases the widget, for removing a session or disposing its owner. */
    suspend fun close() {
        operationMutex.withLock {
            stopLocked()
            discardWidget()
            process = null
            connector = null
        }
    }

    internal suspend fun stopAndJoin() {
        operationMutex.withLock { stopLocked() }
    }

    /** Gives a running or finished session a new identity that launches the same way, without restarting it. */
    internal fun rebind(quickRun: QuickRun) {
        this.quickRun = quickRun.copy(env = quickRun.env.toList())
    }

    /** Shows [message] as Failed in a session that never started, for a run that couldn't be prepared. */
    internal suspend fun fail(message: String) {
        operationMutex.withLock {
            if (!hasStarted) status = QuickRunStatus.Failed(message)
        }
    }

    private suspend fun startLocked() {
        status = QuickRunStatus.Starting
        if (hasStarted) runCount++
        hasStarted = true

        discardWidget()
        process = null
        connector = null
        fallbackNotice = null

        val workingDirectory = try {
            resolveQuickRunWorkingDirectory(quickRun.workingDirectory, workspaceRoot)
        } catch (_: InvalidPathException) {
            failMissingDirectory(quickRun.workingDirectory)
            return
        } catch (_: SecurityException) {
            failMissingDirectory(quickRun.workingDirectory)
            return
        }
        if (!workingDirectory.isDirectory) {
            failMissingDirectory(workingDirectory.absolutePath)
            return
        }
        resolvedWorkingDirectory = workingDirectory

        var startedProcess: PtyProcess? = null
        var startedConnector: PtyTtyConnector? = null
        var createdWidget: JediTermWidget? = null
        try {
            val environment = environmentResolver.resolve(
                useShellEnvironment = quickRun.useShellEnvironment,
                overrides = quickRun.env.associate { it.name to it.value },
            )
            fallbackNotice = environment.fallbackNotice
            val command = quickRunShellCommand(
                shell = getShellCommand(),
                command = quickRun.command,
                windows = ProcessBuilderExt.isWindows(),
            )
            startedConnector = startTerminalProcess(command, workingDirectory.absolutePath, environment.values)
            startedProcess = startedConnector.process
            createdWidget = createTerminalWidget(
                backgroundColor = terminalBackground,
                foregroundColor = terminalForeground,
                workDir = workingDirectory.absolutePath,
                connector = startedConnector,
                windowId = windowId,
            ).apply { start() }

            val generation = ++runGeneration
            process = startedProcess
            connector = startedConnector
            widget = createdWidget
            status = QuickRunStatus.Running
            watchExit(generation, startedProcess)
        } catch (cancelled: CancellationException) {
            // The only suspension point (environment resolution) precedes process/widget creation,
            // so there is nothing to clean up here.
            throw cancelled
        } catch (error: Exception) {
            createdWidget?.let(::closeWidget)
            startedProcess?.let { stopRun(it, startedConnector) }
            process = null
            connector = null
            widget = null
            status = QuickRunStatus.Failed("Could not start Quick Run: ${error.message.oneLine()}")
        }
    }

    private suspend fun stopLocked() {
        val currentProcess = process ?: return
        val descendants = processDescendants(currentProcess)
        if (!currentProcess.isAlive && descendants.none(ProcessHandle::isAlive)) return

        val generation = runGeneration
        stoppingGeneration = generation
        val wasStopped = stopRun(currentProcess, connector, descendants)
        if (runGeneration == generation) {
            runGeneration++
            stoppingGeneration = null
            status = if (wasStopped) {
                QuickRunStatus.Stopped
            } else {
                QuickRunStatus.Failed("Could not stop the Quick Run process tree.")
            }
        }
    }

    private fun watchExit(generation: Long, watchedProcess: Process) {
        watcher = scope.launch {
            val exitCode = withContext(Dispatchers.IO) { watchedProcess.waitFor() }
            if (runGeneration == generation && stoppingGeneration != generation) {
                status = QuickRunStatus.Exited(exitCode)
            }
        }
    }

    private suspend fun stopRun(
        root: Process,
        ttyConnector: PtyTtyConnector?,
        descendants: List<ProcessHandle> = processDescendants(root),
    ): Boolean = stopProcessTree(root, descendants) {
        try {
            ttyConnector?.write(byteArrayOf(INTERRUPT_BYTE))
        } catch (error: Exception) {
            log.debug("Could not send Ctrl+C to Quick Run {}: {}", quickRun.id, error)
        }
    }

    private fun failMissingDirectory(path: String) {
        resolvedWorkingDirectory = null
        status = QuickRunStatus.Failed("Working directory not found: $path")
    }

    private fun discardWidget() {
        widget?.let(::closeWidget)
        widget = null
    }

    private fun closeWidget(widget: JediTermWidget) {
        try {
            widget.close()
        } catch (error: Exception) {
            log.warn("Could not close Quick Run terminal widget {}", quickRun.id, error)
        }
    }

    private fun String?.oneLine(): String = this?.lineSequence()?.firstOrNull()?.ifBlank { null } ?: "unknown error"

    private companion object {
        const val INTERRUPT_BYTE: Byte = 3
        val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
