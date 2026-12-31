/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import com.sun.jdi.Bootstrap
import com.sun.jdi.Location
import com.sun.jdi.ThreadReference
import com.sun.jdi.VMDisconnectedException
import com.sun.jdi.VirtualMachine
import com.sun.jdi.connect.AttachingConnector
import com.sun.jdi.connect.Connector
import com.sun.jdi.connect.IllegalConnectorArgumentsException
import com.sun.jdi.event.BreakpointEvent
import com.sun.jdi.event.ClassPrepareEvent
import com.sun.jdi.event.EventSet
import com.sun.jdi.event.StepEvent
import com.sun.jdi.event.VMDeathEvent
import com.sun.jdi.event.VMDisconnectEvent
import com.sun.jdi.event.VMStartEvent
import com.sun.jdi.request.EventRequest
import com.sun.jdi.request.InvalidRequestStateException
import com.sun.jdi.request.StepRequest
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.debug.DebugSession
import io.askimo.core.debug.DebugSourceResolver
import io.askimo.core.debug.DebugState
import io.askimo.core.debug.DebugVariable
import io.askimo.core.logging.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * A JDI client for one program that waits for a debugger on 127.0.0.1:[port]. [start] connects, retrying until the
 * program listens; it sets the breakpoints and then lets the program run.
 *
 * Three kinds of callers meet here, and all of them take `lock` around anything that touches the program or the
 * state below it: the thread that connects and then reads the program's events, the UI's commands (run in order on
 * one worker thread, so the UI never waits for the program), and the collector of the requested breakpoints.
 */
internal class JdiDebugSession(
    private val port: Int,
    private val sources: DebugSourceResolver,
    private val breakpoints: StateFlow<List<Breakpoint>>,
    private val retryMillis: Long = RETRY_MILLIS,
) : DebugSession {
    private val log = logger<JdiDebugSession>()
    private val lock = ReentrantLock()
    private val executor = Executors.newSingleThreadExecutor(daemonThreads("askimo-jdi-commands-$port"))
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val store = JdiVariableStore()
    private val stack = JdiStack(sources, store)
    private val mutableState = MutableStateFlow<DebugState>(DebugState.Connecting)
    private val mutableStatus = MutableStateFlow(breakpoints.value.associateWith { BreakpointStatus.UNVERIFIED })

    override val state: StateFlow<DebugState> = mutableState.asStateFlow()
    override val breakpointStatus: StateFlow<Map<Breakpoint, BreakpointStatus>> = mutableStatus.asStateFlow()

    // Everything below is guarded by `lock`, except `isClosed` and `connectThread`.
    private var vm: VirtualMachine? = null
    private var registry: JdiBreakpointRegistry? = null
    private var requested: List<Breakpoint> = emptyList()
    private var pausedThread: ThreadReference? = null
    private var activeStep: StepRequest? = null
    private var stepStart: StepStart? = null
    private var autoSteps = 0
    private var stops = 0L

    @Volatile
    private var isClosed = false

    @Volatile
    private var connectThread: Thread? = null

    fun start() {
        scope.launch {
            breakpoints.collect { list ->
                lock.withLock {
                    requested = list
                    guarded { updateBreakpoints() }
                }
            }
        }
        connectThread = thread(name = "askimo-jdi-events-$port", isDaemon = true) { connectAndRead() }
    }

    override fun resume() = command(::resumeNow)

    private fun resumeNow() {
        val machine = vm ?: return
        if (mutableState.value !is DebugState.Paused) return
        autoSteps = 0
        leavePause()
        machine.resume()
    }

    override fun stepOver() = step(StepRequest.STEP_OVER)

    override fun stepInto() = step(StepRequest.STEP_INTO)

    override fun stepOut() = step(StepRequest.STEP_OUT)

    override fun selectFrame(index: Int) = command { showFrame(index) }

    private fun showFrame(index: Int) {
        val paused = mutableState.value as? DebugState.Paused ?: return
        val thread = pausedThread ?: return
        if (index !in paused.frames.indices || index == paused.selected) return
        val shown = stack.variables(thread.frame(index))
        mutableState.value = paused.copy(selected = index, variables = shown.variables, hasVariableInfo = shown.hasInfo)
    }

    override suspend fun expand(variable: DebugVariable): List<DebugVariable> {
        if (mutableState.value !is DebugState.Paused) return emptyList()
        return withContext(dispatcher) {
            lock.withLock {
                try {
                    if (mutableState.value is DebugState.Paused) store.children(variable.id) else emptyList()
                } catch (error: VMDisconnectedException) {
                    log.debug("The program ended while reading variables.", error)
                    end(null)
                    emptyList()
                } catch (error: RuntimeException) {
                    log.debug("Could not read the children of ${variable.name}.", error)
                    emptyList()
                }
            }
        }
    }

    override fun close() {
        val machine = lock.withLock {
            isClosed = true
            vm
        }
        try {
            machine?.dispose()
        } catch (_: VMDisconnectedException) {
            log.debug("The program had ended already.")
        }
        connectThread?.interrupt()
        end(null)
    }

    private fun step(depth: Int) = command { stepNow(depth) }

    private fun stepNow(depth: Int) {
        val machine = vm ?: return
        val thread = pausedThread ?: return
        if (mutableState.value !is DebugState.Paused) return
        autoSteps = 0
        stepStart = StepStart(depth, thread.frame(0).location(), thread.frameCount())
        startStep(machine, thread, depth)
        leavePause()
        machine.resume()
    }

    private fun connectAndRead() {
        val connector = Bootstrap.virtualMachineManager().attachingConnectors().firstOrNull { it.name() == SOCKET_ATTACH }
        if (connector == null) {
            end("This Java runtime can't attach a debugger.")
            return
        }
        val arguments = connector.defaultArguments()
        arguments["hostname"]?.setValue(LOOPBACK)
        arguments["port"]?.setValue(port.toString())
        arguments["timeout"]?.setValue(ATTACH_TIMEOUT_MILLIS.toString())
        while (!isClosed) {
            val machine = try {
                tryAttach(connector, arguments)
            } catch (error: IllegalConnectorArgumentsException) {
                log.warn("Could not attach the debugger.", error)
                end(error.message)
                return
            }
            if (machine != null) {
                if (attached(machine)) readEvents(machine)
                return
            }
            if (!pause(retryMillis)) return
        }
    }

    /** Null while nothing listens yet, or what listens isn't ready for a debugger: the caller tries again. */
    private fun tryAttach(connector: AttachingConnector, arguments: Map<String, Connector.Argument>): VirtualMachine? = try {
        connector.attach(arguments)
    } catch (_: IOException) {
        null
    }

    /** False when the session was closed while connecting. */
    private fun attached(machine: VirtualMachine): Boolean = lock.withLock {
        if (isClosed) {
            machine.dispose()
            return false
        }
        vm = machine
        registry = JdiBreakpointRegistry(machine, sources)
        requested = breakpoints.value
        guarded {
            updateBreakpoints()
            // suspend=y holds the program back until handle() reads its start event, after this, and resumes it.
            mutableState.value = DebugState.Running
        }
        true
    }

    private fun readEvents(machine: VirtualMachine) {
        try {
            while (true) {
                val events = machine.eventQueue().remove()
                if (lock.withLock { handleSafely(machine, events) }) return
            }
        } catch (_: VMDisconnectedException) {
            end(null)
        } catch (_: InterruptedException) {
            log.debug("Stopped reading events: the session was closed.")
        }
    }

    /** True when the program has ended and there is nothing more to read. */
    private fun handleSafely(machine: VirtualMachine, events: EventSet): Boolean = try {
        handle(machine, events)
    } catch (error: VMDisconnectedException) {
        log.debug("The program ended while handling its events.", error)
        end(null)
        true
    } catch (error: Exception) {
        log.warn("Could not handle a debugger event.", error)
        false
    }

    private fun handle(machine: VirtualMachine, events: EventSet): Boolean {
        var hitBy: ThreadReference? = null
        var stepped: StepEvent? = null
        var isStart = false
        for (event in events) {
            when (event) {
                is VMStartEvent -> isStart = true

                is ClassPrepareEvent -> prepared(event)

                is BreakpointEvent -> hitBy = event.thread()

                is StepEvent -> if (event.request() == activeStep) stepped = event

                is VMDeathEvent, is VMDisconnectEvent -> {
                    end(null)
                    return true
                }

                else -> Unit
            }
        }
        val hit = hitBy
        val step = stepped
        when {
            hit != null -> {
                autoSteps = 0
                deleteStep(machine)
                publishStop(hit)
            }

            step != null -> afterStep(machine, step)

            // Only this ends the hold of suspend=y. The program suspends itself for its start only after the debugger
            // has connected, so a resume sent before this event can reach it first and change nothing, leaving it
            // suspended for good. Nothing in the program could run before this, so no later event holds a thread yet.
            isStart -> events.resume()

            else -> events.resume()
        }
        return false
    }

    /** A failure to set breakpoints in a class must not leave the thread that loaded it suspended. */
    private fun prepared(event: ClassPrepareEvent) {
        try {
            registry?.classPrepared(event.referenceType())
            publishStatuses()
        } catch (error: VMDisconnectedException) {
            log.debug("The program ended while setting breakpoints.", error)
        } catch (error: Exception) {
            log.warn("Could not set breakpoints in ${event.referenceType().name()}.", error)
        }
    }

    /**
     * Decides whether the program stops where a line step ended, or takes another step that the user doesn't see:
     * - outside the workspace's code, it steps out again;
     * - in code that a workspace class inlined from a library (Kotlin's `map` or `forEach`), it steps over, staying
     *   in the method until it gets back to the user's code;
     * - a Step Over that reaches the inlined body of a function called on the line it started on steps over that
     *   body, as it would over a call;
     * - after such steps, back on the line it started on and further on in it, it goes on with the step the user
     *   asked for, so that the step ends at the next line or the next call of the workspace. Back at the start of that
     *   line, as in a loop, it stops.
     *
     * A class exclusion filter can't do this: the step it filters out still ends, and the program runs on freely.
     * After [MAX_AUTO_STEPS] steps it stops wherever it is, so that a long loop on one line doesn't hide the program.
     */
    private fun afterStep(machine: VirtualMachine, event: StepEvent) {
        deleteStep(machine)
        val thread = event.thread()
        val location = event.location()
        val frames = thread.frameCount()
        val start = stepStart
        val next = when {
            autoSteps >= MAX_AUTO_STEPS -> null
            stack.sourceFile(location) == null -> if (stack.isInWorkspaceClass(location)) StepRequest.STEP_OVER else StepRequest.STEP_OUT
            start == null -> null
            start.depth == StepRequest.STEP_OVER && start.isInlinedAt(location, frames) -> StepRequest.STEP_OVER
            autoSteps > 0 && start.isFurtherOn(location, frames) -> start.depth
            else -> null
        }
        if (next == null) {
            publishStop(thread)
        } else {
            autoSteps++
            startStep(machine, thread, next)
            machine.resume()
        }
    }

    private fun startStep(machine: VirtualMachine, thread: ThreadReference, depth: Int) {
        deleteStep(machine)
        activeStep = machine.eventRequestManager().createStepRequest(thread, StepRequest.STEP_LINE, depth).apply {
            addCountFilter(1)
            setSuspendPolicy(EventRequest.SUSPEND_ALL)
            enable()
        }
    }

    /** Where the step the user asked for started, to tell a return to the same line from a step to another. */
    private class StepStart(val depth: Int, private val location: Location, private val frames: Int) {
        /** On the start line, past where the step started, in the same call of the same method. */
        fun isFurtherOn(other: Location, otherFrames: Int) = isInStartCall(other, otherFrames) && other.lineNumber() == location.lineNumber() && other.codeIndex() > location.codeIndex()

        /** In the body of a function that Kotlin inlined at the start line. */
        fun isInlinedAt(other: Location, otherFrames: Int) = isInStartCall(other, otherFrames) && other.inlineCallLine() == location.lineNumber()

        private fun isInStartCall(other: Location, otherFrames: Int) = otherFrames == frames && other.method() == location.method()
    }

    private fun deleteStep(machine: VirtualMachine) {
        val request = activeStep ?: return
        activeStep = null
        try {
            machine.eventRequestManager().deleteEventRequest(request)
        } catch (error: InvalidRequestStateException) {
            log.debug("The step request was gone already.", error)
        }
    }

    private fun publishStop(thread: ThreadReference) {
        store.clear()
        pausedThread = thread
        val frames = try {
            stack.frames(thread)
        } catch (error: Exception) {
            log.warn("Could not read the stack of the stopped thread.", error)
            emptyList()
        }
        val shown = frames.takeIf { it.isNotEmpty() }?.let { stack.variables(thread.frame(0)) } ?: FrameVariables(emptyList(), hasInfo = true)
        mutableState.value = DebugState.Paused(
            threadName = thread.name(),
            frames = frames,
            selected = 0,
            variables = shown.variables,
            hasVariableInfo = shown.hasInfo,
            stop = ++stops,
        )
    }

    private fun leavePause() {
        pausedThread = null
        store.clear()
        mutableState.value = DebugState.Running
    }

    private fun updateBreakpoints() {
        registry?.update(requested)
        publishStatuses()
    }

    private fun publishStatuses() {
        mutableStatus.value = registry?.statuses ?: requested.associateWith { BreakpointStatus.UNVERIFIED }
    }

    /** Ends the session; a second call changes nothing. [reason] is shown when the session ended on its own. */
    private fun end(reason: String?) {
        lock.withLock {
            if (mutableState.value is DebugState.Ended) return
            pausedThread = null
            activeStep = null
            store.clear()
            mutableState.value = DebugState.Ended(reason)
        }
        scope.cancel()
        executor.shutdown()
    }

    private fun command(block: () -> Unit) {
        try {
            executor.execute { lock.withLock { guarded(block) } }
        } catch (error: RejectedExecutionException) {
            log.debug("Ignored a command: the session is closed.", error)
        }
    }

    /** Runs [block] with the lock held, and treats a program that has gone away as the end of the session. */
    private fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (error: VMDisconnectedException) {
            log.debug("The program ended during a debugger command.", error)
            end(null)
        } catch (error: Exception) {
            log.warn("A debugger command failed.", error)
        }
    }

    private fun pause(millis: Long): Boolean = try {
        Thread.sleep(millis)
        true
    } catch (_: InterruptedException) {
        false
    }

    private fun daemonThreads(name: String) = ThreadFactory { runnable -> Thread(runnable, name).apply { isDaemon = true } }

    private companion object {
        const val SOCKET_ATTACH = "com.sun.jdi.SocketAttach"
        const val LOOPBACK = "127.0.0.1"
        const val RETRY_MILLIS = 250L
        const val ATTACH_TIMEOUT_MILLIS = 5_000
        const val MAX_AUTO_STEPS = 1_000
    }
}
