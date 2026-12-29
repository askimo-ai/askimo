/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.language.CodeLanguage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class QuickRunTargetPlannerTest {

    @Test
    fun `a debug key gets a tab of its own and marks its title`(@TempDir tempDir: Path) = runBlocking {
        val planner = fakeTargetPlanner()
        val app = writeJavaApp(tempDir.toFile())

        val run = planner.keyAt(app, offset = null)
        val debug = planner.keyAt(app, offset = null, isDebug = true)

        assertEquals("App", run.title())
        assertEquals(LocalizationManager.getString("quickRun.debug.tabTitle", "App"), debug.title())
        assertEquals(run, debug.copy(isDebug = false))
        assertNotEquals(run.sessionId, debug.sessionId)
        assertTrue(run.sessionId.startsWith("run-"))
        assertTrue(debug.sessionId.startsWith("debug-"))
        assertEquals(debug.sessionId, planner.keyAt(app, offset = null, isDebug = true).sessionId)
    }

    @Test
    fun `preparing a debug run plans it on a fresh port and returns the port and language`(@TempDir tempDir: Path) = runBlocking {
        var nextPort = FAKE_DEBUG_PORT
        val planner = fakeTargetPlanner(debugPort = { nextPort++ })
        val app = writeJavaApp(tempDir.toFile())
        val debug = planner.keyAt(app, offset = null, isDebug = true)

        val first = planner.prepare(debug)
        val second = planner.prepare(debug)

        assertNull(first.failure)
        assertEquals(FAKE_DEBUG_PORT, first.debugPort)
        assertEquals(FAKE_DEBUG_PORT + 1, second.debugPort)
        assertEquals(CodeLanguage.JAVA, first.language)
        assertEquals(debug.sessionId, first.quickRun.id)
        assertEquals(debug.title("App"), first.quickRun.name)
    }

    @Test
    fun `preparing a run asks for no port`(@TempDir tempDir: Path) = runBlocking {
        var portRequests = 0
        val planner = fakeTargetPlanner(debugPort = { portRequests++ })
        val app = writeJavaApp(tempDir.toFile())

        val prepared = planner.prepare(planner.keyAt(app, offset = null))

        assertNull(prepared.failure)
        assertNull(prepared.debugPort)
        assertEquals(0, portRequests)
    }

    @Test
    fun `a language without a debugger fails a debug run with the reason`(@TempDir tempDir: Path) = runBlocking {
        val planner = fakeTargetPlanner(FakeRunSupport(canDebug = false))
        val app = writeJavaApp(tempDir.toFile())

        val prepared = planner.prepare(planner.keyAt(app, offset = null, isDebug = true))

        assertEquals(LocalizationManager.getString("quickRun.debug.unsupported", "App.java"), prepared.failure)
        assertEquals("", prepared.quickRun.command)
        assertNull(prepared.debugPort)
    }
}
