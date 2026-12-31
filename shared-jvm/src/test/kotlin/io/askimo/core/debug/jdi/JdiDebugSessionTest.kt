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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Drives a real JVM that waits for a debugger, so what it checks is what a user's program would do. */
class JdiDebugSessionTest {
    @TempDir
    lateinit var tmp: Path

    private lateinit var workspace: JdiTestWorkspace
    private lateinit var main: Path
    private val breakpoints = MutableStateFlow<List<Breakpoint>>(emptyList())
    private val sessions = ArrayList<DebugSession>()

    @BeforeEach
    fun setUp() {
        workspace = JdiTestWorkspace(tmp)
        main = workspace.source("com/acme/Main.java", MAIN)
        workspace.librarySource("com/lib/Helper.java", HELPER)
    }

    @AfterEach
    fun tearDown() {
        sessions.forEach(DebugSession::close)
        workspace.cleanUp()
    }

    private fun line(marker: String) = lineOf(main, marker)

    private fun breakAt(vararg markers: String) {
        breakpoints.value = markers.map { Breakpoint(main, line(it)) }
    }

    private fun attach(port: Int, resolverRoot: Path = workspace.sources): DebugSession = JdiDebugAdapter()
        .attach(port, JdiSourceResolver(resolverRoot), breakpoints)
        .also { sessions += it }

    private fun launchMain(): Pair<Debuggee, DebugSession> {
        workspace.compile()
        val debuggee = workspace.launch("com.acme.Main")
        return debuggee to attach(debuggee.port)
    }

    /** The newest stop of each session that [awaitStop] has returned, so [awaitEnd] doesn't take an old one for a new one. */
    private val lastStop = HashMap<DebugSession, Long>()

    /** The next stop after [after], failing if the program ends first. */
    private fun awaitStop(session: DebugSession, after: Long = 0): DebugState.Paused = runBlocking {
        withTimeout(60.seconds) {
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

    @Test
    fun `stops at a breakpoint with its file, line and local variables, then runs on`() {
        breakAt("call")
        val (debuggee, session) = launchMain()
        val stop = awaitStop(session)
        assertEquals("main", stop.threadName)
        assertEquals("com.acme.Main", stop.frames.first().className)
        assertEquals(main, stop.frames.first().file)
        assertEquals(line("call"), stop.frames.first().line)
        assertEquals(listOf("args", "base", "label", "nested"), stop.variables.map { it.name })
        assertEquals("20", stop.variable("base").value)
        assertEquals("int", stop.variable("base").type)
        assertEquals("\"answer\"", stop.variable("label").value)
        assertTrue(stop.variable("nested").value.startsWith("Main\$Nested (id="))
        assertTrue(stop.hasVariableInfo)

        session.resume()
        assertNull(awaitEnd(session).reason)
        assertEquals(0, debuggee.awaitExit())
        assertTrue("answer=42" in debuggee.output, debuggee.output)
    }

    @Test
    fun `steps over, into and out`() {
        breakAt("call")
        val (_, session) = launchMain()
        val atCall = awaitStop(session)

        session.stepInto()
        val inside = awaitStop(session, atCall.stop)
        assertEquals(listOf("twice", "main"), inside.frames.map { it.method })
        assertEquals("com.acme.Main\$Nested", inside.frames.first().className)
        assertEquals(line("doubled"), inside.frames.first().line)
        assertEquals("20", inside.variable("x").value)
        assertTrue(inside.variable("this").hasChildren)

        session.stepOver()
        val atReturn = awaitStop(session, inside.stop)
        assertEquals(line("return"), atReturn.frames.first().line)
        assertEquals("40", atReturn.variable("doubled").value)

        session.stepOut()
        val back = awaitStop(session, atReturn.stop)
        assertEquals("main", back.frames.first().method)
        assertEquals(line("call"), back.frames.first().line)

        session.stepOver()
        assertEquals(line("jdk"), awaitStop(session, back.stop).frames.first().line)
    }

    @Test
    fun `step into a call of the platform lands on the next line`() {
        breakAt("jdk")
        val (_, session) = launchMain()
        val atJdk = awaitStop(session)
        session.stepInto()
        val next = awaitStop(session, atJdk.stop)
        assertEquals("main", next.frames.first().method)
        assertEquals(line("afterJdk"), next.frames.first().line)
    }

    @Test
    fun `step into code without source in the workspace steps out of it again`() {
        breakAt("lib")
        val (debuggee, session) = launchMain()
        val atLib = awaitStop(session)
        session.stepInto()
        val back = awaitStop(session, atLib.stop)
        assertEquals("main", back.frames.first().method)
        assertEquals(main, back.frames.first().file)
        // The call is the last code of its line, so stepping out of it lands on the next one.
        assertEquals(line("lib") + 1, back.frames.first().line)

        session.resume()
        awaitEnd(session)
        assertTrue("helped" in debuggee.output, debuggee.output)
    }

    @Test
    fun `step into a line that calls the platform and then the workspace ends in the workspace call`() {
        workspace.source(
            "com/acme/Nested.java",
            """
            package com.acme;

            public class Nested {
                public static void main(String[] args) {
                    int size = compute(String.valueOf(12).length()); // @outer
                    System.out.println(size);
                }

                static int compute(int length) {
                    return length * 2; // @compute
                }
            }
            """.trimIndent(),
        )
        val nested = workspace.sources.resolve("com/acme/Nested.java")
        workspace.compile()
        breakpoints.value = listOf(Breakpoint(nested, lineOf(nested, "outer")))
        val session = attach(workspace.launch("com.acme.Nested").port)
        val atOuter = awaitStop(session)

        session.stepInto()
        val inside = awaitStop(session, atOuter.stop)
        assertEquals("compute", inside.frames.first().method)
        assertEquals(lineOf(nested, "compute"), inside.frames.first().line)
        assertEquals("2", inside.variable("length").value)
    }

    @Test
    fun `frames of the platform have no file, and the workspace's do`() {
        workspace.source(
            "com/acme/Callback.java",
            """
            package com.acme;

            import java.util.List;

            public class Callback {
                public static void main(String[] args) {
                    List.of(1).forEach(item -> compute(item));
                }

                static int compute(int item) {
                    return item + 1; // @compute
                }
            }
            """.trimIndent(),
        )
        val callback = workspace.sources.resolve("com/acme/Callback.java")
        workspace.compile()
        breakpoints.value = listOf(Breakpoint(callback, lineOf(callback, "compute")))
        val session = attach(workspace.launch("com.acme.Callback").port)
        val frames = awaitStop(session).frames
        assertEquals("compute", frames.first().method)
        assertNotNull(frames.first().file)
        assertTrue(frames.any { it.className.startsWith("java.") && it.file == null }, frames.toString())
        assertEquals(callback, frames.last().file)
    }

    @Test
    fun `ends with the program when no breakpoint is set`() {
        val (debuggee, session) = launchMain()
        assertNull(awaitEnd(session).reason)
        assertEquals(0, debuggee.awaitExit())
    }

    @Test
    fun `a line with no code stays unverified and doesn't stop at the next statement`() {
        breakAt("comment")
        val (debuggee, session) = launchMain()
        awaitEnd(session)
        assertEquals(mapOf(Breakpoint(main, line("comment")) to BreakpointStatus.UNVERIFIED), session.breakpointStatus.value)
        assertEquals(0, debuggee.awaitExit())
    }

    @Test
    fun `two breakpoints at one place stop once`() {
        val elsewhere = Path.of("/elsewhere/com/acme/Main.java")
        breakpoints.value = listOf(Breakpoint(main, line("call")), Breakpoint(elsewhere, line("call")))
        val (_, session) = launchMain()
        val stop = awaitStop(session)
        assertEquals(line("call"), stop.frames.first().line)
        session.resume()
        awaitEnd(session)
    }

    @Test
    fun `catches nested and anonymous classes without stopping in the outer class`() {
        breakAt("doubled", "inside")
        val (_, session) = launchMain()
        val first = awaitStop(session)
        assertEquals("com.acme.Main\$Nested", first.frames.first().className)
        assertEquals(line("doubled"), first.frames.first().line)

        session.resume()
        val second = awaitStop(session, first.stop)
        assertEquals("com.acme.Main\$1", second.frames.first().className)
        assertEquals(line("inside"), second.frames.first().line)
        assertEquals("7", second.variable("inside").value)

        session.resume()
        awaitEnd(session)
        assertEquals(
            mapOf(Breakpoint(main, line("doubled")) to BreakpointStatus.VERIFIED, Breakpoint(main, line("inside")) to BreakpointStatus.VERIFIED),
            session.breakpointStatus.value,
        )
    }

    @Test
    fun `waits and retries until the program listens`() {
        workspace.compile()
        breakAt("call")
        val port = DebugPort.free()
        val session = attach(port)
        assertEquals(DebugState.Connecting, session.state.value)
        assertEquals(mapOf(Breakpoint(main, line("call")) to BreakpointStatus.UNVERIFIED), session.breakpointStatus.value)

        runBlocking { delay(1_500.milliseconds) }
        assertEquals(DebugState.Connecting, session.state.value)
        workspace.launch("com.acme.Main", port)
        assertEquals(line("call"), awaitStop(session).frames.first().line)
        assertEquals(mapOf(Breakpoint(main, line("call")) to BreakpointStatus.VERIFIED), session.breakpointStatus.value)
    }

    @Test
    fun `stops on the first line of main even when the debugger reads the program's first events late`() {
        val first = workspace.source("com/acme/First.java", FIRST)
        workspace.compile()
        breakpoints.value = listOf(Breakpoint(first, lineOf(first, "first")))
        val port = DebugPort.free()
        val session = attach(port)
        // Collected on Dispatchers.Unconfined, this runs on the thread that publishes Running and then reads the
        // program's events, and holds it back before it reads them, as a busy machine can.
        CoroutineScope(Dispatchers.Unconfined).launch {
            session.state.first { it == DebugState.Running }
            Thread.sleep(READER_STALL_MILLIS)
        }
        val debuggee = workspace.launch("com.acme.First", port)

        assertEquals(lineOf(first, "first"), awaitStop(session).frames.first().line)
        session.resume()
        assertNull(awaitEnd(session).reason)
        assertEquals(0, debuggee.awaitExit())
        assertTrue("answer=42" in debuggee.output, debuggee.output)
    }

    @Test
    fun `starts the program even when it suspends for its start only after the debugger set its breakpoints`() {
        breakAt("call")
        workspace.compile()
        val debuggee = workspace.launch("com.acme.Main").apply { awaitListening() }
        LateStartRelay(debuggee.port, START_EVENT_DELAY_MILLIS).use { relay ->
            val session = attach(relay.port)
            assertEquals(line("call"), awaitStop(session).frames.first().line)
            session.resume()
            assertNull(awaitEnd(session).reason)
        }
        assertEquals(0, debuggee.awaitExit())
        assertTrue("answer=42" in debuggee.output, debuggee.output)
    }

    @Test
    fun `closing the session lets a stopped program run to its end`() {
        breakAt("call")
        val (debuggee, session) = launchMain()
        awaitStop(session)
        session.close()
        assertEquals(DebugState.Ended(null), session.state.value)
        assertEquals(0, debuggee.awaitExit())
        assertTrue("answer=42" in debuggee.output, debuggee.output)
    }

    @Test
    fun `closing before the program listens ends the session`() {
        val session = attach(DebugPort.free())
        session.close()
        assertEquals(DebugState.Ended(null), session.state.value)
    }

    @Test
    fun `ends when the program is killed while stopped`() {
        breakAt("call")
        val (debuggee, session) = launchMain()
        awaitStop(session)
        debuggee.destroy()
        assertNull(awaitEnd(session).reason)
    }

    @Test
    fun `a breakpoint added while the program runs is hit, and one removed is not`() {
        workspace.source("com/acme/Loop.java", LOOP)
        val loop = workspace.sources.resolve("com/acme/Loop.java")
        workspace.compile()
        val debuggee = workspace.launch("com.acme.Loop")
        val session = attach(debuggee.port)
        runBlocking { withTimeout(60.seconds) { session.state.first { it == DebugState.Running } } }

        val tick = Breakpoint(loop, lineOf(loop, "tick"))
        breakpoints.value = listOf(tick)
        val stop = awaitStop(session)
        assertEquals("tick", stop.frames.first().method)
        assertEquals(BreakpointStatus.VERIFIED, session.breakpointStatus.value[tick])

        breakpoints.value = emptyList()
        session.resume()
        runBlocking { delay(1_000.milliseconds) }
        assertEquals(DebugState.Running, session.state.value)
        assertEquals(emptyMap(), session.breakpointStatus.value)
        debuggee.destroy()
        assertNull(awaitEnd(session).reason)
    }

    @Test
    fun `shows the variables of the frame that was picked`() {
        breakAt("doubled")
        val (_, session) = launchMain()
        val stop = awaitStop(session)
        assertEquals(0, stop.selected)

        session.selectFrame(1)
        val picked = runBlocking { withTimeout(30.seconds) { session.state.first { it is DebugState.Paused && it.selected == 1 } } }
        assertIs<DebugState.Paused>(picked)
        assertEquals(listOf("args", "base", "label", "nested"), picked.variables.map { it.name })
        assertEquals(stop.frames, picked.frames)
        assertEquals(stop.stop, picked.stop)

        session.selectFrame(5)
        session.selectFrame(0)
        val back = runBlocking { withTimeout(30.seconds) { session.state.first { it is DebugState.Paused && it.selected == 0 } } }
        assertIs<DebugState.Paused>(back)
        assertEquals(stop.variables.map { it.name to it.value }, back.variables.map { it.name to it.value })
    }

    @Test
    fun `renders values and expands arrays and objects when asked`() {
        val values = workspace.source("com/acme/Values.java", VALUES)
        workspace.compile()
        breakpoints.value = listOf(Breakpoint(values, lineOf(values, "stop")))
        val session = attach(workspace.launch("com.acme.Values").port)
        val stop = awaitStop(session)

        assertEquals("int[3]", stop.variable("numbers").value)
        assertEquals("int[]", stop.variable("numbers").type)
        assertEquals("\"line\\n\\\"q\\\"\"", stop.variable("text").value)
        assertEquals("7", stop.variable("boxed").value)
        assertEquals("java.lang.Integer", stop.variable("boxed").type)
        assertEquals("null", stop.variable("nothing").value)
        assertEquals("java.lang.Object", stop.variable("nothing").type)
        assertEquals("'z'", stop.variable("letter").value)
        assertEquals("1.5", stop.variable("ratio").value)
        assertEquals("true", stop.variable("flag").value)
        assertEquals("int[0]", stop.variable("empty").value)
        assertTrue(!stop.variable("empty").hasChildren && !stop.variable("boxed").hasChildren && !stop.variable("text").hasChildren)

        runBlocking {
            val numbers = session.expand(stop.variable("numbers"))
            assertEquals(listOf("[0]" to "1", "[1]" to "2", "[2]" to "3"), numbers.map { it.name to it.value })
            val many = session.expand(stop.variable("many"))
            assertEquals(101, many.size)
            assertEquals(DebugVariable("…", "", "900 more", hasChildren = false, id = many.last().id), many.last())

            val point = stop.variable("point")
            assertTrue(point.value.startsWith("Values\$Point (id="), point.value)
            val fields = session.expand(point)
            assertEquals(listOf("x" to "3", "name" to "\"p\"", "next" to "null"), fields.map { it.name to it.value })
            assertEquals("com.acme.Values\$Point", fields.last().type)

            session.resume()
            withTimeout(30.seconds) { session.state.first { it !is DebugState.Paused } }
            assertEquals(emptyList(), session.expand(point))
        }
    }

    @Test
    fun `says when the code has no local variable names, and still stops`() {
        val values = workspace.source("com/acme/Values.java", VALUES)
        workspace.compile(withVariableNames = false)
        breakpoints.value = listOf(Breakpoint(values, lineOf(values, "stop")))
        val session = attach(workspace.launch("com.acme.Values").port)
        val stop = awaitStop(session)
        assertEquals(lineOf(values, "stop"), stop.frames.first().line)
        assertTrue(!stop.hasVariableInfo)
        assertEquals(emptyList(), stop.variables)
    }

    private companion object {
        const val READER_STALL_MILLIS = 1_000L
        const val START_EVENT_DELAY_MILLIS = 1_000L

        val FIRST = """
            package com.acme;

            public class First {
                public static void main(String[] args) {
                    int base = 20; // @first
                    System.out.println("answer=" + (base + 22));
                }
            }
        """.trimIndent()

        val MAIN = """
            package com.acme;

            public class Main {
                static class Nested {
                    int factor = 2;

                    int twice(int x) {
                        int doubled = x * factor; // @doubled
                        return doubled; // @return
                    }
                }

                public static void main(String[] args) {
                    int base = 20;
                    String label = "answer";
                    Nested nested = new Nested();
                    int result = nested.twice(base) + 2; // @call
                    String text = String.valueOf(result); // @jdk
                    int length = text.length(); // @afterJdk
                    // @comment
                    Runnable anonymous = new Runnable() {
                        public void run() {
                            int inside = 7;
                            System.out.println("anonymous " + inside); // @inside
                        }
                    };
                    anonymous.run();
                    com.lib.Helper.help(); // @lib
                    System.out.println(label + "=" + result);
                }
            }
        """.trimIndent()

        val HELPER = """
            package com.lib;

            public class Helper {
                public static void help() {
                    System.out.println("helped");
                }
            }
        """.trimIndent()

        val LOOP = """
            package com.acme;

            public class Loop {
                public static void main(String[] args) throws Exception {
                    for (int i = 0; i < 400; i++) {
                        tick(i);
                        Thread.sleep(50);
                    }
                }

                static void tick(int i) {
                    int square = i * i; // @tick
                }
            }
        """.trimIndent()

        val VALUES = """
            package com.acme;

            public class Values {
                static class Point {
                    int x = 3;
                    String name = "p";
                    Point next;
                }

                public static void main(String[] args) {
                    int[] numbers = {1, 2, 3};
                    int[] empty = {};
                    int[] many = new int[1000];
                    String text = "line\n\"q\"";
                    Integer boxed = 7;
                    Point point = new Point();
                    Object nothing = null;
                    char letter = 'z';
                    double ratio = 1.5;
                    boolean flag = true;
                    int stop = 0; // @stop
                }
            }
        """.trimIndent()
    }
}
