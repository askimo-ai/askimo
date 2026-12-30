/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import io.askimo.core.language.CodeLanguage
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSession
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.format.model.FormatResult
import io.askimo.ui.agent.format.model.formatDocument
import io.askimo.ui.agent.model.AgentWorkspaceTabs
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
import java.awt.Canvas
import java.nio.file.Files
import java.nio.file.Path
import java.awt.event.KeyEvent as AwtKeyEvent

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorFormatTest {

    @Test
    fun `the context menu formats JSON and only offers Format Document where a formatter exists`(@TempDir root: Path) {
        val original = "{\"a\":[1,2],\"b\":{}}\n"
        val json = root.resolve("data.json")
        val python = root.resolve("script.py")
        Files.writeString(json, original)
        Files.writeString(python, "print(1)\n")
        withSessions(json, python) { (jsonSession, pythonSession) ->
            var shown by mutableStateOf(json)
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = shown.toString(),
                            displayName = shown.fileName.toString(),
                            session = if (shown == json) jsonSession else pythonSession,
                        )
                    }
                }
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Format Document").performClick()
                waitUntil(timeoutMillis = 5_000) { jsonSession.state.value.text == formatted(original) }

                shown = python
                waitForIdle()
                onNodeWithTag("agent-editor-text").performMouseInput { rightClick() }
                onNodeWithText("Copy Path").assertExists()
                assertFalse(exists(hasText("Format Document")))
            }
        }
    }

    @Test
    fun `Shift+Alt+F and the menu request format, and one undo restores the text`(@TempDir root: Path) {
        val original = "{\"a\":1}\n"
        val file = root.resolve("data.json")
        Files.writeString(file, original)
        withSessions(file) { (session) ->
            var request by mutableStateOf<Long?>(null)
            val handled = mutableListOf<Long>()
            fun text() = session.state.value.text

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "data.json",
                            session = session,
                            formatRequest = request,
                            onFormatRequestHandled = { id ->
                                handled += id
                                if (request == id) request = null
                            },
                        )
                    }
                }
                val editor = onNodeWithTag("agent-editor-text")
                editor.requestFocus()
                editor.performKeyInput { withKeyDown(Key.ShiftLeft) { withKeyDown(Key.AltLeft) { pressKey(Key.F) } } }
                waitUntil(timeoutMillis = 5_000) { text() == formatted(original) }

                editor.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
                waitUntil(timeoutMillis = 5_000) { text() == original }

                request = 3
                waitUntil(timeoutMillis = 5_000) { text() == formatted(original) }
                assertEquals(listOf(3L), handled)
            }
        }
    }

    @Test
    fun `invalid JSON stays unchanged and the bar jumps to the problem until the text changes`(@TempDir root: Path) {
        val original = "{\"a\": 1"
        val file = root.resolve("data.json")
        Files.writeString(file, original)
        withSessions(file) { (session) ->
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(path = file.toString(), displayName = "data.json", session = session)
                    }
                }
                val editor = onNodeWithTag("agent-editor-text")
                editor.requestFocus()
                editor.performTextInputSelection(TextRange(0))
                editor.performKeyInput { withKeyDown(Key.ShiftLeft) { withKeyDown(Key.AltLeft) { pressKey(Key.F) } } }
                waitUntil(timeoutMillis = 5_000) { exists(hasText("Can't format: line 1, column 8: unexpected end of file")) }
                assertEquals(original, session.state.value.text)

                onNodeWithTag("agent-editor-format-go-to-line").performClick()
                editor.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(7)))

                editor.performTextInput("}")
                waitUntil(timeoutMillis = 5_000) { !exists(hasText("Can't format", substring = true)) }
            }
        }
    }

    @Test
    fun `the workspace editor offers Format only for formattable files and drops requests elsewhere`(@TempDir root: Path) {
        val original = "{\"a\":1}\n"
        val json = root.resolve("data.json")
        val markdown = root.resolve("notes.md")
        Files.writeString(json, original)
        Files.writeString(markdown, "# Notes\n")
        val jsonTabs = AgentWorkspaceTabs().open(json.toFile())
        val markdownTabs = jsonTabs.open(markdown.toFile())
        var tabs by mutableStateOf(jsonTabs)
        var request by mutableStateOf<Long?>(null)
        var isAvailable by mutableStateOf(false)
        var previewToggle by mutableStateOf<Long?>(null)
        val handled = mutableListOf<Long>()
        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentWorkspaceEditor(
                            workDir = root.toFile(),
                            vcs = NoOpWorkspaceVcsStatusProvider,
                            tabs = tabs,
                            onSelectTab = {},
                            onCloseTab = {},
                            onCloseOthers = {},
                            onCloseToLeft = {},
                            onCloseToRight = {},
                            onCloseAll = {},
                            formatRequest = request,
                            onFormatRequestHandled = { id ->
                                handled += id
                                if (request == id) request = null
                            },
                            onFormatAvailabilityChange = { isAvailable = it },
                            markdownPreviewToggleRequest = previewToggle,
                            onMarkdownPreviewToggleHandled = { previewToggle = null },
                        )
                    }
                }
                waitUntil(timeoutMillis = 10_000) { isAvailable }
                request = 1
                waitUntil(timeoutMillis = 5_000) {
                    AgentWorkspaceDocumentSessions.get(jsonTabs.activePath!!).state.value.text == formatted(original)
                }

                tabs = markdownTabs
                waitUntil(timeoutMillis = 10_000) { !isAvailable }
                request = 2
                waitUntil(timeoutMillis = 5_000) { request == null }

                // The Markdown preview has no text editor, so the workspace editor drops the request itself.
                previewToggle = 1
                waitUntil(timeoutMillis = 5_000) { previewToggle == null }
                request = 3
                waitUntil(timeoutMillis = 5_000) { request == null }
                assertEquals(listOf(1L, 2L, 3L), handled)
                assertEquals("# Notes\n", AgentWorkspaceDocumentSessions.get(markdownTabs.activePath!!).state.value.text)
            }
        } finally {
            markdownTabs.paths.forEach(AgentWorkspaceDocumentSessions::remove)
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun `the character macOS types for the shortcut is not inserted`(@TempDir root: Path) {
        val original = "{\"a\":1}\n"
        val file = root.resolve("data.json")
        Files.writeString(file, original)
        withSessions(file) { (session) ->
            runSkikoComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(path = file.toString(), displayName = "data.json", session = session)
                    }
                }
                onNodeWithTag("agent-editor-text").requestFocus()
                // AWT sends the typed character between the key press and its release.
                runOnUiThread {
                    scene.sendKeyEvent(shortcutEvent(KeyEventType.KeyDown))
                    scene.sendKeyEvent(typedEvent('Ï'))
                    scene.sendKeyEvent(shortcutEvent(KeyEventType.KeyUp))
                }
                waitUntil(timeoutMillis = 5_000) { session.state.value.text == formatted(original) }

                // Only the one right after the shortcut is dropped.
                runOnUiThread { scene.sendKeyEvent(typedEvent('x')) }
                waitUntil(timeoutMillis = 5_000) { 'x' in session.state.value.text }
            }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun shortcutEvent(type: KeyEventType): KeyEvent = KeyEvent(
        key = Key.F,
        type = type,
        isAltPressed = true,
        isShiftPressed = true,
    )

    @OptIn(InternalComposeUiApi::class)
    private fun typedEvent(char: Char): KeyEvent = KeyEvent(
        key = Key.Unknown,
        type = KeyEventType.Unknown,
        codePoint = char.code,
        isAltPressed = char == 'Ï',
        isShiftPressed = char == 'Ï',
        nativeEvent = AwtKeyEvent(
            Canvas(),
            AwtKeyEvent.KEY_TYPED,
            0,
            if (char == 'Ï') AwtKeyEvent.SHIFT_DOWN_MASK or AwtKeyEvent.ALT_DOWN_MASK else 0,
            AwtKeyEvent.VK_UNDEFINED,
            char,
            AwtKeyEvent.KEY_LOCATION_UNKNOWN,
        ),
    )

    private fun formatted(text: String): String = (formatDocument(text, CodeLanguage.JSON) as FormatResult.Formatted).text

    private fun ComposeUiTest.exists(matcher: SemanticsMatcher): Boolean = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun withSessions(vararg files: Path, block: (List<AgentWorkspaceDocumentSession>) -> Unit) {
        val originalScheme = KeyMapManager.modifierScheme
        KeyMapManager.modifierScheme = StandardKeyModifierScheme
        try {
            val sessions = files.map { AgentWorkspaceDocumentSessions.get(it.toString()) }
            runBlocking { withTimeout(10_000) { sessions.forEach { session -> session.state.first { it.isLoaded } } } }
            block(sessions)
        } finally {
            KeyMapManager.modifierScheme = originalScheme
            files.forEach { AgentWorkspaceDocumentSessions.remove(it.toString()) }
        }
    }
}
