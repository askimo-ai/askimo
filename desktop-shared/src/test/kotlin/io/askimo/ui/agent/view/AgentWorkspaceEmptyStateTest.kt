/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentWorkspaceEmptyStateTest {

    private val repository get() = DatabaseManager.getInstance().getWorkspaceRepository()

    // The singleton may still point at the home of an earlier test class.
    @BeforeEach
    fun openDatabaseInTestHome() = DatabaseManager.reset()

    @AfterEach
    fun closeDatabase() = DatabaseManager.reset()

    private fun workspaceIn(root: Path, name: String): Workspace = repository.upsertByPath(root.resolve(name).toFile().apply { mkdirs() })

    @Test
    fun `the empty state offers cloning a repository beside choosing a folder`() {
        var cloneRequests = 0

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentWorkspaceEmptyState(onSelectWorkspace = {}, onCloneRepository = { cloneRequests++ })
                }
            }

            onAllNodesWithTag(EMPTY_STATE_FOLDER_TAG).assertCountEquals(1)
            onNodeWithText("Choose Folder…").assertExists()
            onNodeWithText("Clone a Git repository…").assertExists()
            onNodeWithTag(EMPTY_STATE_CLONE_TAG).performClick()
        }

        assertEquals(1, cloneRequests)
    }

    @Test
    fun `hovering a recent workspace offers to remove it, which asks first and keeps the folder`(@TempDir root: Path) {
        val kept = workspaceIn(root, "kept")
        val removed = workspaceIn(root, "removed")
        var changes = 0

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentWorkspaceEmptyState(
                        onSelectWorkspace = {},
                        onCloneRepository = {},
                        onWorkspacesChanged = { changes++ },
                        isWorkspaceRunning = { false },
                    )
                }
            }
            waitUntil { onAllNodesWithTag(emptyStateWorkspaceTag(removed)).fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithTag(emptyStateRemoveTag(removed), useUnmergedTree = true).assertCountEquals(0)

            onNodeWithTag(emptyStateWorkspaceTag(removed)).performMouseInput { moveTo(center) }
            onNodeWithTag(emptyStateRemoveTag(removed), useUnmergedTree = true).performClick()
            onNodeWithText("Cancel").performClick()
            onAllNodesWithTag(REMOVE_WORKSPACE_CONFIRM_TAG).assertCountEquals(0)
            assertNotNull(repository.findById(removed.id))

            onNodeWithTag(emptyStateRemoveTag(removed), useUnmergedTree = true).performClick()
            onNodeWithTag(REMOVE_WORKSPACE_CONFIRM_TAG).performClick()
            waitUntil { onAllNodesWithTag(emptyStateWorkspaceTag(removed)).fetchSemanticsNodes().isEmpty() }
            onAllNodesWithTag(emptyStateWorkspaceTag(kept)).assertCountEquals(1)
        }

        assertNull(repository.findById(removed.id))
        assertNotNull(repository.findById(kept.id))
        assertEquals(true, root.resolve("removed").toFile().isDirectory)
        assertEquals(1, changes)
    }

    @Test
    fun `a workspace whose agent is running cannot be removed`(@TempDir root: Path) {
        val running = workspaceIn(root, "running")

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentWorkspaceEmptyState(
                        onSelectWorkspace = {},
                        onCloneRepository = {},
                        isWorkspaceRunning = { it == running.id },
                    )
                }
            }
            waitUntil { onAllNodesWithTag(emptyStateWorkspaceTag(running)).fetchSemanticsNodes().isNotEmpty() }

            onNodeWithTag(emptyStateWorkspaceTag(running)).performMouseInput { moveTo(center) }
            onNodeWithTag(emptyStateRemoveTag(running), useUnmergedTree = true).assertIsNotEnabled()
        }

        assertNotNull(repository.findById(running.id))
    }
}
