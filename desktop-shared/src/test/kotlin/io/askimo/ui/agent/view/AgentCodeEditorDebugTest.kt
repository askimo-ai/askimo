/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunTarget
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorDebugTest {

    @Test
    fun `the line a program is stopped on gets a highlighted row and a gutter arrow`(@TempDir root: Path) {
        val app = root.resolve("App.java")
        Files.writeString(app, (1..8).joinToString("\n") { "// line $it" } + "\n")
        val session = AgentWorkspaceDocumentSessions.get(app.toString())
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            val point = MutableStateFlow<ExecutionPoint?>(null)
            var arrow = Color.Unspecified
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        arrow = AppColors.executionArrowColor()
                        agentCodeEditor(path = app.toString(), displayName = "App.java", session = session, executionPoint = point)
                    }
                }
                waitForIdle()
                val text = onNodeWithTag("agent-editor-text")
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG)
                val plainText = text.captureToImage()
                assertFalse(gutter.captureToImage().containsColor(arrow), "no arrow without a stop")

                point.value = ExecutionPoint("debug-a", app, line = 3, revision = 1)
                waitForIdle()
                assertTrue(gutter.captureToImage().containsColor(arrow), "expected the arrow")
                val third = requireNotNull(plainText.changedRows(text.captureToImage())) { "expected a highlighted row" }

                point.value = ExecutionPoint("debug-a", app, line = 6, revision = 2)
                waitForIdle()
                val sixth = requireNotNull(plainText.changedRows(text.captureToImage())) { "expected the highlight to move" }
                assertTrue(sixth.first > third.last, "the highlight moves down with the line: $third then $sixth")
                assertEquals(third.last - third.first, sixth.last - sixth.first)

                point.value = ExecutionPoint("debug-a", root.resolve("Other.java"), line = 3, revision = 3)
                waitForIdle()
                assertNull(plainText.changedRows(text.captureToImage()))
                assertFalse(gutter.captureToImage().containsColor(arrow), "no arrow for a stop in another file")

                point.value = null
                waitForIdle()
                assertNull(plainText.changedRows(text.captureToImage()))
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(app.toString())
        }
    }

    @Test
    fun `the context menu debugs a Java target, and is without Debug when the host offers none`(@TempDir root: Path) {
        Files.writeString(root.resolve("build.gradle"), "")
        val java = root.resolve("src/main/java/demo/App.java")
        Files.createDirectories(java.parent)
        val text = "package demo;\n\npublic class App {\n    public static void main(String[] args) {\n    }\n}\n"
        Files.writeString(java, text)
        val session = AgentWorkspaceDocumentSessions.get(java.toString())
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            val debugs = mutableListOf<File>()
            var canDebug by mutableStateOf(true)
            var detected by mutableStateOf(emptyList<RunTarget>())
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = java.toString(),
                            displayName = "App.java",
                            session = session,
                            onRunTarget = { _, _ -> },
                            onDebugTarget = { file: File, _: Int? -> debugs += file }.takeIf { canDebug },
                        )
                        detected = rememberRunTargets(java.toString(), text, CodeLanguage.JAVA, isEnabled = true)
                    }
                }
                waitUntil(timeoutMillis = 10_000) { detected.isNotEmpty() }
                waitForIdle()
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Debug \"App\"").performClick()
                assertEquals(listOf(java.toFile()), debugs)

                canDebug = false
                waitForIdle()
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Run \"App\"").assertExists()
                assertFalse(exists(hasText("Debug \"App\"")))
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(java.toString())
        }
    }

    @Test
    fun `the context menu debugs a Kotlin target`(@TempDir root: Path) {
        Files.writeString(root.resolve("build.gradle"), "")
        val kotlin = root.resolve("src/main/kotlin/demo/App.kt")
        Files.createDirectories(kotlin.parent)
        val text = "package demo\n\nfun main() {\n}\n"
        Files.writeString(kotlin, text)
        val session = AgentWorkspaceDocumentSessions.get(kotlin.toString())
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            val debugs = mutableListOf<File>()
            var detected by mutableStateOf(emptyList<RunTarget>())
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = kotlin.toString(),
                            displayName = "App.kt",
                            session = session,
                            onRunTarget = { _, _ -> },
                            onDebugTarget = { file: File, _: Int? -> debugs += file },
                        )
                        detected = rememberRunTargets(kotlin.toString(), text, CodeLanguage.KOTLIN, isEnabled = true)
                    }
                }
                waitUntil(timeoutMillis = 10_000) { detected.isNotEmpty() }
                waitForIdle()
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Run \"", substring = true).assertExists()
                onNodeWithText("Debug \"", substring = true).performClick()
                assertEquals(listOf(kotlin.toFile()), debugs)
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(kotlin.toString())
        }
    }

    private fun ComposeUiTest.exists(matcher: SemanticsMatcher): Boolean = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun ImageBitmap.containsColor(color: Color): Boolean {
        val pixels = toPixelMap()
        for (y in 0 until height) for (x in 0 until width) if (pixels[x, y].isNear(color)) return true
        return false
    }

    /** The rows where [other] differs from this image along its right edge, which no text reaches; null when none. */
    private fun ImageBitmap.changedRows(other: ImageBitmap): IntRange? {
        val before = toPixelMap()
        val after = other.toPixelMap()
        val x = width - 2
        val rows = (0 until minOf(height, other.height)).filter { !before[x, it].isNear(after[x, it]) }
        return rows.takeIf { it.isNotEmpty() }?.let { it.first()..it.last() }
    }

    private fun Color.isNear(other: Color) = abs(red - other.red) < 0.01f && abs(green - other.green) < 0.01f && abs(blue - other.blue) < 0.01f
}
