/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import io.askimo.core.config.AppConfig
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorReplaceTest {

    @Test
    fun `editing a search match keeps the caret in the edited text`(@TempDir root: Path) {
        val file = root.resolve("notes.txt")
        Files.writeString(file, "foo foo")
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "notes.txt",
                            session = session,
                            openSearchRequest = AgentEditorSearchRequest.FIND,
                        )
                    }
                }
                val search = onNodeWithTag("agent-editor-search-query")
                val editor = onNodeWithTag("agent-editor-text")
                search.performTextInput("foo")
                editor.requestFocus()
                editor.performTextInputSelection(TextRange(1))
                editor.performTextInput("x")
                editor.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(2)))
                editor.performTextInput("y")
                waitUntil(timeoutMillis = 5_000) { session.state.value.text == "fxyoo foo" }

                search.requestFocus()
                search.performKeyInput { pressKey(Key.Enter) }
                editor.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(6, 9)))
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `replace changes the current match, replace all goes past the find limit, and each is one undo step`(@TempDir root: Path) {
        val lines = AppConfig.editor.maxSearchMatches + 200
        val original = "foo bar\n".repeat(lines)
        val afterReplace = "baz bar\n" + "foo bar\n".repeat(lines - 1)
        val file = root.resolve("notes.txt")
        Files.writeString(file, original)
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }
            fun text() = session.state.value.text

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "notes.txt",
                            session = session,
                            openSearchRequest = AgentEditorSearchRequest.REPLACE,
                        )
                    }
                }
                onNodeWithTag("agent-editor-search-query").performTextInput("foo")
                onNodeWithTag("agent-editor-replace-query").performTextInput("baz")

                onNodeWithTag("agent-editor-replace-one").performClick()
                waitUntil(timeoutMillis = 5_000) { text() == afterReplace }

                onNodeWithTag("agent-editor-replace-all").performClick()
                waitUntil(timeoutMillis = 5_000) { text() == "baz bar\n".repeat(lines) }

                val editor = onNodeWithTag("agent-editor-text")
                editor.requestFocus()
                editor.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
                waitUntil(timeoutMillis = 5_000) { text() == afterReplace }
                editor.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
                waitUntil(timeoutMillis = 5_000) { text() == original }
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `the chevron shows and hides the replace row`(@TempDir root: Path) {
        val file = root.resolve("notes.txt")
        Files.writeString(file, "foo\n")
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "notes.txt",
                            session = session,
                            openSearchRequest = AgentEditorSearchRequest.FIND,
                        )
                    }
                }
                onNodeWithTag("agent-editor-search-query").assertExists()
                onNodeWithTag("agent-editor-replace-query").assertDoesNotExist()

                onNodeWithTag("agent-editor-replace-toggle").performClick()
                onNodeWithTag("agent-editor-replace-query").assertExists()
                assertEquals(
                    onNodeWithTag("agent-editor-search-query").fetchSemanticsNode().size.width,
                    onNodeWithTag("agent-editor-replace-query").fetchSemanticsNode().size.width,
                )

                onNodeWithTag("agent-editor-replace-toggle").performClick()
                onNodeWithTag("agent-editor-replace-query").assertDoesNotExist()
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }
}
