/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.state.QuickRunDialogRequest
import io.askimo.ui.agent.quickrun.state.QuickRunStatus
import io.askimo.ui.agent.quickrun.state.writeJavaApp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.shell.menu.quickRunMenuActions
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class QuickRunControlTest {

    @Test
    fun `header control starts and focuses the last used quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRuns = listOf(
                QuickRun("server", "Server", longRunningCommand()),
                QuickRun("tests", "Tests", longRunningCommand()),
            )
            harness.quickRunStore.save(quickRuns)
            awaitCondition { harness.quickRunStore.state.value.items == quickRuns }
            harness.panel.startAndJoin("server")
            harness.panel.startAndJoin("tests")
            awaitCondition { harness.panel.runningCount == 2 }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `header control runs and lists the most recently run quick runs first`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `header menu starts selected quick run and closes`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRuns = listOf(
                QuickRun("build", "Build", longRunningCommand()),
                QuickRun("serve", "Serve", longRunningCommand()),
            )
            harness.quickRunStore.save(quickRuns)
            awaitCondition { harness.quickRunStore.state.value.items == quickRuns }
            var showPanelCalls = 0

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = { showPanelCalls++ })
                    }
                }

                onNodeWithTag("quick-run-header-menu").performClick()
                onNodeWithTag("quick-run-menu-item-serve").performClick()
                waitUntil(timeoutMillis = 20_000) { harness.panel.sessions.singleOrNull()?.quickRun?.id == "serve" }
                onNodeWithTag("quick-run-menu-item-build").assertDoesNotExist()
                assertEquals("serve", harness.panel.selectedSessionId)
                assertEquals(1, showPanelCalls)
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `header menu can edit and delete a quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition { harness.quickRunStore.state.value.items == listOf(quickRun) }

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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `Run menu manager lists quick runs and resumes after editing one`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", "make")
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition { harness.quickRunStore.state.value.items == listOf(quickRun) }
            quickRunMenuActions(harness.panel).onManage()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-manager").assertExists()
                onNodeWithText("Build").assertExists()
                onNodeWithTag("quick-run-manager-edit-build").performClick()
                onNodeWithTag("quick-run-name").assertExists()
                onNodeWithTag("quick-run-cancel").performClick()
                onNodeWithTag("quick-run-manager").assertExists()
                onNodeWithTag("quick-run-manager-add").performClick()
                onNodeWithTag("quick-run-name").assertExists()
                assertEquals(QuickRunDialogRequest.Add, harness.panel.dialogRequest)
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `run menu picks start through the header and unknown ids are dropped`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("server", "Server", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition { harness.quickRunStore.state.value.items == listOf(quickRun) }
            var showPanelCalls = 0

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = { showPanelCalls++ })
                    }
                }

                harness.panel.requestStart("missing")
                waitForIdle()
                assertEquals(null, harness.panel.startRequest)
                assertEquals(0, showPanelCalls)
                assertTrue(harness.panel.sessions.isEmpty())

                harness.panel.requestStart("server")
                waitUntil(timeoutMillis = 20_000) { harness.panel.sessions.singleOrNull()?.quickRun?.id == "server" }
                assertEquals(null, harness.panel.startRequest)
                assertEquals("server", harness.panel.selectedSessionId)
                assertEquals(1, showPanelCalls)
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `leaving the header dismisses a pending quick run dialog`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `running a target shows Quick Runs and Save as keeps the running session`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunControlTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val app = writeJavaApp(harness.root)
            var showPanelCalls = 0

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        Column {
                            quickRunControl(harness.panel, onShowQuickRuns = { showPanelCalls++ })
                            quickRunsHeader(harness.panel, Color.BLACK, Color.WHITE, onClose = {})
                        }
                    }
                }

                harness.panel.requestRunTarget(app, offset = null)
                waitUntil(timeoutMillis = 20_000) { harness.panel.sessions.singleOrNull()?.status == QuickRunStatus.Running }
                val session = harness.panel.sessions.single()
                assertEquals(1, showPanelCalls)
                assertEquals(setOf(session.quickRun.id), harness.panel.transientSessionIds)

                onNodeWithTag("quick-run-save-as").performClick()
                onNodeWithTag("quick-run-name").assert(hasText("App"))
                onNodeWithTag("quick-run-save").performClick()
                waitUntil(timeoutMillis = 20_000) { harness.panel.transientSessionIds.isEmpty() }

                val saved = harness.quickRunStore.state.value.items.single()
                assertEquals("App", saved.name)
                assertSame(session, harness.panel.sessions.single())
                assertEquals(saved.id, harness.panel.selectedSessionId)
                onNodeWithTag("quick-run-save-as").assertDoesNotExist()
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }
}
