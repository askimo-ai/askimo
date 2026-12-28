/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.state.QuickRunStatus
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class QuickRunsViewTest {

    @Test
    fun `empty quick runs view starts a configured quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunsViewTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition {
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `no configured quick runs shows the empty message and no add controls`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunsViewTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `without a workspace the view asks to open one instead of loading forever`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunsViewTest, withWorkspace = false)
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunsView(
                            state = harness.panel,
                            backgroundColor = Color.BLACK,
                            foregroundColor = Color.WHITE,
                            onClose = {},
                        )
                    }
                }
                onNodeWithText("Open a workspace to use Quick Runs").assertExists()
                onNodeWithTag("quick-run-run-menu").assertIsNotEnabled()
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `header tabs hold the sessions and the plus menu only runs saved quick runs`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunsViewTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRuns = listOf(
                QuickRun("server", "Server", longRunningCommand()),
                QuickRun("tests", "Tests", longRunningCommand()),
            )
            harness.quickRunStore.save(quickRuns)
            awaitCondition { harness.quickRunStore.state.value.items == quickRuns }
            harness.panel.startAndJoin("server")
            awaitCondition { harness.panel.runningCount == 1 }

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
            closeQuickRunHarness(harness)
        }
    }
}
