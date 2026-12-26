/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import io.askimo.core.navigation.CodeLocation
import io.askimo.core.navigation.CodeLocationKind
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.navigation.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.DefinitionPreview
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.StandardKeyModifierScheme
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CompletableDeferred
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

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorNavigationTest {

    @Test
    fun `shortcuts and menu commands navigate from the symbol at the caret`(@TempDir root: Path) {
        val text = "class Foo\nval x = Foo()\n"
        val file = root.resolve("Main.kt")
        Files.writeString(file, text)
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        val originalScheme = KeyMapManager.modifierScheme
        KeyMapManager.modifierScheme = StandardKeyModifierScheme
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            val requests = mutableListOf<Pair<AgentEditorNavigationAction, AgentEditorNavigationTarget>>()
            val handled = mutableListOf<Long>()
            var command by mutableStateOf<AgentEditorNavigationCommand?>(null)

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "Main.kt",
                            session = session,
                            navigationCommand = command,
                            onNavigationCommandHandled = { id ->
                                handled += id
                                if (command?.id == id) command = null
                            },
                            onNavigate = { action, target -> requests += action to target },
                        )
                    }
                }
                val usage = text.indexOf("Foo()") + 1
                val editor = onNodeWithTag("agent-editor-text")
                editor.requestFocus()
                editor.performTextInputSelection(TextRange(usage))

                editor.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
                editor.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.F7) } }
                waitForIdle()
                assertEquals(
                    listOf(AgentEditorNavigationAction.GO_TO_DEFINITION, AgentEditorNavigationAction.FIND_USAGES),
                    requests.map { it.first },
                )
                requests.forEach { (_, target) ->
                    assertEquals(file.toString(), target.path)
                    assertEquals(text, target.text)
                    assertEquals(usage, target.offset)
                }

                // From the menu bar; nothing is asked for where the caret isn't on a symbol.
                editor.performTextInputSelection(TextRange(text.length))
                command = AgentEditorNavigationCommand(id = 7, action = AgentEditorNavigationAction.GO_TO_DEFINITION)
                waitUntil(timeoutMillis = 5_000) { handled.isNotEmpty() }
                assertEquals(listOf(7L), handled)
                assertEquals(2, requests.size)

                val declaration = text.indexOf("Foo") + 1
                editor.performTextInputSelection(TextRange(declaration))
                command = AgentEditorNavigationCommand(id = 8, action = AgentEditorNavigationAction.FIND_USAGES)
                waitUntil(timeoutMillis = 5_000) { requests.size == 3 }
                assertEquals(AgentEditorNavigationAction.FIND_USAGES, requests.last().first)
                assertEquals(declaration, requests.last().second.offset)
                assertTrue(8L in handled)
            }
        } finally {
            KeyMapManager.modifierScheme = originalScheme
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `holding Ctrl over a symbol explains what a click does`(@TempDir root: Path) {
        val text = "class Foo\nval x = Foo()\n"
        val file = root.resolve("Main.kt")
        Files.writeString(file, text)
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        val originalScheme = KeyMapManager.modifierScheme
        KeyMapManager.modifierScheme = StandardKeyModifierScheme
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            val requests = mutableListOf<Pair<AgentEditorNavigationAction, AgentEditorNavigationTarget>>()

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "Main.kt",
                            session = session,
                            onNavigate = { action, target -> requests += action to target },
                        )
                    }
                }
                val editor = onNodeWithTag("agent-editor-text")
                editor.requestFocus()
                val usage = editor.centerOf(text.indexOf("Foo()") + 1)

                // Without the modifier, hovering shows nothing.
                editor.performMouseInput { moveTo(usage) }
                mainClock.advanceTimeBy(EDITOR_TOOLTIP_DELAY_MILLIS * 2)
                assertFalse(exists(hasTestTag(HINT_TAG)))

                editor.performKeyInput { keyDown(Key.CtrlLeft) }
                waitUntil(timeoutMillis = 5_000) { exists(hasText("Go to definition")) }
                assertTrue(exists(hasText("Find usages")))
                assertTrue(exists(hasText("Ctrl-click · Ctrl+B")))

                editor.performKeyInput { keyUp(Key.CtrlLeft) }
                waitUntil(timeoutMillis = 5_000) { !exists(hasTestTag(HINT_TAG)) }

                // A declaration's click shows its usages.
                editor.performMouseInput { moveTo(editor.centerOf(text.indexOf("Foo") + 1)) }
                editor.performKeyInput { keyDown(Key.CtrlLeft) }
                waitUntil(timeoutMillis = 5_000) { exists(hasText("Show usages")) }

                // Keywords aren't symbols.
                editor.performMouseInput { moveTo(editor.centerOf(text.indexOf("val") + 1)) }
                waitUntil(timeoutMillis = 5_000) { !exists(hasTestTag(HINT_TAG)) }

                // Another shortcut while Ctrl is held hides the hint until the pointer moves on.
                editor.performMouseInput { moveTo(usage) }
                waitUntil(timeoutMillis = 5_000) { exists(hasTestTag(HINT_TAG)) }
                editor.performKeyInput { pressKey(Key.C) }
                waitUntil(timeoutMillis = 5_000) { !exists(hasTestTag(HINT_TAG)) }

                // Ctrl-click still navigates from the hovered symbol.
                editor.performMouseInput { click(usage) }
                waitUntil(timeoutMillis = 5_000) { requests.isNotEmpty() }
                assertEquals(AgentEditorNavigationAction.GO_TO_DEFINITION, requests.single().first)
                assertEquals(text.indexOf("Foo()") + 1, requests.single().second.offset)
                editor.performKeyInput { keyUp(Key.CtrlLeft) }
            }
        } finally {
            KeyMapManager.modifierScheme = originalScheme
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `the hover tooltip previews the definition once it is found`(@TempDir root: Path) {
        val text = "val x = Foo()\nval y = Bar()\n"
        val file = root.resolve("Main.kt")
        Files.writeString(file, text)
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        val originalScheme = KeyMapManager.modifierScheme
        KeyMapManager.modifierScheme = StandardKeyModifierScheme
        val declaration = CodeLocation(
            file = root.resolve("src/Foo.kt"),
            match = SearchMatch(
                line = 3,
                startColumn = 6,
                endColumn = 9,
                matchedText = "Foo",
                preview = SearchPreview("  class Foo(val id: Int)", matchStart = 8, matchEnd = 11, isCutAtStart = false, isCutAtEnd = false),
            ),
            kind = CodeLocationKind.DECLARATION,
        )
        val answers = mapOf("Foo" to CompletableDeferred<DefinitionPreview>(), "Bar" to CompletableDeferred())
        val requested = mutableListOf<AgentEditorNavigationTarget>()
        try {
            runBlocking { withTimeout(10_000) { session.state.first { it.isLoaded } } }
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "Main.kt",
                            session = session,
                            onNavigate = { _, _ -> },
                            onPreviewDefinition = { target ->
                                requested += target
                                answers.getValue(text.substring(target.offset, target.offset + 3)).await()
                            },
                        )
                    }
                }
                val editor = onNodeWithTag("agent-editor-text")
                editor.requestFocus()

                editor.performMouseInput { moveTo(editor.centerOf(text.indexOf("Foo") + 1)) }
                editor.performKeyInput { keyDown(Key.CtrlLeft) }
                waitUntil(timeoutMillis = 5_000) { exists(hasText("Looking for the declaration…")) }
                assertEquals(text.indexOf("Foo"), requested.single().offset)
                assertEquals(file.toString(), requested.single().path)

                answers.getValue("Foo").complete(DefinitionPreview.Found(listOf(declaration), "src/Foo.kt"))
                waitUntil(timeoutMillis = 5_000) { exists(hasText("Declared in src/Foo.kt:3")) }
                assertTrue(exists(hasText("class Foo(val id: Int)")))
                assertFalse(exists(hasText("Looking for the declaration…")))

                answers.getValue("Bar").complete(DefinitionPreview.None)
                editor.performMouseInput { moveTo(editor.centerOf(text.indexOf("Bar") + 1)) }
                waitUntil(timeoutMillis = 5_000) { exists(hasText("No declaration found. Click shows usages.")) }
                assertFalse(exists(hasText("Declared in src/Foo.kt:3")))
                editor.performKeyInput { keyUp(Key.CtrlLeft) }
            }
        } finally {
            KeyMapManager.modifierScheme = originalScheme
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `underline covers each visual line of a wrapped symbol`() {
        runComposeUiTest {
            lateinit var measurer: TextMeasurer
            setContent { measurer = rememberTextMeasurer() }
            waitForIdle()

            val single = measurer.measure("val fooBar = 1")
            val segment = editorUnderlineSegments(single, 4, 10, gap = 2f).single()
            assertEquals(single.getBoundingBox(4).left, segment.left)
            assertEquals(single.getBoundingBox(9).right, segment.right)
            assertTrue(segment.y > single.getLineBaseline(0) && segment.y < single.getLineBottom(0))
            assertTrue(editorUnderlineSegments(single, 4, 4, gap = 2f).isEmpty())

            val word = "a".repeat(40)
            val wrapped = measurer.measure(word, constraints = Constraints(maxWidth = single.getBoundingBox(4).width.toInt() * 15))
            val segments = editorUnderlineSegments(wrapped, 0, word.length, gap = 2f)
            assertTrue(wrapped.lineCount > 1)
            assertEquals(wrapped.lineCount, segments.size)
            segments.forEachIndexed { line, lineSegment ->
                assertTrue(lineSegment.y > wrapped.getLineTop(line) && lineSegment.y < wrapped.getLineBottom(line))
            }
        }
    }

    private fun ComposeUiTest.exists(matcher: SemanticsMatcher): Boolean = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** The center of the character at [offset], in the editor node's coordinates. */
    private fun SemanticsNodeInteraction.centerOf(offset: Int): Offset {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.first().getBoundingBox(offset).center
    }

    private companion object {
        const val HINT_TAG = "agent-editor-navigation-hint"
    }
}
