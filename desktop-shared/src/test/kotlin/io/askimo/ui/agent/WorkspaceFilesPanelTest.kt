/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class WorkspaceFilesPanelTest {

    @Test
    fun `single click selects and toggles a folder, highlight follows the active file`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val child = Files.writeString(folder.toPath().resolve("App.kt"), "").toFile()
        val main = Files.writeString(tempDir.resolve("Main.kt"), "").toFile()
        val readme = Files.writeString(tempDir.resolve("README.md"), "").toFile()
        val openFilePath = mutableStateOf(main.absolutePath)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                        openFilePath = openFilePath.value,
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }
            onNodeWithTag(tag(main)).assertIsSelected()
            onNodeWithTag(tag(folder)).assertIsNotSelected()
            assertFalse(exists(child))

            onNodeWithTag(tag(folder)).performMouseInput {
                moveTo(center)
                press()
            }
            onNodeWithTag(tag(folder)).assertIsSelected()
            onNodeWithTag(tag(main)).assertIsNotSelected()
            onNodeWithTag(tag(folder)).performMouseInput { release() }
            waitUntil(timeoutMillis = 5_000) { exists(child) }

            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { !exists(child) }
            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(child) }

            // Right-clicking the already-selected folder opens the context menu without collapsing it.
            onNodeWithTag(tag(folder)).performMouseInput { rightClick() }
            waitForIdle()
            assertTrue(exists(child))
            onNodeWithTag(tag(folder)).assertIsSelected()

            openFilePath.value = readme.absolutePath
            waitForIdle()
            onNodeWithTag(tag(readme)).assertIsSelected()
            onNodeWithTag(tag(folder)).assertIsNotSelected()
        }
    }

    @Test
    fun `deleting a file inside an expanded folder removes its row`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
        val child = Files.writeString(folder.toPath().resolve("App.kt"), "").toFile()
        val sibling = Files.writeString(folder.toPath().resolve("Util.kt"), "").toFile()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceFilesPanel(
                        workDir = tempDir.toFile(),
                        vcs = NoOpWorkspaceVcsStatusProvider,
                        onOpenFile = {},
                    )
                }
            }
            waitUntil(timeoutMillis = 5_000) { exists(folder) }
            onNodeWithTag(tag(folder)).performMouseInput { click() }
            waitUntil(timeoutMillis = 5_000) { exists(child) }

            onNodeWithTag(tag(child)).performMouseInput { rightClick() }
            onNodeWithText("Delete").performClick()
            onNodeWithText("Delete \"App.kt\"?").assertExists()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Delete").fetchSemanticsNodes().size == 1 }
            onNodeWithText("Delete").performClick()

            waitUntil(timeoutMillis = 5_000) { !child.exists() }
            waitUntil(timeoutMillis = 5_000) { !exists(child) }
            assertTrue(exists(sibling))
        }
    }

    private fun ComposeUiTest.exists(file: File) = onAllNodes(hasTestTag(tag(file))).fetchSemanticsNodes().isNotEmpty()

    private fun tag(file: File) = "workspace-node:${file.absolutePath}"
}
