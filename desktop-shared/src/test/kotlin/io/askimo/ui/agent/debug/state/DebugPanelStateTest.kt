/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import io.askimo.core.db.DatabaseManager
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.debug.DebugFrame
import io.askimo.core.debug.DebugSourceResolver
import io.askimo.core.debug.DebugState
import io.askimo.core.language.CodeLanguage
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class DebugPanelStateTest {

    @Test
    fun `a stop shows its line, each stop and frame is a new point, and running or ending clears it`(@TempDir tempDir: Path) = harness(tempDir) {
        val file = root.resolve("src/App.java").toPath()
        panel.attach("debug-a", 5005, CodeLanguage.JAVA, root)
        val session = adapter.sessions.single()
        assertEquals(listOf(5005), adapter.ports.toList())
        assertEquals(DebugState.Connecting, requireNotNull(panel.run("debug-a")).state.value)
        assertNull(panel.executionPoint.value)

        session.show(paused(file, 7, stop = 1))
        val first = awaitPoint { it.line == 7 }
        assertEquals("debug-a", first.sessionId)
        assertEquals(file, first.file)

        session.show(paused(file, 7, stop = 2))
        val second = awaitPoint { it.revision != first.revision }
        assertEquals(7, second.line)

        session.show(paused(file, 9, stop = 2, selected = 1, frames = listOf(DebugFrame("main", "demo.App", file, 7), DebugFrame("run", "demo.App", file, 9))))
        val third = awaitPoint { it.line == 9 }
        assertNotEquals(second.revision, third.revision)

        session.show(DebugState.Running)
        await { panel.executionPoint.value == null }

        session.show(paused(file, 3, stop = 3))
        awaitPoint { it.line == 3 }
        session.show(DebugState.Ended("done"))
        await { panel.executionPoint.value == null }
    }

    @Test
    fun `a frame without a source file or line numbers shows no point`(@TempDir tempDir: Path) = harness(tempDir) {
        val file = root.resolve("App.java").toPath()
        panel.attach("debug-a", 5005, CodeLanguage.JAVA, root)
        val session = adapter.sessions.single()

        session.show(paused(file, 4, stop = 1))
        awaitPoint { it.line == 4 }
        session.show(paused(null, 12, stop = 2))
        await { panel.executionPoint.value == null }
        session.show(paused(file, -1, stop = 3))
        delay(100)

        assertNull(panel.executionPoint.value)
    }

    @Test
    fun `breakpoint statuses of the latest run reach the store and go when it closes`(@TempDir tempDir: Path) = harness(tempDir) {
        val breakpoint = Breakpoint(root.resolve("App.java").toPath(), 5)
        panel.attach("debug-a", 5005, CodeLanguage.JAVA, root)
        val first = adapter.sessions.single()
        panel.attach("debug-b", 5006, CodeLanguage.JAVA, root)
        val second = adapter.sessions.last()

        first.report(mapOf(breakpoint to BreakpointStatus.VERIFIED))
        delay(100)
        assertTrue(store.statuses.value.isEmpty())

        second.report(mapOf(breakpoint to BreakpointStatus.UNVERIFIED))
        await { store.statuses.value == mapOf(breakpoint to BreakpointStatus.UNVERIFIED) }

        panel.close("debug-b")
        await { store.statuses.value.isEmpty() }
        assertTrue(second.isClosed)
        assertFalse(first.isClosed)
    }

    @Test
    fun `a process that ends before the debugger connects says so, and a run that connected does not`(@TempDir tempDir: Path) = harness(tempDir) {
        val file = root.resolve("App.java").toPath()
        panel.attach("debug-early", 5005, CodeLanguage.JAVA, root)
        panel.attach("debug-late", 5006, CodeLanguage.JAVA, root)
        adapter.sessions[1].show(paused(file, 2))
        await { panel.executionPoint.value != null }

        panel.processEnded("debug-early")
        panel.processEnded("debug-late")
        panel.processEnded("unknown")

        val early = requireNotNull(panel.run("debug-early"))
        val late = requireNotNull(panel.run("debug-late"))
        assertTrue(early.hasExitedEarly)
        assertFalse(late.hasExitedEarly)
        assertEquals(DebugState.Ended(null), early.state.value)
        assertEquals(DebugState.Ended(null), late.state.value)
        assertTrue(adapter.sessions.all { it.isClosed })
        await { panel.executionPoint.value == null }
    }

    @Test
    fun `attaching again to a tab closes its previous run, and closing forgets the run`(@TempDir tempDir: Path) = harness(tempDir) {
        panel.attach("debug-a", 5005, CodeLanguage.JAVA, root)
        val previous = requireNotNull(panel.run("debug-a"))
        panel.attach("debug-a", 5007, CodeLanguage.JAVA, root)

        assertTrue(adapter.sessions[0].isClosed)
        assertFalse(adapter.sessions[1].isClosed)
        assertNotEquals(previous, panel.run("debug-a"))
        assertEquals(listOf(5005, 5007), adapter.ports.toList())

        panel.close("debug-a")
        assertNull(panel.run("debug-a"))
        assertTrue(adapter.sessions[1].isClosed)
        panel.close("debug-a")
    }

    @Test
    fun `a language with no debugger attaches nothing and closeAll closes every run`(@TempDir tempDir: Path) = harness(tempDir) {
        panel.attach("debug-none", 5005, CodeLanguage.PYTHON, root)
        assertNull(panel.run("debug-none"))

        panel.attach("debug-a", 5006, CodeLanguage.JAVA, root)
        panel.attach("debug-b", 5007, CodeLanguage.JAVA, root)
        panel.closeAll()

        assertNull(panel.run("debug-a"))
        assertNull(panel.run("debug-b"))
        assertTrue(adapter.sessions.all { it.isClosed })
    }

    @Test
    fun `the run passes the commands to its session`(@TempDir tempDir: Path) = harness(tempDir) {
        panel.attach("debug-a", 5005, CodeLanguage.JAVA, root)
        val run = requireNotNull(panel.run("debug-a"))

        run.resume()
        run.stepOver()
        run.stepInto()
        run.stepOut()
        run.selectFrame(2)

        assertEquals(listOf("resume", "stepOver", "stepInto", "stepOut", "selectFrame:2"), adapter.sessions.single().commands.toList())
    }

    private class Harness(
        val root: File,
        val store: BreakpointStore,
        val adapter: FakeDebugAdapter,
        val panel: DebugPanelState,
    ) {
        suspend fun await(condition: () -> Boolean) {
            withTimeout(10_000) {
                while (!condition()) delay(10)
            }
        }

        suspend fun awaitPoint(matches: (ExecutionPoint) -> Boolean): ExecutionPoint {
            await { panel.executionPoint.value?.let(matches) == true }
            return requireNotNull(panel.executionPoint.value)
        }
    }

    private fun harness(tempDir: Path, block: suspend Harness.() -> Unit) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@DebugPanelStateTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = Files.createDirectories(tempDir.resolve("workspace")).toFile().canonicalFile
            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
            val store = BreakpointStore(WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()), MutableStateFlow(workspace), scope)
            withTimeout(5_000) { store.isReady.first { it } }
            val adapter = FakeDebugAdapter()
            val panel = DebugPanelState(
                breakpointStore = store,
                scope = scope,
                adapterFor = { language -> adapter.takeIf { language == CodeLanguage.JAVA } },
                sourcesFor = { DebugSourceResolver { null } },
            )
            Harness(root, store, adapter, panel).block()
            panel.closeAll()
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }
}
