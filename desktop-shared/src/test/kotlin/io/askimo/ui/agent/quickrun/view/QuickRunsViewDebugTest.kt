/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.askimo.core.run.RunUnavailable
import io.askimo.ui.agent.quickrun.state.FakeRunSupport
import io.askimo.ui.agent.quickrun.state.QuickRunStartRequest
import io.askimo.ui.agent.quickrun.state.fakeTargetPlanner
import io.askimo.ui.agent.quickrun.state.writeJavaApp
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
class QuickRunsViewDebugTest {

    @Test
    fun `a debug tab is marked with a bug and can't be saved as a Quick Run`(@TempDir tempDir: Path) = runBlocking {
        val harness = newQuickRunHarness(tempDir, this@QuickRunsViewDebugTest)
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val app = writeJavaApp(harness.root)
            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null)).join()
            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null, isDebug = true)).join()
            val (run, debug) = harness.panel.sessions.map { it.quickRun.id }.partition { it.startsWith("run-") }.let { it.first.single() to it.second.single() }

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunsHeader(state = harness.panel, backgroundColor = Color.BLACK, foregroundColor = Color.WHITE, onClose = {})
                    }
                }
                waitForIdle()
                assertEquals(1, count("quick-run-debug-icon"))

                harness.panel.selectSession(run)
                waitForIdle()
                assertEquals(1, count("quick-run-save-as"))

                harness.panel.selectSession(debug)
                waitForIdle()
                assertEquals(0, count("quick-run-save-as"))
                onNodeWithTag("quick-run-restart").assertExists()
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    @Test
    fun `a session with detail shows it beside its output, and the handle resizes it`(@TempDir tempDir: Path) = runBlocking {
        // Both runs fail in their tabs, so the sessions have no terminal; the Swing terminal can't be hosted by these tests.
        val support = FakeRunSupport().apply { unavailable = RunUnavailable("run.unavailable.jvm.androidApp") }
        val harness = newQuickRunHarness(tempDir, this@QuickRunsViewDebugTest, targetPlanner = fakeTargetPlanner(support))
        try {
            awaitCondition { harness.quickRunStore.isReady.value && harness.panel.activeWorkspaceContext != null }
            val app = writeJavaApp(harness.root)
            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null)).join()
            harness.panel.runTarget(QuickRunStartRequest.Target(app, offset = null, isDebug = true)).join()
            val debug = harness.panel.sessions.single { it.quickRun.id.startsWith("debug-") }.quickRun.id
            val run = harness.panel.sessions.single { it.quickRun.id.startsWith("run-") }.quickRun.id

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        quickRunsView(
                            state = harness.panel,
                            backgroundColor = Color.BLACK,
                            foregroundColor = Color.WHITE,
                            onClose = {},
                            hasSessionDetail = { it == debug },
                            sessionDetail = { Box(Modifier.fillMaxSize().testTag("session-detail")) },
                        )
                    }
                }
                waitForIdle()
                harness.panel.selectSession(debug)
                waitForIdle()
                onNodeWithTag("quick-run-output").assertExists()
                onNodeWithTag("quick-run-split-handle").assertExists()
                val before = onNodeWithTag("session-detail").getUnclippedBoundsInRoot().width
                assertEquals(520.dp, before)

                onNodeWithTag("quick-run-split-handle").performTouchInput {
                    swipe(start = center, end = center + Offset(-80f, 0f), durationMillis = 200)
                }
                waitForIdle()
                val wider = onNodeWithTag("session-detail").getUnclippedBoundsInRoot().width
                assertTrue(wider > before, "dragging the handle left widens the detail: $before then $wider")

                onNodeWithTag("quick-run-split-handle").performTouchInput {
                    swipe(start = center, end = center + Offset(5_000f, 0f), durationMillis = 200)
                }
                waitForIdle()
                assertEquals(280.dp, onNodeWithTag("session-detail").getUnclippedBoundsInRoot().width)

                harness.panel.selectSession(run)
                waitForIdle()
                assertEquals(0, count("session-detail"))
                assertEquals(0, count("quick-run-split-handle"))
                onNodeWithTag("quick-run-output").assertExists()
            }
        } finally {
            closeQuickRunHarness(harness)
        }
    }

    private fun ComposeUiTest.count(tag: String): Int = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
}
