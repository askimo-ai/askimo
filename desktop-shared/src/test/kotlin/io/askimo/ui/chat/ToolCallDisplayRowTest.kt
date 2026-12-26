/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.askimo.core.chat.dto.ToolCallDisplay
import io.askimo.core.chat.dto.ToolCallInfo
import io.askimo.core.chat.dto.ToolCallKind
import io.askimo.core.chat.dto.ToolCallStatus
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalTestApi::class)
class ToolCallDisplayRowTest {

    @TempDir
    lateinit var workspace: File

    @Test
    fun `read row shows the file and lines and opens the file at its first line`() {
        val opened = mutableListOf<Pair<File, Int?>>()
        val files = ToolCallFiles(workspace) { file, line -> opened += file to line }
        val panel = File(workspace, "src/ui/Panel.kt")

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    toolCallsSection(
                        toolCalls = listOf(
                            ToolCallInfo(
                                toolName = "Viewing Panel.kt",
                                status = ToolCallStatus.DONE,
                                arguments = """{"path":"${panel.path}","view_range":[1,90]}""",
                                display = ToolCallDisplay(ToolCallKind.READ, paths = listOf(panel.path), startLine = 1, endLine = 90),
                            ),
                            ToolCallInfo(toolName = "weather_lookup", status = ToolCallStatus.DONE),
                        ),
                        isExpanded = true,
                        onToggle = {},
                        files = files,
                    )
                }
            }

            onNodeWithText("Read").assertExists()
            onNodeWithText("L1–90").assertExists()
            onNodeWithText("src${File.separator}ui").assertExists()
            onAllNodesWithText("Viewing Panel.kt").assertCountEquals(0)
            onNodeWithText("weather_lookup").assertExists()

            onNodeWithText("Panel.kt").performClick()
        }

        assertEquals(listOf(panel.absoluteFile.normalize() to 1), opened)
    }

    @Test
    fun `running command shows its verb and a done edit expands to the new text`() {
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    toolCallsSection(
                        toolCalls = listOf(
                            ToolCallInfo(
                                toolName = "Edit",
                                status = ToolCallStatus.DONE,
                                arguments = """{"file_path":"a.kt","old_string":"x","new_string":"val y = 2"}""",
                                display = ToolCallDisplay(ToolCallKind.EDIT, paths = listOf("a.kt")),
                            ),
                            ToolCallInfo(
                                toolName = "exec",
                                status = ToolCallStatus.RUNNING,
                                display = ToolCallDisplay(ToolCallKind.EXECUTE, subject = "./gradlew test"),
                            ),
                        ),
                        isExpanded = true,
                        onToggle = {},
                    )
                }
            }

            onNodeWithText("Running").assertExists()
            onNodeWithText("./gradlew test").assertExists()

            onNodeWithText("Edited").performClick()
            onNodeWithText("New text").assertExists()
            onNodeWithText("val y = 2").assertExists()
        }
    }

    @Test
    fun `input text prefers the new text of edits and pretty-prints other JSON`() {
        val edit = """{"path":"a.kt","new_str":"fun a() = 1"}"""

        assertEquals(ToolCallInputText("fun a() = 1", isNewText = true), toolCallInputText(edit, ToolCallKind.EDIT))
        assertEquals(ToolCallInputText("{\n    \"path\": \"a.kt\",\n    \"new_str\": \"fun a() = 1\"\n}"), toolCallInputText(edit, ToolCallKind.READ))
        // Inputs cut for storage are no longer JSON and stay as stored.
        assertEquals(ToolCallInputText("""{"path":"a.k"""), toolCallInputText("""{"path":"a.k""", null))
    }

    @Test
    fun `folders are shown relative to the workspace`() {
        val files = ToolCallFiles(workspace) { _, _ -> }

        assertEquals("src${File.separator}ui", files.folderOf("src/ui/Panel.kt"))
        assertEquals("src${File.separator}ui", files.folderOf(File(workspace, "src/ui/Panel.kt").path))
        assertNull(files.folderOf("README.md"))
        val outside = File(workspace.parentFile, "other/notes.md").path
        assertEquals(File(outside).parent, files.folderOf(outside))
    }
}
