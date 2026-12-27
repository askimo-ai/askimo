/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.quickrun.model.EnvVar
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.model.QuickRunState
import io.askimo.ui.agent.quickrun.model.sortedByLastRun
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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class QuickRunStoreTest {

    @Test
    fun `quick run state round trips with environment and shell setting`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val state = QuickRunState(
            listOf(
                QuickRun(
                    id = "run-id",
                    name = "Run app",
                    command = "./gradlew :desktop:run",
                    workingDirectory = "frontend",
                    useShellEnvironment = false,
                    env = listOf(EnvVar("JAVA_HOME", "/opt/jdk")),
                ),
            ),
        )

        assertEquals(state, QuickRunSection.decode(QuickRunSection.encode(state), 1, WorkspaceStateContext("workspace", root)))
    }

    @Test
    fun `decode repairs malformed quick runs and defaults missing fields`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val restored = QuickRunSection.decode(
            """
                {
                  "items": [
                    {"id": "one", "name": "  Build  ", "command": "  make test  ",
                     "env": [
                       {"name": "JAVA_HOME", "value": "/jdk"},
                       {"name": "java_home", "value": "/duplicate"},
                       {"name": "BAD-NAME", "value": "ignored"},
                       {"name": "EMPTY_VALUE"}
                     ]},
                    {"id": "one", "name": "Duplicate id", "command": "echo duplicate"},
                    {"id": "three", "name": "build", "command": "echo duplicate name"},
                    {"id": "four", "name": " ", "command": "echo invalid"},
                    {"id": "five", "name": "No command", "command": " "}
                  ]
                }
            """.trimIndent(),
            QuickRunSection.version,
            WorkspaceStateContext("workspace", root),
        )

        assertEquals(
            QuickRunState(
                listOf(
                    QuickRun(
                        id = "one",
                        name = "Build",
                        command = "make test",
                        workingDirectory = "",
                        useShellEnvironment = true,
                        env = listOf(EnvVar("JAVA_HOME", "/jdk"), EnvVar("EMPTY_VALUE", "")),
                    ),
                ),
            ),
            restored,
        )
    }

    @Test
    fun `quick run store loads and saves state for the active workspace`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@QuickRunStoreTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val workspaces = databaseManager.getWorkspaceRepository()
            val rootA = Files.createDirectories(tempDir.resolve("a")).toFile().canonicalFile
            val rootB = Files.createDirectories(tempDir.resolve("b")).toFile().canonicalFile
            val workspaceA = workspaces.upsertByPath(rootA)
            val workspaceB = workspaces.upsertByPath(rootB)
            val contextA = WorkspaceStateContext(workspaceA)
            val workspaceStore = WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository())
            val savedForA = QuickRun("a1", "Build A", "make")
            workspaceStore.set(QuickRunSection, contextA, QuickRunState(listOf(savedForA)))
            workspaceStore.flush()

            val activeWorkspace = MutableStateFlow(workspaceA)
            val quickRunStore = QuickRunStore(workspaceStore, activeWorkspace, scope)
            assertEquals(
                listOf(savedForA),
                withTimeout(5_000) {
                    quickRunStore.state.first { it.items.isNotEmpty() }.items
                },
            )

            activeWorkspace.value = workspaceB
            assertEquals(
                QuickRunState(),
                withTimeout(5_000) {
                    quickRunStore.state.first { it.items.isEmpty() }
                },
            )
            withTimeout(5_000) { quickRunStore.isReady.first { it } }
            val savedForB = QuickRun("b1", "Build B", "make")
            quickRunStore.save(listOf(savedForB))
            workspaceStore.flush()

            activeWorkspace.value = workspaceA
            assertEquals(
                listOf(savedForA),
                withTimeout(5_000) {
                    quickRunStore.state.first { it.items == listOf(savedForA) }.items
                },
            )
            assertEquals(listOf(savedForB), workspaceStore.get(QuickRunSection, WorkspaceStateContext(workspaceB)).items)
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }

    @Test
    fun `usage section round trips and skips malformed entries`(@TempDir tempDir: Path) {
        val context = WorkspaceStateContext("workspace", tempDir.toFile())

        val restored = QuickRunUsageSection.decode(
            """{"lastRunAt": {"a": 10, "b": "20", " ": 30, "c": 30, "d": {}, "e": 1.5}}""",
            1,
            context,
        )

        assertEquals(mapOf("a" to 10L, "c" to 30L), restored)
        assertEquals(restored, QuickRunUsageSection.decode(QuickRunUsageSection.encode(restored), 1, context))
    }

    @Test
    fun `quick run store persists last run times and prunes deleted quick runs`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@QuickRunStoreTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = Files.createDirectories(tempDir.resolve("a")).toFile().canonicalFile
            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
            val repository = databaseManager.getAgentWorkspaceStateRepository()
            val workspaceStore = WorkspaceStateStore(repository)
            val store = QuickRunStore(workspaceStore, MutableStateFlow(workspace), scope)
            withTimeout(5_000) { store.isReady.first { it } }
            val build = QuickRun("build", "Build", "make")
            val serve = QuickRun("serve", "Serve", "make serve")
            val test = QuickRun("test", "Test", "make test")
            store.save(listOf(build, serve, test))

            store.recordRun("build")
            store.recordRun("serve")
            store.recordRun("test")
            store.recordRun("missing")
            assertEquals(listOf(test, serve, build), store.state.value.items.sortedByLastRun(store.lastRunAt.value))

            store.save(listOf(build, test))
            assertEquals(setOf("build", "test"), store.lastRunAt.value.keys)
            workspaceStore.flush()

            val reloaded = QuickRunStore(WorkspaceStateStore(repository), MutableStateFlow(workspace), scope)
            withTimeout(5_000) { reloaded.isReady.first { it } }
            assertEquals(setOf("build", "test"), reloaded.lastRunAt.value.keys)
            assertEquals(listOf(test, build), reloaded.state.value.items.sortedByLastRun(reloaded.lastRunAt.value))
        } finally {
            scope.cancel()
            databaseManager.close()
        }
    }
}
