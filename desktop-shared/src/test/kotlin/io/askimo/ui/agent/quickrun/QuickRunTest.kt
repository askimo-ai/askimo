/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun

import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.state.WorkspaceStateContext
import io.askimo.ui.agent.state.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class QuickRunTest {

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
    fun `working directory stores workspace paths relative and outside paths absolute`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val nested = Files.createDirectories(tempDir.resolve("workspace/frontend")).toFile()
        val outside = Files.createDirectories(tempDir.resolve("other")).toFile()

        assertEquals("", normalizeQuickRunWorkingDirectory(root.absolutePath, root))
        assertEquals("frontend", normalizeQuickRunWorkingDirectory(nested.absolutePath, root))
        assertEquals("frontend", normalizeQuickRunWorkingDirectory("frontend/../frontend", root))
        assertEquals(outside.absolutePath, normalizeQuickRunWorkingDirectory(outside.absolutePath, root))
        assertEquals(outside.absolutePath, normalizeQuickRunWorkingDirectory("../other", root))
        assertEquals(root.absolutePath, resolveQuickRunWorkingDirectory("", root).absolutePath)
        assertEquals(nested.absolutePath, resolveQuickRunWorkingDirectory("frontend", root).absolutePath)
        assertTrue(normalizeQuickRunWorkingDirectory("~/code", root).startsWith(System.getProperty("user.home")))
        val movedRoot = tempDir.resolve("moved-workspace").toFile()
        assertEquals(
            movedRoot.resolve("frontend").absolutePath,
            resolveQuickRunWorkingDirectory("frontend", movedRoot).absolutePath,
        )
    }

    @Test
    fun `validation enforces unique names and valid fields`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val state = QuickRunState(
            listOf(
                QuickRun("one", " Build ", "make"),
                QuickRun("two", "build", " "),
                QuickRun("three", "Missing folder", "echo", "missing"),
                QuickRun("four", "Invalid env", "echo", env = listOf(EnvVar("BAD-NAME", ""))),
            ),
        )

        val validation = validateQuickRunState(state, root)

        assertFalse(validation.isValid)
        assertTrue(validation.errors.any { it.quickRunId == "two" && it.field == "name" })
        assertTrue(validation.errors.any { it.quickRunId == "two" && it.field == "command" })
        assertTrue(validation.errors.any { it.quickRunId == "three" && it.field == "workingDirectory" })
        assertTrue(validation.errors.any { it.quickRunId == "four" && it.field == "env.BAD-NAME" })
    }

    @Test
    fun `validation accepts documented limits and rejects values beyond them`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val validAtLimits = QuickRunState(
            items = (0 until QUICK_RUN_MAX_COUNT).map { index ->
                QuickRun(
                    id = "run-$index",
                    name = "R".repeat(QUICK_RUN_MAX_NAME_LENGTH - index.toString().length) + index,
                    command = "x".repeat(QUICK_RUN_MAX_COMMAND_LENGTH),
                    env = (0 until QUICK_RUN_MAX_ENV_COUNT).map { variableIndex ->
                        EnvVar("V_$variableIndex", "x".repeat(QUICK_RUN_MAX_ENV_VALUE_LENGTH))
                    },
                )
            },
        )
        assertTrue(validateQuickRunState(validAtLimits, root).isValid)

        val beyondLimits = validAtLimits.copy(
            items = validAtLimits.items + QuickRun(
                id = "too-many",
                name = "Too many",
                command = "x".repeat(QUICK_RUN_MAX_COMMAND_LENGTH + 1),
                env = listOf(
                    EnvVar("V", ""),
                    EnvVar("v", ""),
                    EnvVar("LONG_VALUE", "x".repeat(QUICK_RUN_MAX_ENV_VALUE_LENGTH + 1)),
                ) + (2 until QUICK_RUN_MAX_ENV_COUNT + 1).map { EnvVar("V_$it", "") },
            ),
        )
        val validation = validateQuickRunState(beyondLimits, root)
        assertFalse(validation.isValid)
        assertTrue(validation.errors.any { it.field == "items" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "command" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "env" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "env.v" })
        assertTrue(validation.errors.any { it.quickRunId == "too-many" && it.field == "env.LONG_VALUE" })
    }

    @Test
    fun `environment text round trips separators escapes and windows paths`() {
        val env = listOf(
            EnvVar("PATH", "/usr/bin:/bin"),
            EnvVar("JDBC", "jdbc:x;a=b"),
            EnvVar("WIN", "C:\\tools\\"),
            EnvVar("EMPTY", ""),
        )

        val text = formatQuickRunEnv(env)

        assertEquals("PATH=/usr/bin:/bin;JDBC=jdbc:x\\;a=b;WIN=C:\\tools\\\\;EMPTY=", text)
        assertEquals(env, parseQuickRunEnv(text))
    }

    @Test
    fun `environment text accepts pasted lines and skips empty entries`() {
        assertEquals(
            listOf(EnvVar("A", "1"), EnvVar("B", " two "), EnvVar("FLAG", "")),
            parseQuickRunEnv(" A=1;;\r\nB= two \nFLAG;"),
        )
    }

    @Test
    fun `quick run store loads and saves state for the active workspace`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@QuickRunTest)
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
}
