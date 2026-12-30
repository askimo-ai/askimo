/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import io.askimo.core.language.CodeLanguage
import io.askimo.core.run.RunTarget
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.StandardKeyModifierScheme
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorRunTest {

    @Test
    fun `the context menu runs the target in a file with a build, and has no Run where running isn't offered`(@TempDir root: Path) {
        Files.writeString(root.resolve("build.gradle"), "")
        val app = root.resolve("src/main/java/demo/App.java")
        Files.createDirectories(app.parent)
        val text = "package demo;\n\npublic class App {\n    public static void main(String[] args) {\n    }\n}\n"
        Files.writeString(app, text)
        val session = AgentWorkspaceDocumentSessions.get(app.toString())
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            val runs = mutableListOf<File>()
            val onRun: (File, Int?) -> Unit = { file, _ -> runs += file }
            var canRun by mutableStateOf(true)
            var detected by mutableStateOf(emptyList<RunTarget>())
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = app.toString(),
                            displayName = "App.java",
                            session = session,
                            onRunTarget = onRun.takeIf { canRun },
                        )
                        // The menu reads targets when it opens, and detection waits for typing to pause.
                        detected = rememberRunTargets(app.toString(), text, CodeLanguage.JAVA, isEnabled = true)
                    }
                }
                waitUntil(timeoutMillis = 10_000) { detected.isNotEmpty() }
                waitForIdle()
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Run \"App\"").performClick()
                assertEquals(listOf(app.toFile()), runs)

                canRun = false
                waitForIdle()
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Copy Path").assertExists()
                assertFalse(exists(hasText("Run \"App\"")))
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(app.toString())
        }
    }

    @Test
    fun `Run at Caret runs the target under the caret, which the cursor reports`(@TempDir root: Path) {
        Files.writeString(root.resolve("build.gradle"), "")
        val test = root.resolve("src/test/java/demo/AppTest.java")
        Files.createDirectories(test.parent)
        val text = "package demo;\n\nimport org.junit.jupiter.api.Test;\n\nclass AppTest {\n    @Test\n    void works() {\n    }\n}\n"
        Files.writeString(test, text)
        val session = AgentWorkspaceDocumentSessions.get(test.toString())
        val originalScheme = KeyMapManager.modifierScheme
        KeyMapManager.modifierScheme = StandardKeyModifierScheme
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            val runs = mutableListOf<Pair<File, Int?>>()
            val onRun: (File, Int?) -> Unit = { file, offset -> runs += file to offset }
            var canRun by mutableStateOf(true)
            var cursor by mutableStateOf<AgentEditorCursor?>(null)
            val inMethod = text.indexOf("works")
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = test.toString(),
                            displayName = "AppTest.java",
                            session = session,
                            onCursorChange = { cursor = it },
                            onRunTarget = onRun.takeIf { canRun },
                        )
                    }
                }
                waitUntil(timeoutMillis = 10_000) { cursor?.runTarget != null }
                assertEquals("AppTest", cursor?.runTarget?.displayName)

                val editor = onNodeWithTag("agent-editor-text")
                editor.requestFocus()
                editor.performTextInputSelection(TextRange(inMethod))
                waitUntil(timeoutMillis = 5_000) { cursor?.runTarget?.displayName == "AppTest.works" }
                editor.performKeyInput { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } } }
                assertEquals(listOf(test.toFile() to inMethod), runs)
                assertEquals(inMethod, cursor?.offset)

                canRun = false
                waitUntil(timeoutMillis = 5_000) { cursor?.runTarget == null }
                editor.performKeyInput { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } } }
                assertEquals(1, runs.size)
            }
        } finally {
            KeyMapManager.modifierScheme = originalScheme
            AgentWorkspaceDocumentSessions.remove(test.toString())
        }
    }

    private fun ComposeUiTest.exists(matcher: SemanticsMatcher): Boolean = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
}
