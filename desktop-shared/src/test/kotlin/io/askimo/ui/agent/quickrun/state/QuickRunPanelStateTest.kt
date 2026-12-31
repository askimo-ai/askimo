/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.state

import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.service.QuickRunEnvironmentResolver
import io.askimo.core.agent.service.ShellEnvironmentLoadResult
import io.askimo.core.agent.service.ShellEnvironmentProvider
import io.askimo.core.db.DatabaseManager
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.run.RunTargetKind
import io.askimo.core.run.RunUnavailable
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.model.sortedByLastRun
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class QuickRunPanelStateTest {

    @Test
    fun `starting an active quick run selects its existing process and tracks running count`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.quickRunStore.save(
                listOf(
                    quickRun("first", longRunningCommand()),
                    quickRun("second", longRunningCommand()),
                ),
            )
            await { harness.panel.quickRuns.value.items.size == 2 }

            harness.panel.startAndJoin("first")
            val firstSession = harness.panel.sessions.single()
            harness.panel.startAndJoin("first")
            await { firstSession.status == QuickRunStatus.Running }
            val firstPid = requireNotNull(firstSession.processId)

            assertSame(firstSession, harness.panel.sessions.single())
            assertEquals(firstPid, firstSession.processId)
            assertEquals("first", harness.panel.selectedSessionId)

            harness.panel.startAndJoin("second")
            await { harness.panel.runningCount == 2 }
            assertEquals(2, harness.panel.sessions.size)

            harness.panel.stopAllAndJoin()
            assertEquals(0, harness.panel.runningCount)
            assertTrue(harness.panel.sessions.isEmpty())
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `workspace changes stop and discard sessions from the previous workspace`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.quickRunStore.save(listOf(quickRun("workspace-a", longRunningCommand())))
            await { harness.panel.quickRuns.value.items.isNotEmpty() }
            harness.panel.startAndJoin("workspace-a")
            await { harness.panel.sessions.singleOrNull()?.let { it.status == QuickRunStatus.Running && it.processId != null } == true }
            val processId = requireNotNull(harness.panel.sessions.single().processId)
            harness.panel.requestStart("workspace-a")
            harness.panel.requestManageQuickRuns()
            assertTrue(harness.panel.isManageDialogRequested)

            val rootB = Files.createDirectories(tempDir.resolve("workspace-b")).toFile().canonicalFile
            val workspaceB = harness.databaseManager.getWorkspaceRepository().upsertByPath(rootB)
            harness.activeWorkspace.value = workspaceB
            val contextB = WorkspaceStateContext(workspaceB)
            await {
                harness.panel.activeWorkspaceContext == contextB &&
                    harness.panel.sessions.isEmpty() &&
                    !harness.panel.isManageDialogRequested &&
                    !isProcessAlive(processId)
            }
            await { harness.quickRunStore.loadedWorkspaceContext.value == contextB && harness.quickRunStore.isReady.value }

            assertTrue(harness.panel.lastRunAt.value.isEmpty())
            assertEquals(0, harness.panel.runningCount)
            assertNull(harness.panel.startRequest)
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `stopping running quick runs keeps their sessions`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.quickRunStore.save(listOf(quickRun("a", longRunningCommand()), quickRun("b", longRunningCommand())))
            await { harness.panel.quickRuns.value.items.size == 2 }
            harness.panel.startAndJoin("a")
            harness.panel.startAndJoin("b")
            await { harness.panel.sessions.size == 2 && harness.panel.sessions.all { it.status == QuickRunStatus.Running && it.processId != null } }
            val sessions = harness.panel.sessions.toList()
            val processIds = sessions.map { requireNotNull(it.processId) }

            harness.panel.stopRunningAndJoin()

            assertEquals(sessions, harness.panel.sessions.toList())
            assertTrue(sessions.all { it.status == QuickRunStatus.Stopped })
            assertEquals(0, harness.panel.runningCount)
            await { processIds.none(::isProcessAlive) }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `disposing panel state stops running quick runs`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.quickRunStore.save(listOf(quickRun("dispose", longRunningCommand())))
            await { harness.panel.quickRuns.value.items.isNotEmpty() }
            harness.panel.startAndJoin("dispose")
            await { harness.panel.sessions.singleOrNull()?.let { it.status == QuickRunStatus.Running && it.processId != null } == true }
            val processId = requireNotNull(harness.panel.sessions.single().processId)

            harness.panel.disposeAndJoin()

            assertTrue(harness.panel.sessions.isEmpty())
            assertFalse(isProcessAlive(processId))
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `editing a running quick run preserves its process and next start uses saved config`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            val original = quickRun("edit", longRunningCommand())
            harness.quickRunStore.save(listOf(original))
            await { harness.quickRunStore.state.value.items == listOf(original) }
            harness.panel.startAndJoin(original.id)
            await { harness.panel.sessions.singleOrNull()?.status == QuickRunStatus.Running }
            val originalSession = harness.panel.sessions.single()
            val processId = requireNotNull(originalSession.processId)

            val updated = original.copy(command = "echo updated")
            harness.panel.saveQuickRun(updated)

            assertSame(originalSession, harness.panel.sessions.single())
            assertEquals(processId, originalSession.processId)
            harness.panel.startAndJoin(original.id)
            assertSame(originalSession, harness.panel.selectedSession)
            assertEquals(processId, originalSession.processId)

            harness.panel.stopAllAndJoin()
            harness.panel.startAndJoin(original.id)
            val updatedSession = harness.panel.sessions.single()
            assertEquals("echo updated", updatedSession.quickRun.command)
            assertTrue(updatedSession !== originalSession)
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `launch tracking counts new processes and restarts but not focusing a running one`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.quickRunStore.save(listOf(quickRun("tracked", longRunningCommand())))
            await { harness.panel.quickRuns.value.items.isNotEmpty() }

            harness.panel.startAndJoin("tracked")
            await { harness.panel.sessions.singleOrNull()?.status == QuickRunStatus.Running }
            harness.panel.startAndJoin("tracked")
            assertEquals(listOf(QuickRunLaunch.START), harness.launches.toList())

            harness.panel.restart("tracked").join()
            assertEquals(listOf(QuickRunLaunch.START, QuickRunLaunch.RESTART), harness.launches.toList())

            harness.panel.stop("tracked").join()
            harness.panel.startAndJoin("tracked")
            assertEquals(
                listOf(QuickRunLaunch.START, QuickRunLaunch.RESTART, QuickRunLaunch.START),
                harness.launches.toList(),
            )
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `starting focusing and restarting a quick run moves it to the top`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.quickRunStore.save(listOf("a", "b", "c").map { quickRun(it, longRunningCommand()) })
            await { harness.panel.quickRuns.value.items.size == 3 }
            fun order() = harness.panel.quickRuns.value.items.sortedByLastRun(harness.panel.lastRunAt.value).map { it.id }

            assertEquals(listOf("a", "b", "c"), order())
            harness.panel.startAndJoin("a")
            harness.panel.startAndJoin("b")
            assertEquals(listOf("b", "a", "c"), order())

            await { harness.panel.runningCount == 2 }
            harness.panel.startAndJoin("a")
            assertEquals(listOf("a", "b", "c"), order())

            harness.panel.restart("b").join()
            assertEquals(listOf("b", "a", "c"), order())

            harness.panel.selectSession("a")
            assertEquals(listOf("b", "a", "c"), order())
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `running a target opens a temporary tab that survives store changes and reuses its tab`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            val app = harness.writeGradleApp()

            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null)).join()
            val session = harness.panel.sessions.single()
            val id = session.quickRun.id
            assertTrue(id.startsWith("run-"))
            assertEquals(setOf(id), harness.panel.transientSessionIds)
            assertEquals(id, harness.panel.selectedSessionId)
            assertEquals("App", session.quickRun.name)
            assertEquals("sleep 30", session.quickRun.command)
            assertEquals(harness.root.absolutePath, session.quickRun.workingDirectory)
            await { session.status == QuickRunStatus.Running }
            val started = QuickRunLaunch(QuickRunLaunchAction.START, RunTargetKind.APPLICATION, "gradle")
            assertEquals(listOf(started), harness.launches.toList())
            assertEquals(
                mapOf("action" to "start", "origin" to "target", "mode" to "run", "kind" to "application", "build" to "gradle"),
                started.analyticsProperties,
            )
            assertTrue(harness.debugEvents.isEmpty())
            assertTrue(harness.panel.quickRuns.value.items.isEmpty())

            harness.quickRunStore.save(listOf(quickRun("saved", longRunningCommand())))
            await { harness.panel.quickRuns.value.items.size == 1 }
            assertSame(session, harness.panel.sessions.single())

            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null)).join()
            assertSame(session, harness.panel.sessions.single())
            assertEquals(1, harness.launches.size)

            harness.panel.startAndJoin("saved")
            harness.panel.restart(id).join()
            val restarted = harness.panel.sessions.first()
            assertTrue(restarted !== session)
            assertEquals(id, restarted.quickRun.id)
            assertEquals(2, harness.panel.sessions.size)
            assertEquals(id, harness.panel.selectedSessionId)
            assertEquals(
                QuickRunLaunch(QuickRunLaunchAction.RESTART, RunTargetKind.APPLICATION, "gradle"),
                harness.launches.last(),
            )

            val rootB = Files.createDirectories(tempDir.resolve("workspace-b")).toFile().canonicalFile
            harness.activeWorkspace.value = harness.databaseManager.getWorkspaceRepository().upsertByPath(rootB)
            await { harness.panel.sessions.isEmpty() }
            assertTrue(harness.panel.transientSessionIds.isEmpty())
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `a target run that can't be prepared fails in its tab with the reason`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            val app = harness.writeGradleApp(withBuild = false)
            suspend fun runAndAwaitFailure(): QuickRunStatus {
                harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null)).join()
                val session = harness.panel.sessions.single()
                await { session.status is QuickRunStatus.Failed }
                return session.status
            }

            assertEquals(QuickRunStatus.Failed(LocalizationManager.getString("quickRun.run.noBuild", "App.java")), runAndAwaitFailure())
            val id = harness.panel.sessions.single().quickRun.id

            Files.writeString(harness.root.toPath().resolve("build.gradle"), "")
            harness.documents.unsaved = listOf(app.toPath())
            assertEquals(QuickRunStatus.Failed(LocalizationManager.getString("quickRun.run.saveFailed", "App.java")), runAndAwaitFailure())

            harness.documents.unsaved = emptyList()
            harness.runSupport.unavailable = RunUnavailable("run.unavailable.jvm.androidApp")
            assertEquals(
                QuickRunStatus.Failed(LocalizationManager.getString("run.unavailable.jvm.androidApp")),
                runAndAwaitFailure(),
            )

            harness.runSupport.unavailable = null
            harness.documents.buffers[app.path] = app.readText()
            app.writeText("package demo;\n\npublic class App {\n}\n")
            assertEquals(QuickRunStatus.Failed(LocalizationManager.getString("quickRun.run.noTarget", "App.java")), runAndAwaitFailure())

            assertEquals(id, harness.panel.sessions.single().quickRun.id)
            assertEquals("", harness.panel.sessions.single().quickRun.command)
            assertTrue(harness.launches.isEmpty())
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `saving a temporary run as a Quick Run keeps its process when it launches the same way`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.panel.runTarget(QuickRunStartRequest.Target(harness.writeGradleApp(), offset = null)).join()
            val session = harness.panel.sessions.single()
            val temporaryId = session.quickRun.id
            await { session.status == QuickRunStatus.Running && session.processId != null }
            val processId = session.processId

            harness.panel.requestAddQuickRun(fromSessionId = temporaryId)
            val request = harness.panel.dialogRequest as QuickRunDialogRequest.AddFrom
            assertEquals(session.quickRun, request.quickRun)

            val changed = harness.panel.saveQuickRun(request.quickRun.copy(id = "changed", command = "echo other"), temporaryId)
            assertEquals(setOf(temporaryId), harness.panel.transientSessionIds)
            assertSame(session, harness.panel.sessions.single())
            assertEquals(temporaryId, session.quickRun.id)

            val saved = harness.panel.saveQuickRun(request.quickRun.copy(id = "saved", name = "My app"), temporaryId)
            assertSame(session, harness.panel.sessions.single())
            assertEquals(saved, session.quickRun)
            assertEquals("saved", harness.panel.selectedSessionId)
            assertTrue(harness.panel.transientSessionIds.isEmpty())
            assertEquals(processId, session.processId)
            assertEquals(listOf(changed, saved), harness.quickRunStore.state.value.items)
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `debugging a target gets its own tab and tells the listener to attach, restart, end and close`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            val app = harness.writeGradleApp()
            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null)).join()
            val runId = harness.panel.sessions.single().quickRun.id

            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null, isDebug = true)).join()
            val session = harness.panel.sessions.single { it.quickRun.id != runId }
            val id = session.quickRun.id
            assertTrue(id.startsWith("debug-"))
            assertEquals(LocalizationManager.getString("quickRun.debug.tabTitle", "App"), session.quickRun.name)
            assertTrue(harness.panel.isDebugSession(id))
            assertFalse(harness.panel.isDebugSession(runId))
            assertEquals(setOf(runId, id), harness.panel.transientSessionIds)
            assertEquals(id, harness.panel.selectedSessionId)
            assertEquals(listOf("launch:$id:$FAKE_DEBUG_PORT:JAVA:workspace-a"), harness.debugEvents.toList())
            val debugLaunch = QuickRunLaunch(QuickRunLaunchAction.START, RunTargetKind.APPLICATION, "gradle", isDebug = true)
            assertEquals(debugLaunch, harness.launches.last())
            assertEquals("debug", debugLaunch.analyticsProperties["mode"])

            harness.panel.requestAddQuickRun(fromSessionId = id)
            assertEquals(QuickRunDialogRequest.Add, harness.panel.dialogRequest)

            await { session.status == QuickRunStatus.Running }
            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null, isDebug = true)).join()
            assertEquals(1, harness.debugEvents.size)

            harness.panel.restart(id).join()
            assertEquals(
                listOf("launch:$id:$FAKE_DEBUG_PORT:JAVA:workspace-a", "closed:$id", "launch:$id:${FAKE_DEBUG_PORT + 1}:JAVA:workspace-a"),
                harness.debugEvents.filterNot { it.startsWith("ended:") },
            )
            assertEquals(QuickRunLaunchAction.RESTART, harness.launches.last().action)

            harness.debugEvents.clear()
            val restarted = harness.panel.sessions.single { it.quickRun.id == id }
            await { restarted.status == QuickRunStatus.Running }
            harness.panel.stop(id).join()
            await { "ended:$id" in harness.debugEvents }

            harness.panel.closeSession(id).join()
            assertEquals("closed:$id", harness.debugEvents.last())
            assertEquals(listOf(runId), harness.panel.sessions.map { it.quickRun.id })
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `a debug run that can't be planned fails in its tab and never tells the listener`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest, FakeRunSupport(canDebug = false))
        try {
            awaitReady(harness)
            val app = harness.writeGradleApp()

            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null, isDebug = true)).join()
            val session = harness.panel.sessions.single()
            await { session.status is QuickRunStatus.Failed }

            assertEquals(QuickRunStatus.Failed(LocalizationManager.getString("quickRun.debug.unsupported", "App.java")), session.status)
            assertTrue(session.quickRun.id.startsWith("debug-"))
            assertTrue(harness.debugEvents.isEmpty())
            assertTrue(harness.launches.isEmpty())
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `closing the workspace lets go of every debug run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunPanelStateTest)
        try {
            awaitReady(harness)
            harness.panel.runTarget(QuickRunStartRequest.Target(harness.writeGradleApp(), offset = null, isDebug = true)).join()
            val id = harness.panel.sessions.single().quickRun.id

            val rootB = Files.createDirectories(tempDir.resolve("workspace-b")).toFile().canonicalFile
            harness.activeWorkspace.value = harness.databaseManager.getWorkspaceRepository().upsertByPath(rootB)
            await { harness.panel.sessions.isEmpty() }

            assertTrue("closed:$id" in harness.debugEvents)
        } finally {
            closeHarness(harness)
        }
    }

    private data class Harness(
        val databaseManager: DatabaseManager,
        val scope: CoroutineScope,
        val activeWorkspace: MutableStateFlow<Workspace?>,
        val quickRunStore: QuickRunStore,
        val panel: QuickRunPanelState,
        val launches: MutableList<QuickRunLaunch>,
        val root: File,
        val runSupport: FakeRunSupport,
        val documents: FakeTargetDocuments,
        val debugEvents: MutableList<String>,
    ) {
        fun writeGradleApp(withBuild: Boolean = true): File = writeJavaApp(root, withBuild)
    }

    private fun newHarness(tempDir: Path, testInstance: Any, runSupport: FakeRunSupport = FakeRunSupport()): Harness {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(testInstance)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val root = Files.createDirectories(tempDir.resolve("workspace-a")).toFile().canonicalFile
        val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
        val activeWorkspace = MutableStateFlow<Workspace?>(workspace)
        val quickRunStore = QuickRunStore(
            WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()),
            activeWorkspace,
            scope,
        )
        val launches = Collections.synchronizedList(mutableListOf<QuickRunLaunch>())
        val debugEvents = Collections.synchronizedList(mutableListOf<String>())
        val ports = AtomicInteger(FAKE_DEBUG_PORT)
        val documents = FakeTargetDocuments()
        val panel = QuickRunPanelState(
            quickRunStore = quickRunStore,
            activeWorkspace = activeWorkspace,
            scope = scope,
            sessionFactory = { quickRun, directory, sessionScope, background, foreground ->
                QuickRunSession(
                    quickRun = quickRun,
                    workspaceRoot = directory,
                    terminalBackground = background,
                    terminalForeground = foreground,
                    environmentResolver = QuickRunEnvironmentResolver(
                        shellEnvironmentProvider = ShellEnvironmentProvider {
                            ShellEnvironmentLoadResult.Loaded(System.getenv())
                        },
                        appEnvironment = { System.getenv() },
                        enrichedPath = { it },
                        isWindows = ProcessBuilderExt::isWindows,
                        scope = sessionScope,
                    ),
                    scope = sessionScope,
                )
            },
            installShutdownHook = false,
            onLaunch = { launches.add(it) },
            targetPlanner = fakeTargetPlanner(runSupport, documents) { ports.getAndIncrement() },
            debugListener = object : QuickRunDebugListener {
                override fun onLaunch(launch: QuickRunDebugLaunch) {
                    debugEvents += "launch:${launch.sessionId}:${launch.port}:${launch.language}:${launch.workspaceRoot.name}"
                }

                override fun onProcessEnded(sessionId: String) {
                    debugEvents += "ended:$sessionId"
                }

                override fun onClosed(sessionId: String) {
                    debugEvents += "closed:$sessionId"
                }
            },
        )
        return Harness(databaseManager, scope, activeWorkspace, quickRunStore, panel, launches, root, runSupport, documents, debugEvents)
    }

    private suspend fun closeHarness(harness: Harness) {
        harness.panel.disposeAndJoin()
        harness.scope.cancel()
        harness.databaseManager.close()
    }

    private fun quickRun(id: String, command: String) = QuickRun(id, id, command)

    private fun longRunningCommand(): String = if (ProcessBuilderExt.isWindows()) {
        "Start-Sleep -Seconds 30"
    } else {
        "sleep 30"
    }

    private fun isProcessAlive(processId: Long): Boolean = ProcessHandle.of(processId).map(ProcessHandle::isAlive).orElse(false)

    private suspend fun await(condition: () -> Boolean) {
        withTimeout(20_000) {
            while (!condition()) delay(20)
        }
    }

    private suspend fun awaitReady(harness: Harness) {
        val context = WorkspaceStateContext(requireNotNull(harness.activeWorkspace.value))
        await {
            harness.quickRunStore.isReady.value &&
                harness.quickRunStore.loadedWorkspaceContext.value == context &&
                harness.panel.activeWorkspaceContext == context
        }
    }
}
