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
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class QuickRunEnvironmentTest {

    @Test
    fun `environment parser ignores noise and preserves values containing equals`() {
        val parsed = parseShellEnvironmentDump(
            "shell banner\u0000$START\u0000PATH=/bin:/usr/bin\u0000TOKEN=a=b=c\u0000EMPTY=\u0000$END\u0000shell exit noise"
                .toByteArray(StandardCharsets.UTF_8),
            START,
            END,
        )

        assertEquals(
            mapOf("PATH" to "/bin:/usr/bin", "TOKEN" to "a=b=c", "EMPTY" to ""),
            parsed,
        )
        assertNull(parseShellEnvironmentDump("no markers".toByteArray(), START, END))
    }

    @Test
    fun `resolved environment layers shell values then Askimo additions then user overrides`(
        @TempDir tempDir: Path,
    ) = runBlocking {
        val developerDir = Files.createDirectories(tempDir.resolve("Developer")).toString()
        val calls = mutableListOf<Int>()
        val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val resolver = QuickRunEnvironmentResolver(
                shellEnvironmentProvider = ShellEnvironmentProvider {
                    calls += 1
                    ShellEnvironmentLoadResult.Loaded(
                        mapOf(
                            "PATH" to "/login/bin",
                            "FROM_SHELL" to "shell",
                            "FROM_APP" to "app",
                            "TERM" to "shell-term",
                            "DEVELOPER_DIR" to "/stale",
                        ),
                    )
                },
                appEnvironment = { mapOf("PATH" to "/app/bin", "FROM_APP" to "app") },
                enrichedPath = { "$it:/enriched" },
                isWindows = { false },
                osName = { "Mac OS X" },
                developerDirectoryCandidates = listOf(developerDir),
                scope = resolverScope,
            )

            val first = resolver.resolve(
                useShellEnvironment = true,
                overrides = listOf(EnvVar("TERM", "custom-term"), EnvVar("FROM_SHELL", "custom")),
            )
            val second = resolver.resolve(useShellEnvironment = true)

            assertEquals(1, calls.size)
            assertEquals("/login/bin", first.values["PATH"])
            assertEquals("app", first.values["FROM_APP"])
            assertEquals("custom", first.values["FROM_SHELL"])
            assertEquals("custom-term", first.values["TERM"])
            assertEquals(developerDir, first.values["DEVELOPER_DIR"])
            assertEquals("xterm-256color", second.values["TERM"])
            assertEquals(developerDir, second.values["DEVELOPER_DIR"])
            assertNull(first.fallbackNotice)
        } finally {
            resolverScope.cancel()
        }
    }

    @Test
    fun `failure and timeout use enriched app environment and expose a one line notice`() = runBlocking {
        val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val resolver = QuickRunEnvironmentResolver(
                shellEnvironmentProvider = ShellEnvironmentProvider {
                    ShellEnvironmentLoadResult.Failed("shell timed out\nstartup noise")
                },
                appEnvironment = { mapOf("PATH" to "/app/bin", "BASE" to "app") },
                enrichedPath = { "$it:/enriched" },
                isWindows = { false },
                osName = { "Linux" },
                developerDirectoryCandidates = emptyList(),
                scope = resolverScope,
            )

            val resolved = resolver.resolve(
                useShellEnvironment = true,
                overrides = listOf(EnvVar("BASE", "override")),
            )

            assertEquals("/app/bin:/enriched", resolved.values["PATH"])
            assertEquals("override", resolved.values["BASE"])
            assertNotNull(resolved.fallbackNotice)
            assertTrue(resolved.fallbackNotice!!.contains("shell timed out"))
            assertFalse(resolved.fallbackNotice!!.contains('\n'))
        } finally {
            resolverScope.cancel()
        }
    }

    @Test
    fun `app environment mode skips shell loading and does not enrich POSIX path`() = runBlocking {
        var loads = 0
        val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val resolver = QuickRunEnvironmentResolver(
                shellEnvironmentProvider = ShellEnvironmentProvider {
                    loads += 1
                    ShellEnvironmentLoadResult.Failed("should not be called")
                },
                appEnvironment = { mapOf("PATH" to "/app/bin") },
                enrichedPath = { error("POSIX app environment mode must not enrich PATH") },
                isWindows = { false },
                osName = { "Linux" },
                developerDirectoryCandidates = emptyList(),
                scope = resolverScope,
                warmUpOnCreate = false,
            )

            val resolved = resolver.resolve(useShellEnvironment = false)

            assertEquals(0, loads)
            assertEquals("/app/bin", resolved.values["PATH"])
            assertEquals("xterm-256color", resolved.values["TERM"])
            assertNull(resolved.fallbackNotice)
        } finally {
            resolverScope.cancel()
        }
    }

    @Test
    fun `Windows uses app environment with registry path and does not load a login shell`() = runBlocking {
        var loads = 0
        val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val resolver = QuickRunEnvironmentResolver(
                shellEnvironmentProvider = ShellEnvironmentProvider {
                    loads += 1
                    ShellEnvironmentLoadResult.Failed("Windows has no login shell")
                },
                appEnvironment = { mapOf("PATH" to "C:\\app\\bin") },
                enrichedPath = { "$it;C:\\registry\\bin" },
                isWindows = { true },
                osName = { "Windows 11" },
                developerDirectoryCandidates = emptyList(),
                scope = resolverScope,
            )

            val resolved = resolver.resolve(useShellEnvironment = true)

            assertEquals(0, loads)
            assertEquals("C:\\app\\bin;C:\\registry\\bin", resolved.values["PATH"])
            assertEquals("xterm-256color", resolved.values["TERM"])
            assertNull(resolved.fallbackNotice)
        } finally {
            resolverScope.cancel()
        }
    }

    @Test
    fun `process provider captures a marked NUL separated environment`() = runBlocking {
        assumeFalse(ProcessBuilderExt.isWindows())

        val result = ProcessLoginShellEnvironmentProvider(shell = "/bin/bash").load()

        assertTrue(result is ShellEnvironmentLoadResult.Loaded, result.toString())
        assertTrue((result as ShellEnvironmentLoadResult.Loaded).environment.containsKey("PATH"))
    }

    @Test
    fun `process provider reports nonzero exit and terminates on timeout`(@TempDir tempDir: Path) = runBlocking {
        assumeFalse(ProcessBuilderExt.isWindows())
        val failedShell = createShellScript("#!/bin/sh\nexit 23\n", tempDir.resolve("failed-shell"))
        val slowShell = createShellScript("#!/bin/sh\nexec /bin/sleep 5\n", tempDir.resolve("slow-shell"))

        val failed = ProcessLoginShellEnvironmentProvider(shell = failedShell.toString()).load()
        val timedOut = ProcessLoginShellEnvironmentProvider(shell = slowShell.toString(), timeoutMillis = 100).load()

        assertEquals(ShellEnvironmentLoadResult.Failed("Login shell exited with code 23."), failed)
        assertEquals(ShellEnvironmentLoadResult.Failed("Login shell timed out after 100 ms."), timedOut)
    }

    private fun createShellScript(contents: String, path: Path? = null): Path {
        val script = path ?: Files.createTempFile("quick-run-shell", ".sh")
        Files.writeString(script, contents)
        check(script.toFile().setExecutable(true))
        return script
    }

    private companion object {
        const val START = "QUICK_RUN_BEGIN"
        const val END = "QUICK_RUN_END"
    }
}
