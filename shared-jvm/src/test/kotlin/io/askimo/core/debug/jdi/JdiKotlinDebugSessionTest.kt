/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.debug.DebugPort
import io.askimo.core.debug.DebugSession
import io.askimo.core.debug.DebugState
import io.askimo.core.debug.DebugVariable
import io.askimo.core.debug.jdi.JdiTestWorkspace.Companion.lineOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

/** Debugs [KotlinDebuggee], compiled by the Kotlin compiler with this module's tests, in a JVM of its own. */
class JdiKotlinDebugSessionTest {
    @TempDir
    lateinit var tmp: Path

    private val breakpoints = MutableStateFlow<List<Breakpoint>>(emptyList())
    private val sessions = ArrayList<DebugSession>()
    private val launched = ArrayList<Debuggee>()
    private val lastStop = HashMap<DebugSession, Long>()

    @AfterEach
    fun tearDown() {
        sessions.forEach(DebugSession::close)
        launched.forEach(Debuggee::destroy)
    }

    /** A copy of the program's source in a workspace, at [relative] under it. */
    private fun workspaceSource(relative: String = "src/$SOURCE_PATH"): Path {
        val file = tmp.resolve("workspace").resolve(relative)
        Files.createDirectories(file.parent)
        return Files.copy(Path.of("src/test/kotlin").resolve(SOURCE_PATH), file)
    }

    private fun launch(source: Path, vararg markers: String): Pair<Debuggee, DebugSession> {
        breakpoints.value = markers.map { Breakpoint(source, lineOf(source, it)) }
        val port = DebugPort.free()
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val agent = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$port"
        val process = ProcessBuilder(java, agent, "-cp", System.getProperty("java.class.path"), MAIN_CLASS).redirectErrorStream(true).start()
        val debuggee = Debuggee(process, port).also { launched += it }
        val session = JdiDebugAdapter().attach(port, JdiSourceResolver(tmp.resolve("workspace")), breakpoints).also { sessions += it }
        return debuggee to session
    }

    private fun awaitStop(session: DebugSession): DebugState.Paused = runBlocking {
        withTimeout(60.seconds) {
            val after = lastStop[session] ?: 0L
            val state = session.state.first { (it is DebugState.Paused && it.stop > after) || it is DebugState.Ended }
            assertIs<DebugState.Paused>(state, "The program ended without stopping.").also { lastStop[session] = it.stop }
        }
    }

    private fun awaitEnd(session: DebugSession): DebugState.Ended = runBlocking {
        withTimeout(60.seconds) {
            val seen = lastStop[session] ?: 0L
            val state = session.state.first { (it is DebugState.Paused && it.stop > seen) || it is DebugState.Ended }
            assertIs<DebugState.Ended>(state, "The program stopped where no breakpoint was set: $state")
        }
    }

    private fun DebugState.Paused.variable(name: String): DebugVariable = variables.firstOrNull { it.name == name } ?: fail("No variable $name in ${variables.map { it.name }}")

    private fun DebugState.Paused.line() = frames.first().line

    @Test
    fun `stops in an inlined lambda with its file, line and the user's variables only`() {
        val source = workspaceSource()
        val (debuggee, session) = launch(source, "lambda")
        val stop = awaitStop(session)
        assertEquals("main", stop.frames.first().method)
        assertEquals(MAIN_CLASS, stop.frames.first().className)
        assertEquals(source, stop.frames.first().file)
        assertEquals(lineOf(source, "lambda"), stop.line())
        assertEquals(listOf("names", "lengths", "total", "label", "name"), stop.variables.map { it.name })
        assertEquals("\"a\"", stop.variable("name").value)
        assertEquals("6", stop.variable("total").value)
        assertEquals(mapOf(Breakpoint(source, lineOf(source, "lambda")) to BreakpointStatus.VERIFIED), session.breakpointStatus.value)

        session.resume()
        assertEquals("\"bb\"", awaitStop(session).variable("name").value)
        breakpoints.value = emptyList()
        session.resume()
        assertNull(awaitEnd(session).reason)
        assertEquals(0, debuggee.awaitExit())
        assertTrue("total=6 twice=144" in debuggee.output, debuggee.output)
    }

    @Test
    fun `a breakpoint in an inline function stops where it was inlined, with the function's variables`() {
        val source = workspaceSource()
        val (_, session) = launch(source, "inlineBody")
        val stop = awaitStop(session)
        assertEquals("main", stop.frames.first().method)
        assertEquals(source, stop.frames.first().file)
        assertEquals(lineOf(source, "inlineBody"), stop.line())
        assertEquals("6", stop.variable("value").value)
        assertTrue(stop.variables.none { '$' in it.name }, stop.variables.map { it.name }.toString())
    }

    @Test
    fun `step over walks over the inlined library code of a line`() {
        val source = workspaceSource()
        val (_, session) = launch(source, "map")
        awaitStop(session)
        session.stepOver()
        assertEquals(lineOf(source, "sum"), awaitStop(session).line())
        session.stepOver()
        assertEquals(lineOf(source, "let"), awaitStop(session).line())
    }

    @Test
    fun `step into a library call without source lands on the next line`() {
        val source = workspaceSource()
        val (_, session) = launch(source, "sum")
        awaitStop(session)
        session.stepInto()
        val next = awaitStop(session)
        assertEquals("main", next.frames.first().method)
        assertEquals(lineOf(source, "let"), next.line())
    }

    @Test
    fun `step over a call of an inline function of the workspace goes to the next line`() {
        val source = workspaceSource()
        val (_, session) = launch(source, "doubled")
        awaitStop(session)
        session.stepOver()
        val next = awaitStop(session)
        assertEquals(lineOf(source, "print"), next.line())
        assertEquals("12", next.variable("twice").value)
    }

    @Test
    fun `step into a call of an inline function of the workspace goes into its body`() {
        val source = workspaceSource()
        val (_, session) = launch(source, "doubled")
        awaitStop(session)
        session.stepInto()
        val inside = awaitStop(session)
        assertEquals("main", inside.frames.first().method)
        assertEquals(lineOf(source, "inlineBody"), inside.line())

        session.stepOver()
        assertEquals(lineOf(source, "inlineBody") + 1, awaitStop(session).line())
    }

    @Test
    fun `step over inside an inlined lambda stops at its next run`() {
        val source = workspaceSource()
        val (_, session) = launch(source, "lambda")
        awaitStop(session)
        breakpoints.value = emptyList()
        val lambda = lineOf(source, "lambda")
        val seen = ArrayList<Int>()
        var stop: DebugState.Paused
        do {
            session.stepOver()
            stop = awaitStop(session)
            seen += stop.line()
        } while (stop.line() != lambda && seen.size < 3)
        // The lambda's lines and its closing brace, never the line after the loop.
        assertTrue(seen.all { it in lambda - 1..lambda + 1 }, "Stopped at $seen")
        assertEquals(source, stop.frames.first().file)
        assertEquals("\"bb\"", stop.variable("name").value)
    }

    @Test
    fun `finds a file whose folders don't follow its package`() {
        val source = workspaceSource("KotlinDebuggee.kt")
        val (_, session) = launch(source, "lambda")
        val stop = awaitStop(session)
        assertEquals(source, stop.frames.first().file)
        assertEquals(lineOf(source, "lambda"), stop.line())
    }

    private companion object {
        const val MAIN_CLASS = "io.askimo.core.debug.jdi.KotlinDebuggeeKt"
        const val SOURCE_PATH = "io/askimo/core/debug/jdi/KotlinDebuggee.kt"
    }
}
