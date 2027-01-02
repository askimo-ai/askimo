/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.quickrun.model.QuickRun
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.view.awaitCondition
import io.askimo.ui.agent.quickrun.view.closeQuickRunHarness
import io.askimo.ui.agent.quickrun.view.longRunningCommand
import io.askimo.ui.agent.quickrun.view.newQuickRunHarness
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.terminal.TerminalPanelTool
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import androidx.compose.ui.graphics.Color as ComposeColor

@OptIn(ExperimentalTestApi::class)
class BottomPanelToolRailTest {

    @Test
    fun `tool rail is hidden without quick run state and switches tools with a running badge`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@BottomPanelToolRailTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            harness.quickRunStore.save(listOf(QuickRun("server", "Server", longRunningCommand())))
            awaitCondition {
                harness.quickRunStore.isReady.value &&
                    harness.panel.activeWorkspaceContext != null &&
                    harness.quickRunStore.state.value.items.isNotEmpty()
            }
            harness.panel.startAndJoin("server")
            awaitCondition { harness.panel.runningCount == 1 }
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
                val railBounds = onNodeWithTag("bottom-panel-tool-rail").getUnclippedBoundsInRoot()
                assertEquals(COLLAPSED_NAVIGATION_SIDEBAR_WIDTH, railBounds.right - railBounds.left)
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
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `tool rail icons show tooltips with the tool names`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@BottomPanelToolRailTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }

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
            closeQuickRunHarness(harness)
        }
    }

    private class RailHost {
        var panel by mutableStateOf<QuickRunPanelState?>(null)
        var selectedTool by mutableStateOf(TerminalPanelTool.TERMINAL)
    }
}
