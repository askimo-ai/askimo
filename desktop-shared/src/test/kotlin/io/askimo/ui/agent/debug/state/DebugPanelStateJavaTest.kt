/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import io.askimo.core.db.DatabaseManager
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.debug.DebugPort
import io.askimo.core.debug.DebugState
import io.askimo.core.language.CodeLanguage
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.tools.ToolProvider

/** Attaches the app's own debug pane state to a real JVM that waits for a debugger, as a Quick Run's program does. */
class DebugPanelStateJavaTest {

    @Test
    fun `a real program stops at a breakpoint, shows where, and runs on when resumed`(@TempDir tempDir: Path) = runBlocking {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(this@DebugPanelStateJavaTest)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var process: Process? = null
        try {
            val root = Files.createDirectories(tempDir.resolve("workspace")).toFile().canonicalFile
            val source = root.resolve("src/com/acme/Main.java")
            Files.createDirectories(source.parentFile.toPath())
            source.writeText(
                """
                package com.acme;

                public class Main {
                    public static void main(String[] args) {
                        int base = 20;
                        System.out.println("answer=" + (base + 22));
                    }
                }
                """.trimIndent() + "\n",
            )
            val classes = Files.createDirectories(root.resolve("out").toPath())
            val compiler = requireNotNull(ToolProvider.getSystemJavaCompiler()) { "These tests need a JDK." }
            assertEquals(0, compiler.run(null, null, null, "-g", "-d", classes.toString(), source.path))

            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
            val store = BreakpointStore(WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()), MutableStateFlow(workspace), scope)
            withTimeout(5_000) { store.isReady.first { it } }
            val line = source.readLines().indexOfFirst { "System.out" in it } + 1
            store.toggle(source, line)

            val port = DebugPort.free()
            process = ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$port",
                "-cp",
                classes.toString(),
                "com.acme.Main",
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()

            val panel = DebugPanelState(store, scope)
            panel.attach("debug-a", port, CodeLanguage.JAVA, root)
            val run = requireNotNull(panel.run("debug-a"))

            withTimeout(60_000) { while (panel.executionPoint.value == null) delay(20) }
            val point = requireNotNull(panel.executionPoint.value)
            assertEquals(source.toPath(), point.file)
            assertEquals(line, point.line)
            val paused = run.state.value as DebugState.Paused
            assertEquals("main", paused.frames.first().method)
            assertEquals("20", paused.variables.first { it.name == "base" }.value)
            withTimeout(10_000) { store.statuses.first { it.values.singleOrNull() == BreakpointStatus.VERIFIED } }

            run.resume()
            withTimeout(60_000) { run.state.first { it is DebugState.Ended } }
            withTimeout(10_000) { while (panel.executionPoint.value != null) delay(20) }
            assertTrue(process.waitFor(30, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
            panel.closeAll()
        } finally {
            process?.destroyForcibly()
            scope.cancel()
            databaseManager.close()
        }
    }
}
