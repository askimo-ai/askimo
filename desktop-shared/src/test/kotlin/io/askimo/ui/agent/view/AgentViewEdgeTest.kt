/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.service.WorkspaceService
import io.askimo.core.db.DatabaseManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.state.AgentHostStart
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.workspace.ActiveWorkspace
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Path
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentViewEdgeTest {

    @BeforeEach
    fun openDatabaseInTestHome() {
        DatabaseManager.reset()
        startKoin {
            modules(module { single { WorkspaceService(DatabaseManager.getInstance().getWorkspaceRepository()) } })
        }
    }

    @AfterEach
    fun closeDatabase() {
        stopKoin()
        DatabaseManager.reset()
    }

    @Test
    fun `the agent view draws no vertical line on its left edge, the sidebar has its own`(@TempDir root: Path) {
        listOf(false, true).forEach { isDark ->
            val workspace = Workspace(name = "edge-test", path = root.toString())

            runComposeUiTest {
                setContent {
                    askimoTheme(if (isDark) darkColorScheme() else lightColorScheme(), FontSettings()) {
                        Box(Modifier.testTag(VIEW).size(1200.dp, 800.dp)) {
                            agentsView(ActiveWorkspace(workspace), start = AgentHostStart.Open(workspace))
                        }
                    }
                }
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("edge-test").fetchSemanticsNodes().isNotEmpty()
                }
                val pixels = onNodeWithTag(VIEW).captureToImage().toPixelMap()
                val theme = if (isDark) "dark" else "light"
                // Horizontal dividers reach the edge too, so compare the edge with the pixels just inside it.
                (0 until pixels.height step 5).forEach { y ->
                    assertTrue(
                        pixels[0, y].isCloseTo(pixels[3, y]),
                        "left edge at y=$y, $theme theme: ${pixels[0, y]} next to ${pixels[3, y]}",
                    )
                }
            }
        }
    }

    @Test
    fun `an externally owned panel layout keeps chat maximized across agent view navigation`(@TempDir root: Path) {
        val workspace = Workspace(name = "navigation-test", path = root.toString())
        val panels = AgentPanelLayout(true, true, workspacePanelWidth = 300.dp, chatPanelWidth = 400.dp)

        runComposeUiTest {
            val isAgentViewVisible = mutableStateOf(true)
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    if (isAgentViewVisible.value) {
                        agentsView(
                            activeWorkspace = ActiveWorkspace(workspace),
                            start = AgentHostStart.Open(workspace),
                            panelLayoutState = panels,
                        )
                    } else {
                        Text("Settings")
                    }
                }
            }
            waitUntil(timeoutMillis = 10_000) {
                onAllNodesWithText("Agents").fetchSemanticsNodes().isNotEmpty()
            }
            runOnIdle { panels.toggleChatMaximized() }
            onNodeWithContentDescription("Restore chat panel size").assertExists()

            runOnIdle { isAgentViewVisible.value = false }
            onNodeWithText("Settings").assertExists()
            runOnIdle { isAgentViewVisible.value = true }
            waitUntil(timeoutMillis = 10_000) {
                onAllNodesWithContentDescription("Restore chat panel size").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    private fun Color.isCloseTo(other: Color) = abs(red - other.red) < TOLERANCE && abs(green - other.green) < TOLERANCE && abs(blue - other.blue) < TOLERANCE

    private companion object {
        const val VIEW = "agent-view"
        const val TOLERANCE = 0.01f
    }
}
