/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jediterm.terminal.ui.JediTermWidget
import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.ui.terminal.PtyTtyConnector
import io.askimo.ui.terminal.createTerminalWidget
import io.askimo.ui.terminal.getShellCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.awt.Color
import java.io.File
import java.nio.file.InvalidPathException
import java.util.concurrent.TimeUnit

internal sealed interface QuickRunStatus {
    data object Starting : QuickRunStatus

    data object Running : QuickRunStatus

    data class Exited(val code: Int) : QuickRunStatus

    data object Stopped : QuickRunStatus

    data class Failed(val message: String) : QuickRunStatus
}

internal fun quickRunShellCommand(shell: String, command: String, windows: Boolean): List<String> = when {
    !windows -> listOf(shell, "-c", command)
    shell.contains("powershell", ignoreCase = true) -> listOf(shell, "-NoLogo", "-Command", command)
    else -> listOf(shell, "/d", "/c", command)
}

internal class QuickRunSession(
    quickRun: QuickRun,
    workspaceRoot: File,
    private val environmentResolver: QuickRunEnvironmentResolver = QuickRunEnvironmentResolver.shared,
    private val terminalBackground: Color = Color.BLACK,
    private val terminalForeground: Color = Color.WHITE,
    private val scope: CoroutineScope = applicationScope,
) {
    private val log = logger<QuickRunSession>()
    private val operationMutex = Mutex()
    private var watcher: Job? = null
    private var runGeneration = 0L
    private var stoppingGeneration: Long? = null
    private var hasStarted = false

    val quickRun: QuickRun = quickRun.copy(env = quickRun.env.toList())
    val workspaceRoot: File = workspaceRoot.absoluteFile.normalize()

    var status by mutableStateOf<QuickRunStatus>(QuickRunStatus.Starting)
        private set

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
                overrides = quickRun.env,
            )
            fallbackNotice = environment.fallbackNotice
            val command = quickRunShellCommand(
                shell = getShellCommand(),
                command = quickRun.command,
                windows = ProcessBuilderExt.isWindows(),
            )
            val processBuilder = PtyProcessBuilder()
                .setDirectory(workingDirectory.absolutePath)
                .setCommand(command.toTypedArray())
                .setEnvironment(environment.values)
            startedProcess = processBuilder.start()
            startedConnector = PtyTtyConnector(startedProcess)
            createdWidget = createTerminalWidget(
                backgroundColor = terminalBackground,
                foregroundColor = terminalForeground,
                workDir = workingDirectory.absolutePath,
                connector = startedConnector,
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
            startedProcess?.let { stopProcessTree(it, startedConnector) }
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
        val wasStopped = stopProcessTree(currentProcess, connector, descendants)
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

    private fun watchExit(generation: Long, watchedProcess: PtyProcess) {
        watcher = scope.launch {
            val exitCode = withContext(Dispatchers.IO) { watchedProcess.waitFor() }
            if (runGeneration == generation && stoppingGeneration != generation) {
                status = QuickRunStatus.Exited(exitCode)
            }
        }
    }

    private suspend fun stopProcessTree(
        root: PtyProcess,
        ttyConnector: PtyTtyConnector?,
        descendants: List<ProcessHandle> = processDescendants(root),
    ): Boolean = withContext(Dispatchers.IO) { escalateProcessTreeStop(root, ttyConnector, descendants) }

    /** Ctrl+C, then terminate, then force-kill, stopping as soon as the process tree has exited. */
    private suspend fun escalateProcessTreeStop(
        root: PtyProcess,
        ttyConnector: PtyTtyConnector?,
        descendants: List<ProcessHandle>,
    ): Boolean {
        try {
            ttyConnector?.write(byteArrayOf(INTERRUPT_BYTE))
        } catch (error: Exception) {
            log.debug("Could not send Ctrl+C to Quick Run {}: {}", quickRun.id, error)
        }
        if (waitForProcessTreeExit(root, descendants, CTRL_C_GRACE_SECONDS)) return true

        descendants.filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroy)
        if (root.isAlive) root.destroy()
        if (waitForProcessTreeExit(root, descendants, TERMINATE_GRACE_SECONDS)) return true

        descendants.filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly)
        if (root.isAlive) root.destroyForcibly()
        return waitForProcessTreeExit(root, descendants, FORCE_KILL_WAIT_SECONDS)
    }

    private suspend fun waitForProcessTreeExit(
        root: Process,
        descendants: List<ProcessHandle>,
        timeoutSeconds: Long,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        while (root.isAlive || descendants.any(ProcessHandle::isAlive)) {
            if (System.nanoTime() >= deadline) return false
            delay(PROCESS_POLL_INTERVAL_MILLIS)
        }
        return true
    }

    private fun failMissingDirectory(path: String) {
        resolvedWorkingDirectory = null
        status = QuickRunStatus.Failed("Working directory not found: $path")
    }

    private fun processDescendants(process: PtyProcess): List<ProcessHandle> = try {
        ProcessHandle.of(process.pid()).orElse(null)?.descendants()?.use { it.toList() }.orEmpty()
    } catch (_: UnsupportedOperationException) {
        emptyList()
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
        const val CTRL_C_GRACE_SECONDS = 3L
        const val TERMINATE_GRACE_SECONDS = 2L
        const val FORCE_KILL_WAIT_SECONDS = 1L
        const val PROCESS_POLL_INTERVAL_MILLIS = 25L
        val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
