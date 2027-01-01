/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.model.MAX_RECENT_WORKSPACES
import io.askimo.ui.agent.model.WorkspaceEntry
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
@AskimoTestHome
class AgentWorkspaceSwitcherStateTest {

    @TempDir
    lateinit var tempDir: Path

    private val repository get() = DatabaseManager.getInstance().getWorkspaceRepository()

    @BeforeEach
    fun openDatabaseInTestHome() = DatabaseManager.reset()

    @AfterEach
    fun closeDatabase() = DatabaseManager.reset()

    @Test
    fun `a running agent wins over a missing folder`() {
        assertEquals(WorkspaceAvailability.AVAILABLE, workspaceAvailability(isRunning = false, isDirectory = true))
        assertEquals(WorkspaceAvailability.MISSING, workspaceAvailability(isRunning = false, isDirectory = false))
        assertEquals(WorkspaceAvailability.RUNNING, workspaceAvailability(isRunning = true, isDirectory = true))
        assertEquals(WorkspaceAvailability.RUNNING, workspaceAvailability(isRunning = true, isDirectory = false))
    }

    @Test
    fun `recent workspaces leave out the current one and list the most recently used first, up to the limit`() {
        val entries = (1..MAX_RECENT_WORKSPACES + 2).map { index -> entry("w$index", lastUsedAt = index.toLong()) }

        val recent = recentWorkspaceEntries(entries, currentWorkspaceId = "w7")

        assertEquals(listOf("w6", "w5", "w4", "w3", "w2"), recent.map { it.workspace.id })
    }

    @Test
    fun `the gallery filters by name or path ignoring case, by pinned, and sorts pinned first then by name`() {
        val zeta = entry("zeta", name = "zeta", path = "/code/zeta")
        val alpha = entry("alpha", name = "Alpha", path = "/code/alpha")
        val beta = entry("beta", name = "beta", path = "/work/Client", isPinned = true)
        val all = listOf(zeta, alpha, beta)

        assertEquals(all, filterWorkspaceEntries(all, " ", isShowingPinnedOnly = false, isSortedByName = false))
        assertEquals(listOf(alpha), filterWorkspaceEntries(all, "ALP", isShowingPinnedOnly = false, isSortedByName = false))
        assertEquals(listOf(beta), filterWorkspaceEntries(all, "client", isShowingPinnedOnly = false, isSortedByName = false))
        assertEquals(listOf(zeta, alpha), filterWorkspaceEntries(all, "/code", isShowingPinnedOnly = false, isSortedByName = false))
        assertEquals(listOf(beta), filterWorkspaceEntries(all, "", isShowingPinnedOnly = true, isSortedByName = false))
        assertEquals(emptyList<WorkspaceEntry>(), filterWorkspaceEntries(all, "alpha", isShowingPinnedOnly = true, isSortedByName = false))
        assertEquals(listOf(beta, alpha, zeta), filterWorkspaceEntries(all, "", isShowingPinnedOnly = false, isSortedByName = true))
    }

    @Test
    fun `loading marks workspaces whose folder is gone`() {
        val present = Files.createDirectories(tempDir.resolve("present")).toString()
        val gone = tempDir.resolve("gone").toString()
        val state = AgentWorkspaceSwitcherState()

        runBlocking {
            state.loadWorkspaces(
                findAll = { listOf(Workspace(id = "p", name = "p", path = present), Workspace(id = "g", name = "g", path = gone)) },
                context = EmptyCoroutineContext,
            )
        }

        assertEquals(listOf(true, false), state.workspaces.map { it.isDirectory })
        assertEquals(0, state.refreshKey)
    }

    @Test
    fun `selecting opens another workspace but not the current one, and closes the menu and the gallery`() {
        val state = AgentWorkspaceSwitcherState()
        val opened = mutableListOf<File>()
        val other = Workspace(id = "other", name = "Other", path = "/other")

        state.showWorkspaceMenu()
        state.selectWorkspace(other, currentWorkspaceId = "current", onSelectWorkspace = { opened += it })
        assertEquals(listOf(File("/other")), opened)
        assertFalse(state.isWorkspaceMenuVisible)

        state.openGallery()
        state.selectWorkspace(other, currentWorkspaceId = "other", onSelectWorkspace = { opened += it })
        assertEquals(1, opened.size)
        assertFalse(state.isGalleryVisible)
    }

    @Test
    fun `opening the gallery closes the menu and clears the search and pinned filter but keeps the sort`() {
        val state = AgentWorkspaceSwitcherState()
        state.showWorkspaceMenu()
        state.searchText = "old"
        state.isShowingPinnedOnly = true
        state.isSortMenuExpanded = true
        state.selectSort(byName = true)

        state.openGallery()

        assertTrue(state.isGalleryVisible)
        assertFalse(state.isWorkspaceMenuVisible)
        assertEquals("", state.searchText)
        assertFalse(state.isShowingPinnedOnly)
        assertTrue(state.isSortedByName)
        assertFalse(state.isSortMenuExpanded)
    }

    @Test
    fun `adding or cloning a workspace opens it, closes the gallery and the clone dialog, and reloads`() {
        val state = AgentWorkspaceSwitcherState()
        val opened = mutableListOf<File>()

        state.openGallery()
        state.addWorkspace(File("/added"), onSelectWorkspace = { opened += it })
        assertFalse(state.isGalleryVisible)
        assertEquals(1, state.refreshKey)

        state.openGallery()
        state.openCloneDialog()
        state.onCloned(File("/cloned"), onSelectWorkspace = { opened += it })
        assertFalse(state.isCloneDialogVisible)
        assertFalse(state.isGalleryVisible)
        assertEquals(2, state.refreshKey)
        assertEquals(listOf(File("/added"), File("/cloned")), opened)

        state.openCloneDialog()
        state.dismissCloneDialog()
        assertFalse(state.isCloneDialogVisible)
        assertEquals(2, state.refreshKey)
    }

    @Test
    fun `pinning flips the pin and reloads`() {
        val state = AgentWorkspaceSwitcherState()
        val calls = mutableListOf<Pair<String, Boolean>>()

        runBlocking {
            state.togglePin(Workspace(id = "a", name = "a", path = "/a"), { id, pinned -> calls += id to pinned }, EmptyCoroutineContext)
            state.togglePin(Workspace(id = "b", name = "b", path = "/b", isPinned = true), { id, pinned -> calls += id to pinned }, EmptyCoroutineContext)
        }

        assertEquals(listOf("a" to true, "b" to false), calls)
        assertEquals(2, state.refreshKey)
    }

    @Test
    fun `renaming closes the dialog and reloads, and a failed rename throws and keeps the dialog open`() {
        val state = AgentWorkspaceSwitcherState()
        val target = Workspace(id = "a", name = "Old", path = "/a")

        state.startRename(target)
        assertSame(target, state.renameTarget)
        assertEquals("Old", state.renameText)

        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { state.rename(target, "New", { _, _ -> false }, EmptyCoroutineContext) }
        }
        assertEquals("Workspace could not be renamed: a", error.message)
        assertSame(target, state.renameTarget)
        assertEquals(0, state.refreshKey)

        val renamed = mutableListOf<Pair<String, String>>()
        runBlocking {
            state.rename(target, "New", { id, name -> renamed.add(id to name) }, EmptyCoroutineContext)
        }
        assertEquals(listOf("a" to "New"), renamed)
        assertNull(state.renameTarget)
        assertEquals(1, state.refreshKey)

        state.startRename(target)
        state.dismissRename()
        assertNull(state.renameTarget)
        assertEquals(1, state.refreshKey)
    }

    @Test
    fun `asking to remove closes the menu, and only a completed removal reloads`() {
        val state = AgentWorkspaceSwitcherState()
        val target = Workspace(id = "a", name = "a", path = "/a")

        state.showWorkspaceMenu()
        state.requestRemove(target)
        assertFalse(state.isWorkspaceMenuVisible)
        assertSame(target, state.removeTarget)

        state.dismissRemove()
        assertNull(state.removeTarget)
        assertEquals(0, state.refreshKey)

        state.requestRemove(target)
        state.onRemoved()
        assertNull(state.removeTarget)
        assertEquals(1, state.refreshKey)
    }

    @Test
    fun `all workspaces searches, filters pinned ones, sorts by name and opens the clicked workspace`() {
        val alpha = workspace("alpha", "Alpha")
        val beta = workspace("beta", "Beta").also { repository.setPinned(it.id, true) }
        val gamma = workspace("gamma", "Gamma")
        val opened = mutableListOf<File>()

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentWorkspaceSwitcher(currentWorkspace = alpha, onSelectWorkspace = { opened += it }, showAllRequestKey = 1)
                }
            }
            waitForRows(alpha, beta, gamma)
            onNodeWithText("All workspaces (3)").assertExists()

            onNode(hasSetTextAction()).performTextInput("GAM")
            assertShown(gamma, hidden = listOf(alpha, beta))
            onNode(hasSetTextAction()).performTextReplacement("")
            assertShown(alpha, beta, gamma)

            onNodeWithText("Pinned").performClick()
            assertShown(beta, hidden = listOf(alpha, gamma))
            onNodeWithText("All").performClick()
            assertShown(alpha, beta, gamma)

            onNodeWithText("Sort: Recently used").performClick()
            onNodeWithText("Name A–Z").performClick()
            onNodeWithText("Sort: Name A–Z").assertExists()
            val tops = listOf(beta, alpha, gamma).map { onNodeWithTag(workspaceListRowTag(it)).getBoundsInRoot().top }
            assertEquals(tops.sorted(), tops)

            onNodeWithTag(workspaceListRowTag(gamma)).performClick()
            waitForIdle()
            onAllNodesWithTag(workspaceListRowTag(gamma)).assertCountEquals(0)
        }

        assertEquals(listOf(File(gamma.path)), opened)
    }

    @Test
    fun `all workspaces pins and renames a workspace from its menu, and reports each change`() {
        val alpha = workspace("alpha", "Alpha")
        val gamma = workspace("gamma", "Gamma")
        var changes = 0

        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    agentWorkspaceSwitcher(
                        currentWorkspace = alpha,
                        onSelectWorkspace = {},
                        showAllRequestKey = 1,
                        onWorkspacesChanged = { changes++ },
                    )
                }
            }
            waitForRows(alpha, gamma)

            openRowMenu(gamma)
            onNodeWithText("Pin workspace").performClick()
            waitUntil(timeoutMillis = 5_000) { changes == 1 }
            onNodeWithText("Pinned").performClick()
            assertShown(gamma, hidden = listOf(alpha))

            openRowMenu(gamma)
            onNodeWithText("Rename").performClick()
            onNodeWithText("Rename workspace").assertExists()
            onNode(hasSetTextAction() and hasText("Gamma")).performTextReplacement("  Gamma renamed  ")
            onNodeWithText("Rename").performClick()
            waitUntil(timeoutMillis = 5_000) { changes == 2 }
            waitUntil(timeoutMillis = 5_000) {
                onAllNodes(hasText("Gamma renamed") and hasAnyAncestor(hasTestTag(workspaceListRowTag(gamma))), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }

        val stored = repository.findAll().single { it.id == gamma.id }
        assertEquals("Gamma renamed", stored.name)
        assertTrue(stored.isPinned)
    }

    private fun workspace(folder: String, name: String): Workspace = repository.upsertByPath(Files.createDirectories(tempDir.resolve(folder)).toFile(), name)

    private fun entry(
        id: String,
        name: String = id,
        path: String = "/$id",
        lastUsedAt: Long = 0,
        isPinned: Boolean = false,
    ) = WorkspaceEntry(
        Workspace(id = id, name = name, path = path, lastUsedAt = Instant.fromEpochMilliseconds(lastUsedAt), isPinned = isPinned),
        isDirectory = true,
    )

    private fun ComposeUiTest.waitForRows(vararg workspaces: Workspace) = waitUntil(timeoutMillis = 5_000) {
        workspaces.all { onAllNodesWithTag(workspaceListRowTag(it)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.assertShown(vararg shown: Workspace, hidden: List<Workspace> = emptyList()) {
        waitForIdle()
        shown.forEach { onNodeWithTag(workspaceListRowTag(it)).assertExists() }
        hidden.forEach { onAllNodesWithTag(workspaceListRowTag(it)).assertCountEquals(0) }
    }

    private fun ComposeUiTest.openRowMenu(workspace: Workspace) {
        onNode(hasContentDescription("Switch workspace") and hasAnyAncestor(hasTestTag(workspaceListRowTag(workspace))))
            .performClick()
    }
}
