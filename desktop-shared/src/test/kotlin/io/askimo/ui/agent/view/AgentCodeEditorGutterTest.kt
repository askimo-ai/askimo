/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.vcs.diff.LineChange
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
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
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentCodeEditorGutterTest {

    @Test
    fun `soft wrap defaults and gutter toggle are independent for each file`(@TempDir root: Path) {
        val notes = root.resolve("notes.txt")
        val source = root.resolve("source.kt")
        val content = "A long line of text that should wrap in the editor. ".repeat(20)
        Files.writeString(notes, content)
        Files.writeString(source, content)
        val notesSession = AgentWorkspaceDocumentSessions.get(notes.toString())
        val sourceSession = AgentWorkspaceDocumentSessions.get(source.toString())
        try {
            runBlocking {
                withTimeout(10_000.milliseconds) {
                    notesSession.state.first { it.isLoaded }
                    sourceSession.state.first { it.isLoaded }
                }
            }
            var showNotes by mutableStateOf(true)
            runComposeUiTest {
                setContent {
                    val holder = rememberSaveableStateHolder()
                    val path = if (showNotes) notes else source
                    holder.SaveableStateProvider(path.toString()) {
                        askimoTheme(lightColorScheme(), FontSettings()) {
                            Box(Modifier.size(300.dp, 200.dp)) {
                                agentCodeEditor(
                                    path = path.toString(),
                                    displayName = path.fileName.toString(),
                                    session = if (showNotes) notesSession else sourceSession,
                                )
                            }
                        }
                    }
                }
                fun lineCount(): Int {
                    val layouts = mutableListOf<TextLayoutResult>()
                    val action = onNodeWithTag("agent-editor-text").fetchSemanticsNode()
                        .config[SemanticsActions.GetTextLayoutResult].action
                    assertTrue(action?.invoke(layouts) == true)
                    return layouts.single().lineCount
                }

                waitForIdle()
                assertTrue(lineCount() > 1)
                onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).performMouseInput { rightClick() }
                onNodeWithText("Soft Wrap").assertIsOn().performClick()
                waitForIdle()
                assertEquals(1, lineCount())

                runOnIdle { showNotes = false }
                waitForIdle()
                assertEquals(1, lineCount())
                onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).performMouseInput { rightClick() }
                onNodeWithText("Soft Wrap").assertIsOff().performClick()
                waitForIdle()
                assertTrue(lineCount() > 1)

                runOnIdle { showNotes = true }
                waitForIdle()
                assertEquals(1, lineCount())
                runOnIdle { showNotes = false }
                waitForIdle()
                assertTrue(lineCount() > 1)
            }
            assertEquals(content, notesSession.state.value.text)
            assertEquals(content, sourceSession.state.value.text)
        } finally {
            AgentWorkspaceDocumentSessions.remove(notes.toString())
            AgentWorkspaceDocumentSessions.remove(source.toString())
        }
    }

    @Test
    fun `gutter menu retains git blame alongside soft wrap`(@TempDir root: Path) {
        val file = root.resolve("source.kt")
        Files.writeString(file, "val x = 1")
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }
            var blameEnabled by mutableStateOf(false)
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "source.kt",
                            session = session,
                            gitBlameEnabled = blameEnabled,
                            onToggleGitBlame = { blameEnabled = !blameEnabled },
                        )
                    }
                }
                onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).performMouseInput { rightClick() }
                onNodeWithText("Soft Wrap").assertIsOff()
                onNodeWithText("Annotate with Git Blame").performClick()
                onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).performMouseInput { rightClick() }
                onNodeWithText("Close Git Blame").performClick()
                runOnIdle { assertFalse(blameEnabled) }
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `a changed line's marker sits on the right border of the line numbers, not on the gutter's left edge`(@TempDir root: Path) {
        val file = root.resolve("notes.txt")
        Files.writeString(file, "one\ntwo\nthree\n")
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }
            var addedColor = Color.Unspecified

            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        addedColor = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS)
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "notes.txt",
                            session = session,
                            lineChanges = listOf(LineChange(LineChangeType.ADDED, startLine = 0, endLine = 3)),
                        )
                    }
                }
                waitForIdle()
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG).captureToImage()
                val pixels = gutter.toPixelMap()
                val y = with(density) { (8.dp + 4.dp).roundToPx() }
                val inset = with(density) { 1.dp.roundToPx() }

                val right = pixels[gutter.width - 1 - inset, y]
                val left = pixels[inset, y]
                assertTrue(right.isNear(addedColor), "expected the marker at the right border, got $right")
                assertFalse(left.isNear(addedColor), "expected no marker at the left edge, got $left")
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `clicking an agent change marker shows the removed lines, and Undo puts them back in the editor`(@TempDir root: Path) {
        val file = root.resolve("notes.txt")
        Files.writeString(file, "one\ntwo\nthree\n")
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        val hunk = LineHunk(LineChange(LineChangeType.MODIFIED, startLine = 0, endLine = 3), listOf("a", "b"))
        var undone = 0
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "notes.txt",
                            session = session,
                            lineChanges = listOf(hunk.change),
                            agentHunkActions = AgentHunkActions(listOf(hunk), canUndo = true, onKeep = {}, onUndone = { undone++ }),
                        )
                    }
                }
                waitForIdle()
                val lineY = with(density) { (8.dp + 4.dp).toPx() }
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG)
                gutter.performMouseInput { click(Offset(width - 2f, lineY)) }
                waitForIdle()
                onNodeWithTag(AGENT_HUNK_POPUP_TAG).assertExists()
                onNodeWithText("a\nb").assertExists()

                val undo = onNode(hasContentDescription(LocalizationManager.getString("agents.changes.hunk.undo")))
                undo.performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(1_000)
                undo.performMouseInput { click(center) }
                waitForIdle()

                onNodeWithTag(AGENT_HUNK_POPUP_TAG).assertDoesNotExist()
                assertEquals("a\nb\n", session.state.value.text)
                assertEquals(1, undone)
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `Keep in the popup keeps the change, and a click on the line numbers opens no popup`(@TempDir root: Path) {
        val file = root.resolve("notes.txt")
        Files.writeString(file, "one\n")
        val session = AgentWorkspaceDocumentSessions.get(file.toString())
        val hunk = LineHunk(LineChange(LineChangeType.ADDED, startLine = 0, endLine = 1), emptyList())
        val kept = mutableListOf<LineHunk>()
        try {
            runBlocking { withTimeout(10_000.milliseconds) { session.state.first { it.isLoaded } } }
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        agentCodeEditor(
                            path = file.toString(),
                            displayName = "notes.txt",
                            session = session,
                            lineChanges = listOf(hunk.change),
                            agentHunkActions = AgentHunkActions(listOf(hunk), canUndo = false, onKeep = { kept += it }, onUndone = {}),
                        )
                    }
                }
                waitForIdle()
                val lineY = with(density) { (8.dp + 4.dp).toPx() }
                val gutter = onNodeWithTag(AGENT_EDITOR_GUTTER_TEST_TAG)
                gutter.performMouseInput { click(Offset(2f, lineY)) }
                waitForIdle()
                onNodeWithTag(AGENT_HUNK_POPUP_TAG).assertDoesNotExist()

                gutter.performMouseInput { click(Offset(width - 2f, lineY)) }
                waitForIdle()
                onNodeWithText(LocalizationManager.getString("agents.changes.hunk.onlyAdded")).assertExists()
                onNode(hasContentDescription(LocalizationManager.getString("agents.changes.hunk.undo"))).assertIsNotEnabled()

                val keep = onNode(hasContentDescription(LocalizationManager.getString("agents.changes.hunk.keep")))
                keep.performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(1_000)
                keep.performMouseInput { click(center) }
                waitForIdle()
                assertEquals(listOf(hunk), kept)
                assertEquals("one\n", session.state.value.text)
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(file.toString())
        }
    }

    @Test
    fun `a marker belongs to the change on its line, a deletion's to the line after it`() {
        val modified = LineHunk(LineChange(LineChangeType.MODIFIED, 2, 4), listOf("x"))
        val deleted = LineHunk(LineChange(LineChangeType.DELETED, 6, 6), listOf("y"))
        val deletedAtEnd = LineHunk(LineChange(LineChangeType.DELETED, 9, 9), listOf("z"))
        val hunks = listOf(modified, deleted, deletedAtEnd)

        assertEquals(modified, agentHunkAtLine(hunks, 3, lineCount = 9))
        assertEquals(deleted, agentHunkAtLine(hunks, 6, lineCount = 9))
        assertEquals(deletedAtEnd, agentHunkAtLine(hunks, 8, lineCount = 9))
        assertEquals(null, agentHunkAtLine(hunks, 5, lineCount = 9))
    }

    private fun Color.isNear(other: Color) = abs(red - other.red) < 0.02f && abs(green - other.green) < 0.02f && abs(blue - other.blue) < 0.02f
}
