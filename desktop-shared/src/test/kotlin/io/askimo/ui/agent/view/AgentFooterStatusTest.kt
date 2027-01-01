/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.width
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.common.footer.LocalFooterSlot
import io.askimo.ui.common.footer.footerContentLayout
import io.askimo.ui.common.footer.rememberFooterSlot
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentFooterStatusTest {

    @Test
    fun `footer line opens dialog and requests a valid line`(@TempDir tempDir: Path) {
        val file = Files.writeString(tempDir.resolve("Target.kt"), "one\ntwo\nthree")
        val activePath = file.toFile().absoluteFile.normalize().path
        val session = AgentWorkspaceDocumentSessions.get(activePath)
        runBlocking { withTimeout(5_000.milliseconds) { session.state.first { it.isLoaded } } }
        var requestedLine: Int? = null

        try {
            runComposeUiTest {
                setContent {
                    askimoTheme(lightColorScheme(), FontSettings()) {
                        val slot = rememberFooterSlot()
                        CompositionLocalProvider(LocalFooterSlot provides slot) {
                            agentFooterContent(
                                workspaceRoot = tempDir.toFile(),
                                activePath = activePath,
                                cursor = AgentEditorCursor(activePath, line = 2, column = 1),
                                onOpenFile = {},
                                onRevealFile = {},
                                onGoToLine = { requestedLine = it },
                            )
                            slot.content?.let { content ->
                                footerContentLayout(
                                    start = content.start,
                                    center = content.center,
                                    end = content.end,
                                    modifier = Modifier.width(500.dp),
                                )
                            }
                        }
                    }
                }

                onNodeWithText("Ln 2, Col 1").performClick()
                onNodeWithText("Go to Line").assertIsDisplayed()
                onNode(hasSetTextAction()).performTextReplacement("4")
                onNodeWithText("Go").performClick()
                onNodeWithText("Enter a line number between 1 and 3.").assertIsDisplayed()
                assertNull(requestedLine)

                onNode(hasSetTextAction()).performTextReplacement("3")
                onNodeWithText("Go").performClick()
                assertEquals(3, requestedLine)
            }
        } finally {
            AgentWorkspaceDocumentSessions.remove(activePath)
        }
    }

    @Test
    fun `go to line opens on the current line, flags a line out of range and closes on a valid one`() {
        val state = AgentGoToLineState()
        val requested = mutableListOf<Int>()

        state.open(currentLine = 7)
        assertTrue(state.isVisible)
        assertEquals("7", state.lineInput)

        state.updateInput("0")
        state.confirm(lineCount = 10, onGoToLine = { requested += it })
        assertTrue(state.hasInvalidInput)
        assertTrue(state.isVisible)

        state.updateInput("abc")
        assertFalse(state.hasInvalidInput)
        state.confirm(lineCount = 10, onGoToLine = { requested += it })
        assertTrue(state.hasInvalidInput)

        state.updateInput("10")
        state.confirm(lineCount = 10, onGoToLine = { requested += it })
        assertFalse(state.isVisible)
        assertEquals(listOf(10), requested)
    }

    @Test
    fun `reopening go to line clears a rejected input, and dismissing closes it without going anywhere`() {
        val state = AgentGoToLineState()
        state.open(currentLine = 1)
        state.updateInput("99")
        state.confirm(lineCount = 3, onGoToLine = { error("must not go to $it") })
        state.dismiss()
        assertFalse(state.isVisible)

        state.open(currentLine = 2)
        assertEquals("2", state.lineInput)
        assertFalse(state.hasInvalidInput)
    }

    @Test
    fun `the save status follows saving, conflict, failure, unsaved and saved in that order`() {
        val saved = AgentWorkspaceDocumentState(text = "a", savedText = "a", isLoaded = true)
        val dirty = saved.copy(text = "b")

        assertNull(agentFooterSaveStatusKey(saved.copy(isLoaded = false)))
        assertEquals("agents.footer.saved", agentFooterSaveStatusKey(saved))
        assertEquals("agents.editor.unsaved", agentFooterSaveStatusKey(dirty))
        assertEquals("agents.footer.save.failed", agentFooterSaveStatusKey(dirty.copy(saveError = "disk full")))
        assertEquals("agents.footer.conflict", agentFooterSaveStatusKey(dirty.copy(hasExternalChanges = true, saveError = "x")))
        assertEquals("agents.footer.saving", agentFooterSaveStatusKey(dirty.copy(isSaving = true, hasExternalChanges = true)))
    }

    @Test
    fun `the save status is an alert when unsaved, conflicting or failed, but not when saved or only saving`() {
        val saved = AgentWorkspaceDocumentState(text = "a", savedText = "a", isLoaded = true)

        assertFalse(isAgentFooterSaveStatusAlert(saved))
        assertFalse(isAgentFooterSaveStatusAlert(saved.copy(isSaving = true)))
        assertTrue(isAgentFooterSaveStatusAlert(saved.copy(text = "b")))
        assertTrue(isAgentFooterSaveStatusAlert(saved.copy(hasExternalChanges = true)))
        assertTrue(isAgentFooterSaveStatusAlert(saved.copy(saveError = "disk full")))
    }
}
