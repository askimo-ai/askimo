/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.ui.agent.state.WorkspaceStateStore
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.shell.bottomPanelToolRail
import io.askimo.ui.terminal.TerminalFreeze
import io.askimo.ui.terminal.TerminalPanelTool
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path
import androidx.compose.ui.graphics.Color as ComposeColor

@OptIn(ExperimentalTestApi::class)
class QuickRunsViewTest {

    @Test
    fun `tool rail is hidden without quick run state and switches tools with a running badge`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.quickRunStore.save(listOf(QuickRun("server", "Server", longRunningCommand())))
            await {
                harness.quickRunStore.isReady.value &&
                    harness.panel.activeWorkspaceContext != null &&
                    harness.quickRunStore.state.value.items.isNotEmpty()
            }
            harness.panel.startAndJoin("server")
            await { harness.panel.runningCount == 1 }
            val host = RailHost()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        // Room above the rail, as in the panel, so a tooltip never has to cover its own icon.
                        Box(Modifier.padding(top = 100.dp)) {
                            host.panel?.let { panel ->
                                bottomPanelToolRail(
                                    quickRunPanelState = panel,
                                    selectedTool = host.selectedTool,
                                    onSelectTool = { host.selectedTool = it },
                                )
                            }
                        }
                    }
                }

                onNodeWithTag("bottom-panel-tool-terminal").assertDoesNotExist()
                host.panel = harness.panel
                waitForIdle()
                onNodeWithTag("bottom-panel-tool-terminal").assertExists()
                listOf("bottom-panel-tool-terminal", "bottom-panel-tool-quick-runs").forEach { tag ->
                    val bounds = onNodeWithTag(tag).getUnclippedBoundsInRoot()
                    assertEquals(36.dp, bounds.right - bounds.left)
                    assertEquals(36.dp, bounds.bottom - bounds.top)
                }

                fun indicatorColor(tag: String): ComposeColor {
                    val image = onNodeWithTag(tag).captureToImage()
                    return image.toPixelMap()[image.width / 8, image.height / 2]
                }

                val terminalSelectedColor = indicatorColor("bottom-panel-tool-terminal")
                val quickRunsInactiveColor = indicatorColor("bottom-panel-tool-quick-runs")
                assertTrue(terminalSelectedColor != quickRunsInactiveColor)
                onNodeWithTag("bottom-panel-tool-quick-runs").performMouseInput { click() }
                waitForIdle()
                val quickRunsSelectedColor = indicatorColor("bottom-panel-tool-quick-runs")
                val terminalInactiveColor = indicatorColor("bottom-panel-tool-terminal")
                assertTrue(quickRunsSelectedColor != terminalInactiveColor)
                assertTrue(quickRunsSelectedColor != terminalSelectedColor)
                assertEquals(TerminalPanelTool.QUICK_RUNS, host.selectedTool)
                onNodeWithTag("quick-run-running-badge").assertExists()
                onNodeWithText("1").assertExists()

                // The Quick Runs tooltip sits above its icon, over the Terminal icon, until the pointer leaves.
                onNodeWithTag("bottom-panel-tool-terminal").performMouseInput { moveTo(center) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Quick Runs").fetchSemanticsNodes().isEmpty() }
                onNodeWithTag("bottom-panel-tool-terminal").performMouseInput { click() }
                assertEquals(TerminalPanelTool.TERMINAL, host.selectedTool)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `tool rail icons show tooltips with the tool names`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        bottomPanelToolRail(
                            quickRunPanelState = harness.panel,
                            selectedTool = TerminalPanelTool.TERMINAL,
                            onSelectTool = {},
                        )
                    }
                }

                onNodeWithText("Terminal").assertDoesNotExist()
                onNodeWithTag("bottom-panel-tool-terminal").performMouseInput { moveTo(center) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Terminal").fetchSemanticsNodes().isNotEmpty() }

                onNodeWithTag("bottom-panel-tool-quick-runs").performMouseInput { moveTo(center) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Quick Runs").fetchSemanticsNodes().isNotEmpty() }
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `empty quick runs view starts a configured quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            await {
                harness.quickRunStore.isReady.value &&
                    harness.panel.activeWorkspaceContext != null &&
                    harness.quickRunStore.state.value.items == listOf(quickRun)
            }

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunsEmptyState(
                            quickRuns = harness.quickRunStore.state.value.items,
                            isReady = true,
                            onRun = { harness.panel.start(it.id, Color.BLACK, Color.WHITE) },
                        )
                    }
                }

                onNodeWithText("Build").assertExists()
                onNodeWithTag("quick-run-start-build").performClick()
                waitUntil(timeoutMillis = 20_000) {
                    harness.panel.sessions.singleOrNull()?.status == QuickRunStatus.Running
                }
                assertEquals("build", harness.panel.selectedSession?.quickRun?.id)
                assertTrue(harness.panel.sessions.single().status == QuickRunStatus.Running)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `no configured quick runs shows the empty message and no add controls`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            var closeCalls = 0
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunsView(
                            state = harness.panel,
                            backgroundColor = Color.BLACK,
                            foregroundColor = Color.WHITE,
                            onClose = { closeCalls++ },
                        )
                    }
                }
                onNodeWithText("No Quick Runs configured").assertExists()
                onNodeWithTag("quick-run-add-button").assertDoesNotExist()
                onNodeWithTag("quick-run-run-menu").assertIsNotEnabled()
                onNodeWithTag("bottom-panel-close").performClick()
                assertEquals(1, closeCalls)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `header tabs hold the sessions and the plus menu only runs saved quick runs`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRuns = listOf(
                QuickRun("server", "Server", longRunningCommand()),
                QuickRun("tests", "Tests", longRunningCommand()),
            )
            harness.quickRunStore.save(quickRuns)
            await { harness.quickRunStore.state.value.items == quickRuns }
            harness.panel.startAndJoin("server")
            await { harness.panel.runningCount == 1 }

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunsHeader(
                            state = harness.panel,
                            backgroundColor = Color.BLACK,
                            foregroundColor = Color.WHITE,
                            onClose = {},
                        )
                    }
                }

                onNodeWithTag("quick-run-tab-server").assertExists()
                onNodeWithTag("quick-run-close-server").assertExists()
                onNodeWithTag("quick-run-restart").assertExists()
                onNodeWithTag("quick-run-stop").assertExists()
                onNodeWithTag("quick-run-edit").assertDoesNotExist()

                onNodeWithTag("quick-run-run-menu").performClick()
                onNodeWithText("Add Quick Run").assertDoesNotExist()
                onNodeWithText("Tests").performClick()
                waitUntil(timeoutMillis = 20_000) { harness.panel.sessions.size == 2 }
                assertEquals("tests", harness.panel.selectedSessionId)
                onNodeWithTag("quick-run-tab-tests").assertExists()
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `header control starts and focuses the last used quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRuns = listOf(
                QuickRun("server", "Server", longRunningCommand()),
                QuickRun("tests", "Tests", longRunningCommand()),
            )
            harness.quickRunStore.save(quickRuns)
            await { harness.quickRunStore.state.value.items == quickRuns }
            harness.panel.startAndJoin("server")
            harness.panel.startAndJoin("tests")
            await { harness.panel.runningCount == 2 }
            harness.panel.selectSession("server")
            var showPanelCalls = 0

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = { showPanelCalls++ })
                    }
                }

                onNodeWithTag("quick-run-header-run").assertExists()
                onNodeWithTag("quick-run-header-run").performClick()
                waitForIdle()
                assertEquals(2, harness.panel.sessions.size)
                assertEquals("tests", harness.panel.selectedSessionId)
                assertEquals(1, showPanelCalls)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `header control runs and lists the most recently run quick runs first`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.quickRunStore.save(
                listOf(
                    QuickRun("build", "Build", "make"),
                    QuickRun("lint", "Lint", "make lint"),
                    QuickRun("serve", "Serve", "make serve"),
                ),
            )
            harness.quickRunStore.recordRun("lint")
            harness.quickRunStore.recordRun("serve")

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-header-run").assert(hasText("Serve", substring = true))
                onNodeWithTag("quick-run-header-menu").performClick()
                waitForIdle()
                val tops = listOf("serve", "lint", "build").map { id ->
                    onNodeWithTag("quick-run-menu-item-$id").fetchSemanticsNode().positionInRoot.y
                }
                assertEquals(3, tops.distinct().size)
                assertEquals(tops.sorted(), tops)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `quick run dialog validates directory and environment rows before save and run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.panel.requestAddQuickRun()
            var showPanelCalls = 0

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = { showPanelCalls++ })
                    }
                }

                onNodeWithTag("quick-run-save").assertIsNotEnabled()
                onNodeWithTag("quick-run-name").performTextInput("Build")
                onNodeWithTag("quick-run-command").performTextInput(longRunningCommand())
                onNodeWithTag("quick-run-working-directory").performTextClearance()
                onNodeWithTag("quick-run-working-directory")
                    .performTextInput(tempDir.resolve("missing-directory").toString())
                onNodeWithText("Working directory must be an existing folder.").assertExists()
                onNodeWithTag("quick-run-save-and-run").assertIsNotEnabled()

                onNodeWithTag("quick-run-reset-directory").performClick()
                onNodeWithTag("quick-run-env").performTextInput("NOT VALID=1")
                onNodeWithText("NOT VALID: Use a valid environment variable name.").assertExists()
                onNodeWithTag("quick-run-save").assertIsNotEnabled()

                onNodeWithTag("quick-run-env").performTextClearance()
                onNodeWithTag("quick-run-env").performTextInput("APP_MODE=test")
                onNodeWithTag("quick-run-save-and-run").performClick()
                waitUntil(timeoutMillis = 20_000) {
                    harness.panel.sessions.singleOrNull()?.status == QuickRunStatus.Running
                }
                assertEquals("Build", harness.quickRunStore.state.value.items.single().name)
                assertEquals(EnvVar("APP_MODE", "test"), harness.quickRunStore.state.value.items.single().env.single())
                assertEquals(1, showPanelCalls)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `environment table edits variables and writes them back to the text field`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.panel.requestAddQuickRun()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-name").performTextInput("Build")
                onNodeWithTag("quick-run-command").performTextInput("echo")
                onNodeWithTag("quick-run-env").performTextInput("A=1;B=x\\;y")
                onNodeWithTag("quick-run-edit-env").performClick()
                onNodeWithTag("quick-run-env-value-1").assert(hasText("x;y"))

                onNodeWithTag("quick-run-env-value-0").performTextClearance()
                onNodeWithTag("quick-run-env-value-0").performTextInput("2")
                onNodeWithTag("quick-run-add-env").performClick()
                onNodeWithTag("quick-run-env-name-2").performTextInput("C")
                onNodeWithTag("quick-run-env-value-2").performTextInput("3")
                onNodeWithTag("quick-run-env-apply").performClick()

                onNodeWithTag("quick-run-env-apply").assertDoesNotExist()
                onNodeWithTag("quick-run-env").assert(hasText("A=2;B=x\\;y;C=3"))
                onNodeWithTag("quick-run-save").performClick()
                waitUntil(timeoutMillis = 5_000) { harness.quickRunStore.state.value.items.isNotEmpty() }
                assertEquals(
                    listOf(EnvVar("A", "2"), EnvVar("B", "x;y"), EnvVar("C", "3")),
                    harness.quickRunStore.state.value.items.single().env,
                )
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `edit dialog confirms before deleting quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            await { harness.quickRunStore.state.value.items == listOf(quickRun) }
            harness.panel.requestEditQuickRun(quickRun.id)

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-delete").performClick()
                onNodeWithText("Delete \"Build\"? Its open session will be stopped.").assertExists()
                onNodeWithTag("quick-run-confirm-delete").performClick()
                waitUntil(timeoutMillis = 20_000) { harness.quickRunStore.state.value.items.isEmpty() }
                assertEquals(null, harness.panel.dialogRequest)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `close button dismisses the add dialog and the delete confirmation`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            await { harness.quickRunStore.state.value.items == listOf(quickRun) }
            harness.panel.requestAddQuickRun()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()
                waitForIdle()
                assertEquals(null, harness.panel.dialogRequest)

                harness.panel.requestEditQuickRun(quickRun.id)
                waitForIdle()
                onNodeWithTag("quick-run-delete").performClick()
                onNodeWithTag("quick-run-confirm-delete").assertExists()
                onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()
                waitForIdle()

                assertEquals(null, harness.panel.dialogRequest)
                assertEquals(listOf(quickRun), harness.quickRunStore.state.value.items)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `quick run dialog freezes the terminal while it is shown`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.panel.requestAddQuickRun()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-name").assertExists()
                assertTrue(TerminalFreeze.isActive, "the Swing terminal would paint over the dialog")

                onNodeWithTag("quick-run-cancel").performClick()
                waitForIdle()
                assertFalse(TerminalFreeze.isActive)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `header menu can edit and delete a quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            await { harness.quickRunStore.state.value.items == listOf(quickRun) }

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-header-menu").performClick()
                onNodeWithTag("quick-run-edit-build").performClick()
                onNodeWithTag("quick-run-name").assertExists()
                assertEquals(QuickRunDialogRequest.Edit("build"), harness.panel.dialogRequest)
                onNodeWithTag("quick-run-cancel").performClick()

                onNodeWithTag("quick-run-header-menu").performClick()
                onNodeWithTag("quick-run-delete-build").performClick()
                assertEquals(QuickRunDialogRequest.Delete("build"), harness.panel.dialogRequest)
                onNodeWithText("Delete \"Build\"? Its open session will be stopped.").assertExists()
                onNodeWithTag("quick-run-confirm-delete").performClick()
                waitUntil(timeoutMillis = 20_000) { harness.quickRunStore.state.value.items.isEmpty() }
                assertEquals(null, harness.panel.dialogRequest)
            }
        } finally {
            closeHarness(harness)
        }
    }

    @Test
    fun `leaving the header dismisses a pending quick run dialog`(@TempDir tempDir: Path) = runBlocking {
        val harness = newHarness(tempDir, this@QuickRunsViewTest)
        try {
            await { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.panel.requestAddQuickRun()
            var showHeader by mutableStateOf(true)

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        if (showHeader) quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-name").assertExists()
                showHeader = false
                waitForIdle()
                assertEquals(null, harness.panel.dialogRequest)
            }
        } finally {
            closeHarness(harness)
        }
    }

    private class RailHost {
        var panel by mutableStateOf<QuickRunPanelState?>(null)
        var selectedTool by mutableStateOf(TerminalPanelTool.TERMINAL)
    }

    private data class Harness(
        val databaseManager: DatabaseManager,
        val scope: CoroutineScope,
        val quickRunStore: QuickRunStore,
        val panel: QuickRunPanelState,
    )

    private fun newHarness(tempDir: Path, testInstance: Any): Harness {
        val databaseManager = DatabaseManager.getInMemoryTestInstance(testInstance)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val root = Files.createDirectories(tempDir.resolve("workspace")).toFile().canonicalFile
        val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root)
        val activeWorkspace = MutableStateFlow<Workspace?>(workspace)
        val quickRunStore = QuickRunStore(
            WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()),
            activeWorkspace,
            scope,
        )
        val panel = QuickRunPanelState(
            quickRunStore = quickRunStore,
            activeWorkspace = activeWorkspace,
            scope = scope,
            sessionFactory = { quickRun, directory, sessionScope, background, foreground ->
                QuickRunSession(
                    quickRun = quickRun,
                    workspaceRoot = directory,
                    environmentResolver = QuickRunEnvironmentResolver(
                        shellEnvironmentProvider = ShellEnvironmentProvider {
                            ShellEnvironmentLoadResult.Loaded(System.getenv())
                        },
                        appEnvironment = { System.getenv() },
                        enrichedPath = { it },
                        isWindows = ProcessBuilderExt::isWindows,
                        scope = sessionScope,
                    ),
                    terminalBackground = background,
                    terminalForeground = foreground,
                    scope = sessionScope,
                )
            },
            installShutdownHook = false,
        )
        return Harness(databaseManager, scope, quickRunStore, panel)
    }

    private suspend fun closeHarness(harness: Harness) {
        harness.panel.disposeAndJoin()
        harness.scope.cancel()
        harness.databaseManager.close()
    }

    private fun longRunningCommand(): String = if (ProcessBuilderExt.isWindows()) {
        "Start-Sleep -Seconds 30"
    } else {
        "sleep 30"
    }

    private suspend fun await(condition: () -> Boolean) {
        withTimeout(20_000) {
            while (!condition()) delay(20)
        }
    }
}
