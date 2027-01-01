/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.config.AppConfig
import io.askimo.core.config.EditorConfig
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentTabSwitcherTest {

    @TempDir
    lateinit var tempDir: Path

    @BeforeEach
    fun setUp() {
        // No autosave during a test, so an edited document stays unsaved.
        AppConfig.updateField("editor.autosaveDelayMillis", EditorConfig.MAX_AUTOSAVE_DELAY_MILLIS)
        AppConfig.updateField("editor.externalChangePollMillis", EditorConfig.MAX_EXTERNAL_CHANGE_POLL_MILLIS)
    }

    @AfterEach
    fun tearDown() {
        AgentWorkspaceDocumentSessions.removeAtOrBelow(tempDir.toString())
    }

    @Test
    fun `the switcher lists each tab by name and relative path, marks unsaved ones and selects the clicked one`() {
        val main = file("src/Main.kt", "fun main() {}\n")
        val readme = file("README.md", "# Readme\n")
        val session = AgentWorkspaceDocumentSessions.get(readme)
        runBlocking { withTimeout(5_000.milliseconds) { session.state.first { it.isLoaded } } }
        session.updateText("# Edited\n")
        val selected = mutableListOf<String>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentTabSwitcher(
                        paths = listOf(main, readme),
                        selectedPath = main,
                        workDir = tempDir.toFile(),
                        onSelect = { selected += it },
                    )
                }
            }

            onNodeWithText("Switch open tab").assertExists()
            onNodeWithText("Main.kt", useUnmergedTree = true).assertExists()
            onNodeWithText("src/Main.kt", useUnmergedTree = true).assertExists()
            // A file at the root shows its name as its relative path too.
            onAllNodesWithText("README.md", useUnmergedTree = true).assertCountEquals(2)

            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithTag(agentTabSwitcherUnsavedTag(readme), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            onAllNodesWithTag(agentTabSwitcherUnsavedTag(main), useUnmergedTree = true).assertCountEquals(0)

            onNodeWithTag(agentTabSwitcherRowTag(readme)).performClick()
        }

        assertEquals(listOf(readme), selected)
    }

    @Test
    fun `a tab shows the unsaved mark while it has unsaved changes or is saving`() {
        val saved = AgentWorkspaceDocumentState(text = "a", savedText = "a", isLoaded = true)

        assertFalse(showsUnsavedMark(saved))
        assertTrue(showsUnsavedMark(saved.copy(text = "b")))
        assertTrue(showsUnsavedMark(saved.copy(isSaving = true)))
    }

    private fun file(relativePath: String, text: String): String {
        val path = tempDir.resolve(relativePath)
        Files.createDirectories(path.parent)
        return File(Files.writeString(path, text).toString()).absoluteFile.normalize().path
    }
}
