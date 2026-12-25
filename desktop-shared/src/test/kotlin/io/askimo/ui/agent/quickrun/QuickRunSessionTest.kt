/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun

import io.askimo.core.util.ProcessBuilderExt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class QuickRunSessionTest {

    @Test
    fun `shell command construction selects POSIX PowerShell and cmd arguments`() {
        assertEquals(listOf("/bin/sh", "-c", "echo ok"), quickRunShellCommand("/bin/sh", "echo ok", windows = false))
        assertEquals(
            listOf("C:\\Windows\\powershell.exe", "-NoLogo", "-Command", "Write-Output ok"),
            quickRunShellCommand("C:\\Windows\\powershell.exe", "Write-Output ok", windows = true),
        )
        assertEquals(
            listOf("cmd.exe", "/d", "/c", "echo ok"),
            quickRunShellCommand("cmd.exe", "echo ok", windows = true),
        )
    }

    @Test
    fun `session reports zero and nonzero process exit codes`(@TempDir tempDir: Path) = runBlocking {
        val scope = newScope()
        val sessions = mutableListOf<QuickRunSession>()
        try {
            val success = newSession("zero", "exit 0", tempDir.toFile(), scope).also(sessions::add)
            success.start()
            await { success.status == QuickRunStatus.Exited(0) }

            val failure = newSession("nonzero", "exit 7", tempDir.toFile(), scope).also(sessions::add)
            failure.start()
            await { failure.status == QuickRunStatus.Exited(7) }
        } finally {
            sessions.forEach { it.close() }
            scope.cancel()
        }
    }

    @Test
    fun `session runs in the selected directory and applies environment overrides`(@TempDir tempDir: Path) = runBlocking {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val workDir = Files.createDirectories(root.toPath().resolve("frontend")).toFile()
        val scope = newScope()
        val command = if (ProcessBuilderExt.isWindows()) {
            "[IO.File]::WriteAllText('cwd.txt', (Get-Location).Path); [IO.File]::WriteAllText('env.txt', ${'$'}env:QUICK_RUN_TEST_VALUE)"
        } else {
            "pwd > cwd.txt; printf '%s' \"${'$'}QUICK_RUN_TEST_VALUE\" > env.txt"
        }
        val session = newSession(
            id = "working-directory",
            command = command,
            root = root,
            scope = scope,
            quickRun = QuickRun(
                id = "working-directory",
                name = "Check directory",
                command = command,
                workingDirectory = "frontend",
                env = listOf(EnvVar("QUICK_RUN_TEST_VALUE", "from-table")),
            ),
        )
        try {
            session.start()
            await { session.status is QuickRunStatus.Exited }

            assertEquals(workDir.canonicalFile, session.resolvedWorkingDirectory?.canonicalFile)
            assertEquals(workDir.canonicalPath, Files.readString(workDir.toPath().resolve("cwd.txt")).trim())
            assertEquals("from-table", Files.readString(workDir.toPath().resolve("env.txt")))
        } finally {
            session.close()
            scope.cancel()
        }
    }

    @Test
    fun `missing working directory fails without starting a process`(@TempDir tempDir: Path) = runBlocking {
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile()
        val scope = newScope()
        val session = newSession(
            id = "missing-directory",
            command = "echo should-not-run",
            root = root,
            scope = scope,
            quickRun = QuickRun("missing-directory", "Missing", "echo should-not-run", "missing"),
        )
        try {
            session.start()
            await { session.status is QuickRunStatus.Failed }

            assertEquals("Working directory not found: ${root.resolve("missing").absolutePath}", (session.status as QuickRunStatus.Failed).message)
            assertNull(session.processId)
        } finally {
            session.close()
            scope.cancel()
        }
    }

    @Test
    fun `restart starts a fresh process in the same session`(@TempDir tempDir: Path) = runBlocking {
        val scope = newScope()
        val root = tempDir.toFile()
        val command = if (ProcessBuilderExt.isWindows()) {
            // Avoid embedded double quotes: they don't survive the PTY command line on Windows.
            "[IO.File]::AppendAllText('runs.txt', 'run' + [Environment]::NewLine)"
        } else {
            "echo run >> runs.txt"
        }
        val session = newSession("restart", command, root, scope)
        try {
            session.start()
            await { session.status == QuickRunStatus.Exited(0) }
            val initialRunCount = session.runCount

            session.restart()
            await { session.runCount > initialRunCount && session.status == QuickRunStatus.Exited(0) }

            assertEquals(2, Files.readAllLines(root.toPath().resolve("runs.txt")).size)
        } finally {
            session.close()
            scope.cancel()
        }
    }

    @Test
    fun `stop kills the command and its child process`(@TempDir tempDir: Path) = runBlocking {
        assumeFalse(ProcessBuilderExt.isWindows())
        val root = tempDir.toFile()
        val scope = newScope()
        val session = newSession(
            id = "stop-tree",
            command = "sleep 30 & echo ${'$'}! > child.pid; wait",
            root = root,
            scope = scope,
        )
        try {
            session.start()
            await { File(root, "child.pid").isFile }
            val childPid = File(root, "child.pid").readText().trim().toLong()

            session.stopAndJoin()
            await { !ProcessHandle.of(childPid).map(ProcessHandle::isAlive).orElse(false) }

            assertEquals(QuickRunStatus.Stopped, session.status)
        } finally {
            session.close()
            scope.cancel()
        }
    }

    private fun newSession(
        id: String,
        command: String,
        root: File,
        scope: CoroutineScope,
        quickRun: QuickRun = QuickRun(id = id, name = id, command = command),
    ): QuickRunSession = QuickRunSession(
        quickRun = quickRun,
        workspaceRoot = root,
        environmentResolver = QuickRunEnvironmentResolver(
            shellEnvironmentProvider = ShellEnvironmentProvider {
                ShellEnvironmentLoadResult.Loaded(System.getenv())
            },
            appEnvironment = { System.getenv() },
            enrichedPath = { it },
            isWindows = ProcessBuilderExt::isWindows,
            scope = scope,
        ),
        scope = scope,
    )

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun await(condition: () -> Boolean) {
        withTimeout(20_000) {
            while (!condition()) delay(20)
        }
    }
}
