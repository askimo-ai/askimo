/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import io.askimo.core.db.DatabaseManager
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.ui.agent.debug.model.BREAKPOINT_MAX_COUNT
import io.askimo.ui.agent.debug.model.BreakpointEntry
import io.askimo.ui.agent.debug.model.WorkspaceBreakpoints
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class BreakpointStoreTest {

    @Test
    fun `the saved form is relative to the workspace and round trips, with the lines that are off`(@TempDir tempDir: Path) {
        val context = WorkspaceStateContext("workspace", tempDir.toFile())
        val state = WorkspaceBreakpoints(
            files = mapOf("src/main/java/App.java" to setOf(3, 12), "Other.java" to setOf(1)),
            disabled = mapOf("src/main/java/App.java" to setOf(12)),
        )

        val json = BreakpointSection.encode(state)

        assertTrue(tempDir.toString() !in json, json)
        assertEquals(2, BreakpointSection.version)
        assertTrue(""""lines":[3,12],"disabled":[12]""" in json, json)
        assertTrue(""""path":"Other.java","lines":[1]}""" in json, json)
        assertEquals(state, BreakpointSection.decode(json, 2, context))
    }

    @Test
    fun `decode reads the first form, and keeps only the lines off that are breakpoints`(@TempDir tempDir: Path) {
        val context = WorkspaceStateContext("workspace", tempDir.toFile())

        assertEquals(
            WorkspaceBreakpoints(mapOf("A.java" to setOf(2, 5))),
            BreakpointSection.decode("""{"files": [{"path": "A.java", "lines": [5, 2]}]}""", 1, context),
        )
        assertEquals(
            WorkspaceBreakpoints(mapOf("A.java" to setOf(2, 5)), mapOf("A.java" to setOf(5))),
            BreakpointSection.decode("""{"files": [{"path": "A.java", "lines": [5, 2], "disabled": [5, 9, "2", 0]}]}""", 2, context),
        )
        assertEquals(
            WorkspaceBreakpoints(mapOf("A.java" to setOf(2))),
            BreakpointSection.decode("""{"files": [{"path": "A.java", "lines": [2], "disabled": [7]}]}""", 2, context),
        )
    }

    @Test
    fun `decode drops a path that leaves the workspace and repairs lines`(@TempDir tempDir: Path) {
        val restored = BreakpointSection.decode(
            """
                {"files": [
                  {"path": "ok/A.java", "lines": [5, 2, 5, 0, -3, "x", 7.5]},
                  {"path": "../outside/B.java", "lines": [1]},
                  {"path": "/abs/C.java", "lines": [1]},
                  {"path": "a/./D.java", "lines": [1]},
                  {"path": "back\\slash.java", "lines": [1]},
                  {"path": "ok/A.java", "lines": [99]},
                  {"path": "empty/E.java", "lines": []},
                  {"lines": [4]}
                ]}
            """.trimIndent(),
            1,
            WorkspaceStateContext("workspace", tempDir.toFile()),
        )

        assertEquals(WorkspaceBreakpoints(mapOf("ok/A.java" to setOf(2, 5))), restored)
    }

    @Test
    fun `decode keeps no more than the limit`(@TempDir tempDir: Path) {
        val lines = (1..BREAKPOINT_MAX_COUNT + 50).joinToString(",")
        val restored = BreakpointSection.decode(
            """{"files": [{"path": "A.java", "lines": [$lines], "disabled": [1, ${BREAKPOINT_MAX_COUNT + 1}]}]}""",
            2,
            WorkspaceStateContext("w", tempDir.toFile()),
        )

        assertEquals(BREAKPOINT_MAX_COUNT, restored.count)
        assertEquals(mapOf("A.java" to setOf(1)), restored.disabled)
    }

    @Test
    fun `a breakpoint turned off stays listed but is not given to a debug session, and stays off when saved`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@BreakpointStoreTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = Files.createDirectories(tempDir.resolve("a")).toFile().canonicalFile
            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
            val repository = databaseManager.getAgentWorkspaceStateRepository()
            val workspaceStore = WorkspaceStateStore(repository)
            val store = BreakpointStore(workspaceStore, MutableStateFlow(workspace), scope)
            withTimeout(5_000) { store.isReady.first { it } }
            val app = root.resolve("App.java")
            val lib = root.resolve("lib/Lib.java")
            for (line in listOf(2, 6)) store.toggle(app, line)
            store.toggle(lib, 3)
            fun at(file: File, line: Int) = Breakpoint(file.toPath(), line)
            fun on() = store.entries.value.filter { it.isEnabled }.map { it.breakpoint }
            fun off() = store.entries.value.filterNot { it.isEnabled }.map { it.breakpoint }

            store.setEnabled(listOf(at(app, 6), at(lib, 3), at(app, 99), at(tempDir.resolve("x/Out.java").toFile(), 1)), isEnabled = false)
            assertEquals(listOf(at(app, 2)), store.breakpoints.value)
            assertEquals(listOf(at(app, 6), at(lib, 3)), off())

            val text = (1..8).joinToString("\n") { "line$it" }
            store.onTextChanged(app, text, "x\n$text")
            assertEquals(listOf(at(app, 3)), store.breakpoints.value)
            assertEquals(listOf(at(app, 7), at(lib, 3)), off())

            BreakpointGutterState(store, lib).setEnabled(3, isEnabled = true)
            assertEquals(listOf(at(app, 3), at(lib, 3)), store.breakpoints.value)
            assertEquals(BreakpointToggle.REMOVED, store.toggle(app, 7))
            assertEquals(BreakpointToggle.ADDED, store.toggle(app, 7))
            assertEquals(listOf(at(app, 3), at(app, 7), at(lib, 3)), on())

            store.setEnabled(listOf(at(app, 7)), isEnabled = false)
            store.remove(listOf(at(app, 3)))
            assertEquals(listOf(at(lib, 3)), store.breakpoints.value)
            workspaceStore.flush()
            val reloaded = BreakpointStore(WorkspaceStateStore(repository), MutableStateFlow(workspace), scope)
            withTimeout(5_000) { reloaded.isReady.first { it } }
            assertEquals(store.entries.value, reloaded.entries.value)

            store.removeAll()
            assertEquals(emptyList<BreakpointEntry>(), store.entries.value)
            assertEquals(emptyList<Breakpoint>(), store.breakpoints.value)
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }

    @Test
    fun `toggles, shifts and persists the breakpoints of the active workspace`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@BreakpointStoreTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = Files.createDirectories(tempDir.resolve("a")).toFile().canonicalFile
            val other = Files.createDirectories(tempDir.resolve("b")).toFile().canonicalFile
            val workspaces = databaseManager.getWorkspaceRepository()
            val workspaceA = workspaces.upsertByPath(root)
            val workspaceB = workspaces.upsertByPath(other)
            val repository = databaseManager.getAgentWorkspaceStateRepository()
            val workspaceStore = WorkspaceStateStore(repository)
            val active = MutableStateFlow(workspaceA)
            val store = BreakpointStore(workspaceStore, active, scope)
            withTimeout(5_000) { store.isReady.first { it } }
            val app = root.resolve("src/App.java")

            assertEquals(BreakpointToggle.ADDED, store.toggle(app, 10))
            assertEquals(BreakpointToggle.ADDED, store.toggle(app, 4))
            assertEquals(listOf(Breakpoint(app.toPath(), 4), Breakpoint(app.toPath(), 10)), store.breakpoints.value)

            val text = (1..12).joinToString("\n") { "line$it" }
            store.onTextChanged(app, text, "x\n$text")
            assertEquals(listOf(5, 11), store.breakpoints.value.map { it.line })
            store.onTextChanged(root.resolve("src/Other.java"), text, "x\n$text")
            assertEquals(listOf(5, 11), store.breakpoints.value.map { it.line })

            assertEquals(BreakpointToggle.REMOVED, store.toggle(app, 5))
            assertEquals(BreakpointToggle.UNAVAILABLE, store.toggle(other.resolve("Elsewhere.java"), 1))
            assertEquals(BreakpointToggle.UNAVAILABLE, store.toggle(root, 1))
            assertEquals(BreakpointToggle.UNAVAILABLE, store.toggle(app, 0))
            workspaceStore.flush()

            val reloaded = BreakpointStore(WorkspaceStateStore(repository), MutableStateFlow(workspaceA), scope)
            withTimeout(5_000) { reloaded.isReady.first { it } }
            assertEquals(listOf(Breakpoint(app.toPath(), 11)), reloaded.breakpoints.value)

            active.value = workspaceB
            withTimeout(5_000) { store.breakpoints.first { it.isEmpty() } }
            withTimeout(5_000) { store.isReady.first { it } }
            assertEquals(BreakpointToggle.ADDED, store.toggle(other.resolve("B.java"), 2))
            active.value = workspaceA
            assertEquals(listOf(Breakpoint(app.toPath(), 11)), withTimeout(5_000) { store.breakpoints.first { it.firstOrNull()?.path == app.toPath() } })
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }

    @Test
    fun `refuses a breakpoint past the limit, and says what a session reported`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@BreakpointStoreTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = Files.createDirectories(tempDir.resolve("a")).toFile().canonicalFile
            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
            val store = BreakpointStore(WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()), MutableStateFlow(workspace), scope)
            withTimeout(5_000) { store.isReady.first { it } }
            val file = root.resolve("A.java")

            for (line in 1..BREAKPOINT_MAX_COUNT) assertEquals(BreakpointToggle.ADDED, store.toggle(file, line))
            assertEquals(BreakpointToggle.LIMIT_REACHED, store.toggle(file, BREAKPOINT_MAX_COUNT + 1))
            assertEquals(BreakpointToggle.REMOVED, store.toggle(file, 1))
            assertEquals(BreakpointToggle.ADDED, store.toggle(file, BREAKPOINT_MAX_COUNT + 1))

            val breakpoint = Breakpoint(file.toPath(), 2)
            store.reportStatuses(mapOf(breakpoint to BreakpointStatus.UNVERIFIED))
            assertEquals(mapOf(breakpoint to BreakpointStatus.UNVERIFIED), store.statuses.value)
            store.clearStatuses()
            assertEquals(emptyMap<Breakpoint, BreakpointStatus>(), store.statuses.value)
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }

    @Test
    fun `the gutter reports a click that hit the limit, and clears it`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@BreakpointStoreTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = Files.createDirectories(tempDir.resolve("a")).toFile().canonicalFile
            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
            val store = BreakpointStore(WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()), MutableStateFlow(workspace), scope)
            withTimeout(5_000) { store.isReady.first { it } }
            val file = root.resolve("A.java")
            val gutter = BreakpointGutterState(store, file)

            for (line in 1..BREAKPOINT_MAX_COUNT) gutter.toggle(line)
            assertEquals(null, gutter.notice)
            gutter.toggle(BREAKPOINT_MAX_COUNT + 1)
            assertEquals(BreakpointNotice.LIMIT_REACHED, gutter.notice)
            gutter.toggle(1)
            assertEquals(null, gutter.notice)
            assertEquals(BREAKPOINT_MAX_COUNT - 1, store.breakpoints.value.size)
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }
}
