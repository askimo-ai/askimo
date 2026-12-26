/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.shell.LocalFooterSlot
import io.askimo.ui.shell.footerContentLayout
import io.askimo.ui.shell.rememberFooterSlot
import io.askimo.ui.terminal.TerminalFreeze
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class AgentWorkspaceBreadcrumbTest {

    @Test
    fun `breadcrumb keeps every level of deep paths`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val file = Files.createDirectories(root.resolve("one/two/three/four/five")).resolve("Agent.kt")
        Files.writeString(file, "")

        val segments = agentWorkspaceBreadcrumbSegments(root.toFile(), file.toString())

        assertEquals(
            listOf("workspace", "one", "two", "three", "four", "five", "Agent.kt"),
            segments.map { it.name },
        )
        assertEquals(root.resolve("one/two").toFile().absoluteFile, segments[2].file)
        assertEquals(file.toFile().absoluteFile, segments.last().file)
        assertEquals(listOf(false, false, false, false, false, false, true), segments.map { it.isFile })
    }

    @Test
    fun `breadcrumb excludes missing files and paths outside the workspace`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val outsideFile = Files.writeString(tempDir.resolve("outside.kt"), "")

        assertEquals(emptyList<AgentBreadcrumbSegment>(), agentWorkspaceBreadcrumbSegments(root.toFile(), outsideFile.toString()))
        assertEquals(
            emptyList<AgentBreadcrumbSegment>(),
            agentWorkspaceBreadcrumbSegments(root.toFile(), root.resolve("missing.kt").toString()),
        )
    }

    @Test
    fun `breadcrumb collapses leading segments only when they do not fit`() {
        val widths = listOf(80, 40, 50, 60, 100)

        assertEquals(0, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 330))
        assertEquals(2, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 240))
        assertEquals(4, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 150))
        assertEquals(4, agentBreadcrumbFirstVisibleIndex(widths, ellipsisWidth = 20, maxWidth = 50))
    }

    @Test
    fun `folder popup lists folders before files in case-insensitive order`(@TempDir tempDir: Path) {
        Files.createDirectories(tempDir.resolve("zeta"))
        Files.createDirectories(tempDir.resolve("Alpha"))
        Files.writeString(tempDir.resolve("b.kt"), "")
        Files.writeString(tempDir.resolve("A.md"), "")

        val entries = agentBreadcrumbFolderEntries(tempDir.toFile())

        assertEquals(listOf("Alpha", "zeta", "A.md", "b.kt"), entries.map { it.file.name })
        assertEquals(listOf(true, true, false, false), entries.map { it.isDirectory })
    }

    @Test
    fun `footer breadcrumb collapses before the end slot and browses hidden folders`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val folder = Files.createDirectories(root.resolve("alpha/beta/gamma/delta/epsilon"))
        val file = Files.writeString(folder.resolve("AnExtremelyLongAgentWorkspaceFileNameThatCannotFit.kt"), "")
        val nested = Files.writeString(Files.createDirectories(folder.resolve("zeta")).resolve("Nested.kt"), "")
        var openedFile: File? = null

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    footerContentLayout(
                        start = {
                            agentWorkspaceBreadcrumb(
                                workspaceRoot = root.toFile(),
                                activePath = file.toString(),
                                onOpenFile = { openedFile = it },
                                onRevealFile = {},
                            )
                        },
                        center = {},
                        end = { Text("Ln 12, Col 4  KT  Saved", modifier = Modifier.testTag("end")) },
                        modifier = Modifier.width(360.dp),
                    )
                }
            }

            val fileBounds = onNodeWithText(file.fileName.toString()).getUnclippedBoundsInRoot()
            val endBounds = onNodeWithTag("end").getUnclippedBoundsInRoot()
            assertTrue(fileBounds.right <= endBounds.left, "breadcrumb ${fileBounds.right} overlaps end ${endBounds.left}")
            onNodeWithText("alpha").assertIsNotDisplayed()

            onNodeWithText("…").assertIsDisplayed().performClick()
            onNodeWithText("zeta").performClick()
            onNodeWithText("Nested.kt").performClick()

            waitForIdle()
            assertEquals(nested.toFile().absoluteFile, openedFile)
            onNodeWithText("Nested.kt").assertDoesNotExist()
        }
    }

    @Test
    fun `footer breadcrumb follows active path changes through the footer slot`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val first = Files.writeString(root.resolve("First.kt"), "")
        val second = Files.writeString(root.resolve("Second.kt"), "")

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val slot = rememberFooterSlot()
                    var tabs by remember {
                        mutableStateOf(AgentWorkspaceTabs().open(first.toFile()).open(second.toFile()))
                    }
                    CompositionLocalProvider(LocalFooterSlot provides slot) {
                        Column {
                            agentFooterContent(
                                workspaceRoot = root.toFile(),
                                activePath = tabs.activePath,
                                cursor = null,
                                onOpenFile = {},
                                onRevealFile = {},
                                onGoToLine = {},
                            )
                            Text(
                                text = "Switch active file",
                                modifier = Modifier.clickable { tabs = tabs.select(first.toString()) },
                            )
                            slot.content?.let { content ->
                                footerContentLayout(
                                    start = content.start,
                                    center = content.center,
                                    end = {},
                                    modifier = Modifier.width(500.dp),
                                )
                            }
                        }
                    }
                }
            }

            onNodeWithText("Second.kt").assertIsDisplayed()
            onNodeWithText("Switch active file").performClick()
            waitForIdle()
            onNodeWithText("First.kt").assertIsDisplayed()
            onAllNodesWithText("Second.kt").assertCountEquals(0)
        }
    }

    @Test
    fun `folder popup freezes the terminal while it is open`(@TempDir tempDir: Path) {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        val folder = Files.createDirectories(root.resolve("src"))
        val file = Files.writeString(folder.resolve("Main.kt"), "")
        Files.writeString(folder.resolve("Other.kt"), "")

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentWorkspaceBreadcrumb(
                        workspaceRoot = root.toFile(),
                        activePath = file.toString(),
                        onOpenFile = {},
                        onRevealFile = {},
                    )
                }
            }

            assertFalse(TerminalFreeze.isActive)
            onNodeWithText("src").performClick()
            waitForIdle()
            assertTrue(TerminalFreeze.isActive)

            onNodeWithText("Other.kt").performClick()
            waitForIdle()
            assertFalse(TerminalFreeze.isActive)
        }
    }
}
