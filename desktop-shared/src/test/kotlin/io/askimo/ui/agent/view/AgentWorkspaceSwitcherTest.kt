/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.askimo.core.agent.domain.Workspace
import io.askimo.ui.agent.model.WorkspaceEntry
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.theme.createCustomTypography
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
@OptIn(ExperimentalTestApi::class)
class AgentWorkspaceSwitcherTest {

    private val idle = Workspace(id = "idle", name = "Idle project", path = "/idle")
    private val running = Workspace(id = "running", name = "Running project", path = "/running")

    @Test
    fun `hovering a recent workspace shows a remove button, disabled while its agent runs`() {
        val removed = mutableListOf<String>()
        val selected = mutableListOf<String>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceMenu(
                        expanded = true,
                        recentWorkspaces = listOf(WorkspaceEntry(idle, isDirectory = true), WorkspaceEntry(running, isDirectory = true)),
                        totalCount = 3,
                        width = 320.dp,
                        onDismiss = {},
                        onSelect = { selected += it.id },
                        onRemove = { removed += it.id },
                        onShowAll = {},
                        isWorkspaceRunning = { it == running.id },
                    )
                }
            }

            onAllNodesWithTag(workspaceMenuRemoveTag(idle), useUnmergedTree = true).assertCountEquals(0)

            onNodeWithText("Running project", useUnmergedTree = true).performMouseInput { moveTo(center) }
            onNodeWithTag(workspaceMenuRemoveTag(running), useUnmergedTree = true).assertIsNotEnabled()

            onNodeWithText("Idle project", useUnmergedTree = true).performMouseInput { moveTo(center) }
            onAllNodesWithTag(workspaceMenuRemoveTag(running), useUnmergedTree = true).assertCountEquals(0)
            onNodeWithTag(workspaceMenuRemoveTag(idle), useUnmergedTree = true).performClick()
        }

        assertEquals(listOf("idle"), removed)
        assertEquals(emptyList<String>(), selected)
    }

    @Test
    fun `hovering a recent workspace shows its full path in a tooltip on the right, even when the row cuts it off or hides it`() {
        val longPath = "/Users/someone/projects/" + "very-long-folder-name/".repeat(8) + "workspace"
        val longPathWorkspace = Workspace(id = "long", name = "Long path project", path = longPath)

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    workspaceMenu(
                        expanded = true,
                        recentWorkspaces = listOf(WorkspaceEntry(longPathWorkspace, isDirectory = true), WorkspaceEntry(running, isDirectory = true)),
                        totalCount = 3,
                        width = 320.dp,
                        onDismiss = {},
                        onSelect = {},
                        onRemove = {},
                        onShowAll = {},
                        isWorkspaceRunning = { it == running.id },
                    )
                }
            }

            // The row shows the long path on one line and cuts it off.
            onAllNodesWithText(longPath, useUnmergedTree = true).assertCountEquals(1)
            assertTrue(textLayout(onNodeWithText(longPath, useUnmergedTree = true)).hasVisualOverflow)

            onNodeWithText("Long path project", useUnmergedTree = true).performMouseInput { moveTo(center) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(longPath, useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
            val tooltip = onAllNodesWithText(longPath, useUnmergedTree = true)[1]
            assertFalse(textLayout(tooltip).hasVisualOverflow)
            // Shown to the right of the row, so it doesn't cover the row's remove button.
            val row = onNodeWithText("Long path project").fetchSemanticsNode().boundsInWindow
            assertTrue(tooltip.fetchSemanticsNode().boundsInWindow.left >= row.right)

            // A running workspace shows "Running" instead of its path; the tooltip still has it.
            onAllNodesWithText(running.path, useUnmergedTree = true).assertCountEquals(0)
            onNodeWithText("Running project", useUnmergedTree = true).performMouseInput { moveTo(center) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(running.path, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test
    fun `all workspaces dialog lists one workspace per row and is at most 640dp wide in a wide window`() {
        val missing = Workspace(id = "missing", name = "Missing project", path = "/missing", isPinned = true)
        val selected = mutableListOf<String>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.allWorkspacesDialogSize()) {
                            workspaceList(
                                entries = listOf(
                                    WorkspaceEntry(idle, isDirectory = true),
                                    WorkspaceEntry(running, isDirectory = true),
                                    WorkspaceEntry(missing, isDirectory = false),
                                ),
                                currentWorkspaceId = idle.id,
                                onSelect = { selected += it.id },
                                onPin = {},
                                onRename = {},
                                onReveal = {},
                                onRemove = {},
                                modifier = Modifier.fillMaxWidth().testTag("list"),
                                isWorkspaceRunning = { it == running.id },
                            )
                        }
                    }
                }
            }

            assertTrue(onRoot().getBoundsInRoot().width > 640.dp)
            val list = onNodeWithTag("list").getBoundsInRoot()
            assertEquals(640.dp, list.width)

            // Full-width rows stacked top to bottom.
            val rows = listOf(idle, running, missing).map { onNodeWithTag(workspaceListRowTag(it)).getBoundsInRoot() }
            rows.forEach { assertEquals(list.width, it.width) }
            rows.zipWithNext().forEach { (above, below) -> assertTrue(below.top >= above.bottom) }

            val bodySize = createCustomTypography(FontSettings()).bodyMedium.fontSize
            listOf(idle, running, missing).forEach { workspace ->
                val name = textLayout(onNodeWithText(workspace.name, useUnmergedTree = true))
                assertEquals(bodySize, name.layoutInput.style.fontSize, workspace.name)
            }

            onNodeWithText("Agent running", useUnmergedTree = true).assertExists()
            onNodeWithText("Folder not found", useUnmergedTree = true).assertExists()
            onNodeWithTag(workspaceListRowTag(running)).performClick()
        }

        assertEquals(listOf("running"), selected)
    }

    @Test
    fun `New opens a menu that adds a folder or clones a repository`() {
        val calls = mutableListOf<String>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    newWorkspaceButton(onAddFolder = { calls += "folder" }, onCloneRepository = { calls += "clone" })
                }
            }

            onAllNodesWithTag(NEW_WORKSPACE_FOLDER_TAG).assertCountEquals(0)
            onNodeWithTag(NEW_WORKSPACE_BUTTON_TAG).performClick()
            onNodeWithText("Workspace from existing sources…").assertExists()
            onNodeWithText("Clone a Git repository…").assertExists()
            onNodeWithTag(NEW_WORKSPACE_FOLDER_TAG).performClick()
            onAllNodesWithTag(NEW_WORKSPACE_FOLDER_TAG).assertCountEquals(0)

            onNodeWithTag(NEW_WORKSPACE_BUTTON_TAG).performClick()
            onNodeWithTag(NEW_WORKSPACE_CLONE_TAG).performClick()
        }

        assertEquals(listOf("folder", "clone"), calls)
    }

    @Test
    fun `the clone dialog starts beside the current workspace, or at home when that folder is gone`(@TempDir tempDir: Path) {
        val workspace = tempDir.resolve("project").also { it.toFile().mkdirs() }

        assertEquals(tempDir.toString(), cloneStartFolder(workspace.toString()))
        assertEquals(System.getProperty("user.home"), cloneStartFolder(tempDir.resolve("gone").resolve("project").toString()))
    }

    private fun textLayout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }
}
