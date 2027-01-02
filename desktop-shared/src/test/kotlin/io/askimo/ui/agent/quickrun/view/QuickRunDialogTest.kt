/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.ui.agent.quickrun.model.EnvVar
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.state.QuickRunStatus
import io.askimo.ui.common.terminal.TerminalFreeze
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AskimoWindowId
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class QuickRunDialogTest {

    @Test
    fun `quick run dialog validates directory and environment rows before save and run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunDialogTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `environment table edits variables and writes them back to the text field`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunDialogTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `edit dialog confirms before deleting quick run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunDialogTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition { harness.quickRunStore.state.value.items == listOf(quickRun) }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `canceling delete returns to edited form but direct delete cancel closes dialog`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunDialogTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", "echo")
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition { harness.quickRunStore.state.value.items == listOf(quickRun) }
            harness.panel.requestEditQuickRun(quickRun.id)

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-name").performTextClearance()
                onNodeWithTag("quick-run-name").performTextInput("Changed")
                onNodeWithTag("quick-run-delete").performClick()
                onNodeWithTag("quick-run-cancel-delete").performClick()
                onNodeWithTag("quick-run-name").assert(hasText("Changed"))
                assertEquals(listOf(quickRun), harness.quickRunStore.state.value.items)

                onNodeWithTag("quick-run-cancel").performClick()
                harness.panel.requestDeleteQuickRun(quickRun.id)
                onNodeWithTag("quick-run-cancel-delete").performClick()
                waitForIdle()
                assertEquals(null, harness.panel.dialogRequest)
                assertEquals(listOf(quickRun), harness.quickRunStore.state.value.items)
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `duplicate name prevents saving until changed`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunDialogTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", "echo")
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition { harness.quickRunStore.state.value.items == listOf(quickRun) }
            harness.panel.requestAddQuickRun()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-name").performTextInput(" build ")
                onNodeWithTag("quick-run-command").performTextInput("echo")
                onNodeWithText("Names must be unique within the workspace.").assertExists()
                onNodeWithTag("quick-run-save").assertIsNotEnabled()
                onNodeWithTag("quick-run-name").performTextClearance()
                onNodeWithTag("quick-run-name").performTextInput("Test")
                onNodeWithTag("quick-run-save").performClick()
                waitUntil(timeoutMillis = 5_000) { harness.quickRunStore.state.value.items.size == 2 }
                assertEquals(listOf("Build", "Test"), harness.quickRunStore.state.value.items.map { it.name })
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `close button dismisses the add dialog and the delete confirmation`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunDialogTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val quickRun = QuickRun("build", "Build", longRunningCommand())
            harness.quickRunStore.save(listOf(quickRun))
            awaitCondition { harness.quickRunStore.state.value.items == listOf(quickRun) }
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `quick run dialog freezes the terminal while it is shown`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunDialogTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.panel.requestAddQuickRun()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunControl(harness.panel, onShowQuickRuns = {})
                    }
                }

                onNodeWithTag("quick-run-name").assertExists()
                assertTrue(TerminalFreeze.isActive(AskimoWindowId.Main), "the Swing terminal would paint over the dialog")

                onNodeWithTag("quick-run-cancel").performClick()
                waitForIdle()
                assertFalse(TerminalFreeze.isActive(AskimoWindowId.Main))
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }
}
