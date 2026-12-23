/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class WorkspaceFilesPanelTest {

    @Test
    fun `clicking a folder highlights it until another file becomes active`(@TempDir tempDir: Path) {
        val folder = Files.createDirectories(tempDir.resolve("src")).toFile()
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
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(tag(folder))).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag(tag(main)).assertIsSelected()
            onNodeWithTag(tag(folder)).assertIsNotSelected()

            onNodeWithTag(tag(folder)).performMouseInput { click() }
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            onNodeWithTag(tag(folder)).assertIsSelected()
            onNodeWithTag(tag(main)).assertIsNotSelected()

            openFilePath.value = readme.absolutePath
            waitForIdle()
            onNodeWithTag(tag(readme)).assertIsSelected()
            onNodeWithTag(tag(folder)).assertIsNotSelected()
        }
    }

    private fun tag(file: File) = "workspace-node:${file.absolutePath}"
}
