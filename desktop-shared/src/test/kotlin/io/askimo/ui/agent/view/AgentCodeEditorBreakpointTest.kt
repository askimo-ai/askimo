/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.InspectableValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseInjectionScope
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import io.askimo.core.db.DatabaseManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.debug.model.BREAKPOINT_MAX_COUNT
import io.askimo.ui.agent.debug.model.BreakpointEntry
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.view.BREAKPOINT_GUTTER_HAND_TEST_TAG
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorBreakpointTest {

    @Test
    fun `a click in the gutter toggles a breakpoint and draws it`(@TempDir root: Path) = runBlocking {
        val setup = Setup(root)
        try {
            val app = setup.write("src/App.java", "class App {\n    void run() {\n    }\n}\n")
            var dot = Color.Unspecified

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        dot = AppColors.breakpointColor()
                        agentCodeEditor(path = app.toString(), displayName = "App.java", session = setup.session(app), breakpointStore = setup.store)
                    }
                }
                waitForIdle()
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG)
                gutter.performMouseInput { click(Offset(width - 4f, firstLineY())) }
                waitForIdle()
                assertEquals(listOf(1), setup.lines())
                assertTrue(gutter.captureToImage().containsColor(dot), "expected a breakpoint dot")

                gutter.performMouseInput { click(Offset(width - 4f, firstLineY())) }
                waitForIdle()
                assertEquals(emptyList<Int>(), setup.lines())
                assertFalse(gutter.captureToImage().containsColor(dot), "expected the dot to be gone")
            }
        } finally {
            setup.close()
        }
    }

    @Test
    fun `the context menu toggles a breakpoint, and a line added above keeps it on its statement`(@TempDir root: Path) = runBlocking {
        val setup = Setup(root)
        try {
            val app = setup.write("src/App.java", "class App {\n    void run() {\n    }\n}\n")

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(path = app.toString(), displayName = "App.java", session = setup.session(app), breakpointStore = setup.store)
                    }
                }
                waitForIdle()
                val editor = onNodeWithTag("agent-editor-text")
                editor.performMouseInput { rightClick() }
                onNodeWithText("Toggle Breakpoint").performClick()
                waitForIdle()
                assertEquals(listOf(1), setup.lines())

                editor.requestFocus()
                editor.performTextInputSelection(TextRange(0))
                editor.performTextInput("// note\n")
                waitUntil(timeoutMillis = 5_000) { setup.lines() == listOf(2) }
            }
        } finally {
            setup.close()
        }
    }

    @Test
    fun `the context menu turns a breakpoint off, which draws it gray instead of red, and on again`(@TempDir root: Path) = runBlocking {
        val setup = Setup(root)
        try {
            val app = setup.write("src/App.java", "class App {\n    void run() {\n    }\n}\n")
            setup.store.toggle(app.toFile(), 1)
            var red = Color.Unspecified

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        red = AppColors.breakpointColor()
                        agentCodeEditor(path = app.toString(), displayName = "App.java", session = setup.session(app), breakpointStore = setup.store)
                    }
                }
                waitForIdle()
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG)
                val editor = onNodeWithTag("agent-editor-text")
                assertFalse(exists(hasText("Enable Breakpoint")))

                editor.performMouseInput { rightClick() }
                onNodeWithText("Disable Breakpoint").performClick()
                waitForIdle()
                assertEquals(emptyList<Int>(), setup.lines())
                assertEquals(listOf(false), setup.store.entries.value.map { it.isEnabled })
                val disabled = gutter.captureToImage()
                assertFalse(disabled.containsColor(red), "expected no red dot")

                editor.performMouseInput { rightClick() }
                onNodeWithText("Enable Breakpoint").performClick()
                waitForIdle()
                assertEquals(listOf(1), setup.lines())
                assertTrue(gutter.captureToImage().containsColor(red), "expected the red dot back")

                editor.performMouseInput { rightClick() }
                onNodeWithText("Toggle Breakpoint").performClick()
                waitForIdle()
                assertEquals(emptyList<BreakpointEntry>(), setup.store.entries.value)
                assertFalse(disabled.toPixelMap().buffer.contentEquals(gutter.captureToImage().toPixelMap().buffer), "expected a gray dot")
            }
        } finally {
            setup.close()
        }
    }

    @Test
    fun `a file that cannot be debugged has no breakpoints to click or toggle`(@TempDir root: Path) = runBlocking {
        val setup = Setup(root)
        try {
            val notes = setup.write("notes.txt", "one\ntwo\n")

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(path = notes.toString(), displayName = "notes.txt", session = setup.session(notes), breakpointStore = setup.store)
                    }
                }
                waitForIdle()
                onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).performMouseInput { click(Offset(width - 4f, firstLineY())) }
                waitForIdle()
                assertEquals(emptyList<Int>(), setup.lines())
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Copy Path").assertExists()
                assertFalse(exists(hasText("Toggle Breakpoint")))
            }
        } finally {
            setup.close()
        }
    }

    @Test
    fun `a click past the limit says so`(@TempDir root: Path) = runBlocking {
        val setup = Setup(root)
        try {
            val app = setup.write("src/App.java", "class App {\n}\n")
            for (line in 1..BREAKPOINT_MAX_COUNT) setup.store.toggle(app.toFile(), line + 10)

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(path = app.toString(), displayName = "App.java", session = setup.session(app), breakpointStore = setup.store)
                    }
                }
                waitForIdle()
                onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).performMouseInput { click(Offset(width - 4f, firstLineY())) }
                onNodeWithText("200", substring = true).assertExists()
                assertEquals(BREAKPOINT_MAX_COUNT, setup.lines().size)
            }
        } finally {
            setup.close()
        }
    }

    @Test
    fun `the pointer is a hand over a line number that a click toggles, and not over the fold arrows`(@TempDir root: Path) = runBlocking {
        val setup = Setup(root)
        try {
            val app = setup.write("src/App.java", "class App {\n    void run() {\n    }\n}\n")

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(path = app.toString(), displayName = "App.java", session = setup.session(app), breakpointStore = setup.store)
                    }
                }
                waitForIdle()
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG)
                val hand = hasTestTag(BREAKPOINT_GUTTER_HAND_TEST_TAG)
                assertFalse(exists(hand))

                gutter.performMouseInput { moveTo(Offset(width - 4f, firstLineY())) }
                waitForIdle()
                val modifiers = onNode(hand, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier }
                assertTrue(modifiers.any { it.isHoverIcon(PointerIcon.Hand) }, "expected the hand pointer: $modifiers")

                // The fold arrows sit left of the line numbers.
                gutter.performMouseInput { moveTo(Offset(1f, firstLineY())) }
                waitForIdle()
                assertFalse(exists(hand))
            }
        } finally {
            setup.close()
        }
    }

    private fun Modifier.isHoverIcon(icon: PointerIcon): Boolean {
        val inspectable = this as? InspectableValue ?: return false
        return inspectable.nameFallback == "pointerHoverIcon" && inspectable.inspectableElements.any { it.name == "icon" && it.value == icon }
    }

    private fun MouseInjectionScope.firstLineY() = with(density) { 12.dp.toPx() }

    private fun ComposeUiTest.exists(matcher: SemanticsMatcher): Boolean = onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ImageBitmap.containsColor(color: Color): Boolean {
        val pixels = toPixelMap()
        for (y in 0 until height) for (x in 0 until width) if (pixels[x, y].isNear(color)) return true
        return false
    }

    private fun Color.isNear(other: Color) = abs(red - other.red) < 0.02f && abs(green - other.green) < 0.02f && abs(blue - other.blue) < 0.02f

    private class Setup(private val root: Path) {
        private val databaseManager = DatabaseManager.getInMemoryTestInstance(this)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val opened = mutableListOf<String>()
        val store: BreakpointStore

        init {
            val workspace = databaseManager.getWorkspaceRepository().upsertByPath(root.toFile().canonicalFile)
            store = BreakpointStore(WorkspaceStateStore(databaseManager.getAgentWorkspaceStateRepository()), MutableStateFlow(workspace), scope)
            runBlocking { withTimeout(5_000) { store.isReady.first { it } } }
        }

        fun write(relative: String, text: String): Path {
            val file = root.toFile().canonicalFile.toPath().resolve(relative)
            Files.createDirectories(file.parent)
            Files.writeString(file, text)
            return file
        }

        fun session(file: Path) = AgentWorkspaceDocumentSessions.get(file.toString()).also {
            opened += file.toString()
            runBlocking { withTimeout(10_000) { it.state.first { state -> state.isLoaded } } }
        }

        fun lines(): List<Int> = store.breakpoints.value.map { it.line }

        fun close() {
            opened.forEach { AgentWorkspaceDocumentSessions.remove(it) }
            scope.cancel()
            databaseManager.close()
        }
    }
}
