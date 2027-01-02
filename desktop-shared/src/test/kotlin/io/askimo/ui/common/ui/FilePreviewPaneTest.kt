/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class FilePreviewPaneTest {
    @TempDir
    lateinit var dir: Path

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)

    private fun ComposeUiTest.waitForText(value: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `text content loads with line count and header actions`() = runComposeUiTest {
        val file = dir.resolve("notes.txt").toFile().apply { writeText("first line\nsecond line") }
        var closed = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                filePreviewPane(file.absolutePath, "Notes", { closed++ }, readOnlyTextArea = true)
            }
        }
        waitForText("first line\nsecond line")
        onAllNodesWithText("Notes").assertCountEquals(1)
        onAllNodesWithText(text("file.viewer.lines", 2)).assertCountEquals(1)
        onAllNodesWithContentDescription(text("file.viewer.copy")).assertCountEquals(1)
        onAllNodesWithContentDescription(text("file.viewer.open.external")).assertCountEquals(1)
        onNodeWithContentDescription(text("file.viewer.close")).performClick()
        assertEquals(1, closed)
    }

    @Test
    fun `preview distinguishes binary large and missing files`() = runComposeUiTest {
        val binary = dir.resolve("data.txt").toFile().apply { writeBytes(byteArrayOf(65, 0, 66)) }
        val binaryExtension = dir.resolve("document.PDF").toFile().apply { writeText("plain text") }
        val largeBinary = dir.resolve("large-binary.txt").toFile().apply {
            writeBytes(ByteArray(512 * 1024 + 1))
        }
        val large = dir.resolve("large.txt").toFile().apply { writeText("x".repeat(512 * 1024 + 1)) }
        val missing = dir.resolve("missing.txt").toFile()
        var path by mutableStateOf(binary.absolutePath)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                filePreviewPane(path, "File", null, readOnlyTextArea = true)
            }
        }
        waitForText(text("file.viewer.binary"))
        onAllNodesWithContentDescription(text("file.viewer.copy")).assertCountEquals(0)
        onAllNodesWithContentDescription(text("file.viewer.open.external")).assertCountEquals(0)
        runOnUiThread { path = binaryExtension.absolutePath }
        waitForText(text("file.viewer.binary"))
        runOnUiThread { path = largeBinary.absolutePath }
        waitForText(text("file.viewer.binary"))
        runOnUiThread { path = large.absolutePath }
        waitForText(text("file.viewer.too.large", 512))
        runOnUiThread { path = missing.absolutePath }
        waitForText(text("file.viewer.error", "File not found"))
    }

    @Test
    fun `refresh key reloads current file in both preview modes`() = runComposeUiTest {
        val file = dir.resolve("notes.txt").toFile().apply { writeText("before") }
        var refresh by mutableStateOf(0)
        var readOnly by mutableStateOf(false)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                filePreviewPane(file.absolutePath, "Notes", null, refreshKey = refresh, readOnlyTextArea = readOnly)
            }
        }
        waitForText("before")
        file.writeText("after")
        runOnUiThread { refresh++ }
        waitForText("after")
        runOnUiThread { readOnly = true }
        waitForText("after")
        onAllNodesWithText("before").assertCountEquals(0)
        onAllNodesWithContentDescription(text("file.viewer.close")).assertCountEquals(0)
    }
}
