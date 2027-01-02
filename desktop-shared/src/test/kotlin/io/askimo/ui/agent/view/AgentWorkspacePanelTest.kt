/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchRequest
import io.askimo.core.search.workspace.WorkspaceSearcher
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.navigation.state.CodeNavigationController
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.search.state.WorkspaceSearchControllerTest.MemoryWorkspaceSearchHistory
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentWorkspacePanelTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `the panel shows usages while they are open and exist, else search while open, else files`() {
        assertEquals(WorkspacePanelMode.USAGES, workspacePanelMode(isUsagesVisible = true, hasUsages = true, isSearchVisible = true))
        assertEquals(WorkspacePanelMode.SEARCH, workspacePanelMode(isUsagesVisible = true, hasUsages = false, isSearchVisible = true))
        assertEquals(WorkspacePanelMode.SEARCH, workspacePanelMode(isUsagesVisible = false, hasUsages = true, isSearchVisible = true))
        assertEquals(WorkspacePanelMode.FILES, workspacePanelMode(isUsagesVisible = true, hasUsages = false, isSearchVisible = false))
        assertEquals(WorkspacePanelMode.FILES, workspacePanelMode(isUsagesVisible = false, hasUsages = false, isSearchVisible = false))
    }

    @Test
    fun `the mode tabs switch between files and search, and usages only shows when there are some`() {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        Files.writeString(root.resolve("Main.kt"), "fun main() {}\n")
        lateinit var search: WorkspaceSearchController

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    search = remember { WorkspaceSearchController(root.toFile(), scope, NoSearcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    val navigation = remember { CodeNavigationController(root.toFile(), scope) }
                    panel(root, search, navigation, isExpanded = true, onExpandedChange = {})
                }
            }

            onNodeWithTag(modeTag("Files")).assertIsSelected()
            onNodeWithTag(modeTag("Search")).assertIsNotSelected()
            onAllNodesWithTag(modeTag("Usages")).assertCountEquals(0)

            onNodeWithTag(modeTag("Search")).performClick()
            assertTrue(search.isVisible)
            onNodeWithTag(modeTag("Search")).assertIsSelected()
            onNodeWithTag(modeTag("Files")).assertIsNotSelected()

            onNodeWithTag(modeTag("Files")).performClick()
            assertFalse(search.isVisible)
            onNodeWithTag(modeTag("Files")).assertIsSelected()
        }
    }

    @Test
    fun `the panel collapses and expands from its buttons, and a workspace refresh expands it`() {
        val root = Files.createDirectories(tempDir.resolve("workspace"))
        var isExpanded by mutableStateOf(true)
        var refreshKey by mutableIntStateOf(0)
        val changes = mutableListOf<Boolean>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    val scope = rememberCoroutineScope()
                    val search = remember { WorkspaceSearchController(root.toFile(), scope, NoSearcher, { emptyList() }, { 0L }, history = MemoryWorkspaceSearchHistory()) }
                    val navigation = remember { CodeNavigationController(root.toFile(), scope) }
                    panel(
                        root = root,
                        search = search,
                        navigation = navigation,
                        isExpanded = isExpanded,
                        refreshKey = refreshKey,
                        onExpandedChange = {
                            changes += it
                            isExpanded = it
                        },
                    )
                }
            }

            onNodeWithContentDescription("Collapse panel").performClick()
            waitForIdle()
            assertFalse(isExpanded)
            onAllNodesWithTag(modeTag("Files")).assertCountEquals(0)

            onNodeWithContentDescription("Expand panel").performClick()
            waitForIdle()
            assertTrue(isExpanded)
            onAllNodesWithContentDescription("Expand panel").assertCountEquals(0)

            isExpanded = false
            waitForIdle()
            refreshKey++
            waitForIdle()
            assertTrue(isExpanded)
        }

        assertEquals(listOf(false, true, true), changes)
    }

    @Composable
    private fun panel(
        root: Path,
        search: WorkspaceSearchController,
        navigation: CodeNavigationController,
        isExpanded: Boolean,
        onExpandedChange: (Boolean) -> Unit,
        refreshKey: Int = 0,
    ) {
        agenticWorkspacePanel(
            workDir = root.toFile(),
            vcs = NoOpWorkspaceVcsStatusProvider,
            workDirRefreshKey = refreshKey,
            panelWidth = 320.dp,
            isExpanded = isExpanded,
            activePath = null,
            revealOpenFileRequestKey = 0,
            onRevealOpenFile = {},
            onExpandedChange = onExpandedChange,
            onPanelWidthChange = {},
            onPanelWidthChangeEnd = {},
            onOpenFile = {},
            onOpenTerminal = {},
            onQuickOpenFile = {},
            onFileRenamed = { _, _ -> },
            onFileDeleted = {},
            searchController = search,
            onOpenSearchMatch = { _, _ -> },
            onFindInFolder = {},
            navigationController = navigation,
            onOpenUsage = { _, _ -> },
        )
    }

    private fun modeTag(label: String) = "workspace-panel-mode:$label"

    private object NoSearcher : WorkspaceSearcher {
        override fun search(request: WorkspaceSearchRequest, openBuffers: List<OpenBufferSnapshot>): Flow<WorkspaceSearchEvent> = flowOf(WorkspaceSearchEvent.Completed(0, 0, isTruncated = false))
    }
}
