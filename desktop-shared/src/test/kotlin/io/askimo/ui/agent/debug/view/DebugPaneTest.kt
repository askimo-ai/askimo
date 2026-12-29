/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.debug.DebugFrame
import io.askimo.core.debug.DebugState
import io.askimo.core.debug.DebugVariable
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.debug.state.DebugRun
import io.askimo.ui.agent.debug.state.FakeDebugSession
import io.askimo.ui.agent.debug.state.paused
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class DebugPaneTest {

    private val file = Path.of("/workspace/src/App.java")

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    @Test
    fun `the controls work only while the program is stopped, and each says what the run stands at otherwise`() {
        val session = FakeDebugSession()
        val run = DebugRun("debug-a", session)
        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { debugPane(run) } }
            waitForIdle()
            onNodeWithText(text("debug.pane.connecting")).assertExists()
            listOf(DEBUG_RESUME_TEST_TAG, DEBUG_STEP_OVER_TEST_TAG, DEBUG_STEP_INTO_TEST_TAG, DEBUG_STEP_OUT_TEST_TAG).forEach {
                onNodeWithTag(it).assertIsNotEnabled()
            }

            session.show(DebugState.Running)
            waitForIdle()
            onNodeWithText(text("debug.pane.running")).assertExists()
            onNodeWithTag(DEBUG_RESUME_TEST_TAG).assertIsNotEnabled()

            session.show(paused(file, 5))
            waitForIdle()
            listOf(DEBUG_RESUME_TEST_TAG, DEBUG_STEP_OVER_TEST_TAG, DEBUG_STEP_INTO_TEST_TAG, DEBUG_STEP_OUT_TEST_TAG).forEach {
                onNodeWithTag(it).assertIsEnabled().performClick()
            }
            assertEquals(listOf("resume", "stepOver", "stepInto", "stepOut"), session.commands.toList())

            session.show(DebugState.Ended("done"))
            waitForIdle()
            onNodeWithText(text("debug.pane.ended")).assertExists()
            onNodeWithTag(DEBUG_RESUME_TEST_TAG).assertIsNotEnabled()
        }
    }

    @Test
    fun `a run that exited before the debugger connected says so`() {
        val session = FakeDebugSession()
        val run = DebugRun("debug-a", session)
        run.hasExitedEarly = true
        session.show(DebugState.Ended(null))
        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { debugPane(run) } }
            waitForIdle()

            onNodeWithText(text("debug.pane.exitedEarly")).assertExists()
        }
    }

    @Test
    fun `the call stack picks a frame, and a frame without source can't be picked`() {
        val session = FakeDebugSession()
        val run = DebugRun("debug-a", session)
        val frames = listOf(
            DebugFrame("run", "demo.App", file, 9),
            DebugFrame("main", "demo.App", file, 5),
            DebugFrame("add", "java.util.ArrayList", null, -1),
        )
        session.show(paused(file, 9, frames = frames))
        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { debugPane(run) } }
            waitForIdle()
            onNodeWithText("App.run").assertExists()
            onNodeWithText("App.java:9").assertExists()
            onNodeWithText("ArrayList.add").assertExists()
            onNodeWithText("java.util").assertExists()

            onNodeWithTag(debugFrameTestTag(1)).performClick()
            onNodeWithText("ArrayList.add").performClick()

            assertEquals(listOf("selectFrame:1"), session.commands.toList())
        }
    }

    @Test
    fun `variables expand on a click, fetch their children once, and warn when compiled without names`() {
        val session = FakeDebugSession()
        val run = DebugRun("debug-a", session)
        val list = DebugVariable("list", "java.util.ArrayList", "ArrayList (id=1)", hasChildren = true, id = 10)
        val count = DebugVariable("count", "int", "3", hasChildren = false, id = 11)
        session.children[10] = listOf(DebugVariable("[0]", "java.lang.String", "\"a\"", hasChildren = false, id = 12))
        session.show(paused(file, 5, variables = listOf(list, count)))
        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { debugPane(run) } }
            waitForIdle()
            onNodeWithText("list = ArrayList (id=1)").assertExists()
            onNodeWithText("count = 3").assertExists()
            onNodeWithTag(debugVariableTestTag(12)).assertDoesNotExist()

            onNodeWithTag(debugVariableTestTag(10)).performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagCount(debugVariableTestTag(12)) == 1 }
            onNodeWithText("[0] = \"a\"").assertExists()

            onNodeWithTag(debugVariableTestTag(10)).performClick()
            waitForIdle()
            onNodeWithTag(debugVariableTestTag(12)).assertDoesNotExist()
            onNodeWithTag(debugVariableTestTag(10)).performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTagCount(debugVariableTestTag(12)) == 1 }
            onNodeWithTag(debugVariableTestTag(11)).performClick()
            assertEquals(listOf("expand:10"), session.commands.toList())

            session.show(paused(file, 5, stop = 2, variables = listOf(count), hasVariableInfo = false))
            waitForIdle()
            onNodeWithText(text("debug.pane.noVariableInfo")).assertExists()
        }
    }

    private fun ComposeUiTest.onAllNodesWithTagCount(tag: String): Int = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size
}
