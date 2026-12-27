/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsDiffSide
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsWorktreeEntry
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.action.GitWriteDocuments
import io.askimo.ui.agent.git.model.BASE_OID
import io.askimo.ui.agent.git.model.DETECTED_BASE
import io.askimo.ui.agent.git.model.FakeRepoVcs
import io.askimo.ui.agent.git.model.HEAD_OID
import io.askimo.ui.agent.git.model.MERGE_COMMIT
import io.askimo.ui.agent.git.model.OLDER_COMMIT
import io.askimo.ui.agent.git.model.STASHES
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoView
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentGitRepoDialogTest {

    @Test
    fun `choosing a base saves its full ref, Reset clears it, and a saved base that is gone is dropped`(@TempDir tempDir: Path) = runComposeUiTest {
        ApplicationPreferences.setGitBaseRef(tempDir, "refs/heads/gone")
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }

        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/main · 1 behind") }
        onNodeWithText("Saved base gone no longer exists").assertExists()
        assertNull(ApplicationPreferences.getGitBaseRef(tempDir))
        waitUntil(timeoutMillis = 5_000) { hasText("Uncommitted: 3") }

        onNodeWithTag(GIT_REPO_BASE_PICKER_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("origin/develop") }
        onNodeWithText("Reset to detected").assertDoesNotExist()
        onNodeWithText("origin/develop").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/develop · 1 behind") }
        assertEquals("refs/remotes/origin/develop", ApplicationPreferences.getGitBaseRef(tempDir))
        assertEquals("refs/remotes/origin/develop", vcs.repository.savedBases.last())
        onNodeWithText("Saved base gone no longer exists").assertDoesNotExist()

        onNodeWithTag(GIT_REPO_BASE_PICKER_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Reset to detected") }
        onNodeWithText("Reset to detected").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/main · 1 behind") }
        assertNull(ApplicationPreferences.getGitBaseRef(tempDir))
        assertNull(vcs.repository.savedBases.last())
    }

    @Test
    fun `an open base picker loads the branches again when HEAD moves`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/main · 1 behind") }
        onNodeWithTag(GIT_REPO_BASE_PICKER_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("origin/develop") }

        vcs.snapshot.value = VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = "c".repeat(40))))

        waitUntil(timeoutMillis = 5_000) { vcs.repository.branchLoads.get() == 2 }
        waitUntil(timeoutMillis = 5_000) { hasText("origin/develop") }
    }

    @Test
    fun `Commits lists the branch's commits and shows the chosen file's change in the chosen commit`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val terminal = CopyOnWriteArrayList<Pair<Path, VcsCommit>>()
        val dismissed = AtomicInteger()
        setContent {
            themed {
                dialog(tempDir, vcs, onOpenCommitInTerminal = { root, commit -> terminal += root to commit }, onDismiss = dismissed::incrementAndGet)
            }
        }

        // The newest commit is selected, with its first file.
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, DETECTED_BASE.oid, folder = null)), vcs.repository.logQueries)
        assertEquals(MERGE_COMMIT.id to OLDER_COMMIT.id, vcs.repository.fileRequests.single())
        assertEquals(1, onAllNodesWithText("Merge").fetchSemanticsNodes().size, "only the merge commit is tagged")

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in eeee") }
        assertEquals(OLDER_COMMIT.id to BASE_OID, vcs.repository.fileRequests.last())

        onNodeWithText("docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in eeee") }
        assertEquals(Triple(OLDER_COMMIT.id, BASE_OID, listOf("docs/Old.md", "docs/Guide.md")), vcs.patchRequests.last())

        // The line numbers belong to the commit, not to the file on disk.
        onNodeWithText("docs/Guide.md in eeee").performMouseInput { doubleClick() }
        waitForIdle()
        assertEquals(0, dismissed.get())
        assertTrue(terminal.isEmpty())

        // Another commit shows the file chosen last.
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, MERGE_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in ffff") }

        textIn(GIT_REPO_COMMIT_DETAILS_TEST_TAG, "Open in Terminal").performClick()
        assertEquals(listOf(tempDir to MERGE_COMMIT), terminal)
    }

    @Test
    fun `Commits keeps the chosen commit on Refresh, and lists the new HEAD's commits when HEAD moves`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText(OLDER_COMMIT.subject) }
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in eeee") }

        onNodeWithContentDescription("Refresh").performClick()
        waitUntil(timeoutMillis = 5_000) { vcs.repository.logQueries.size == 2 }
        waitForIdle()
        textIn(GIT_REPO_COMMIT_DETAILS_TEST_TAG, OLDER_COMMIT.subject).assertExists()

        vcs.repository.head = NEW_HEAD
        vcs.repository.commits = emptyList()
        vcs.snapshot.value = VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = NEW_HEAD)))

        waitUntil(timeoutMillis = 5_000) { hasText("No commits since origin/main") }
        assertEquals(VcsLogQuery(tempDir, NEW_HEAD, DETECTED_BASE.oid, folder = null), vcs.repository.logQueries.last())
        assertFalse(hasText(OLDER_COMMIT.subject))
    }

    @Test
    fun `Compare shows the changes since the merge base, and opens lines only when the new side is the working tree`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val opened = CopyOnWriteArrayList<Pair<Path, Int?>>()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.COMPARE, onOpenFile = { path, line -> opened += path to line }) } }

        // The first file is selected.
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at aaaa") }
        onNodeWithText("2 files · +4 −1 since bbbbbbb").assertExists()
        assertEquals(listOf(BASE_OID to HEAD_OID), vcs.repository.rangeFileRequests)
        assertEquals(Triple(VcsDiffSide.Commit(BASE_OID), VcsDiffSide.Commit(HEAD_OID), listOf("src/Main.kt")), vcs.repository.rangePatchRequests.last())
        assertTrue(vcs.repository.logQueries.isEmpty(), "Commits loads only when it is shown")

        textIn(GIT_REPO_COMPARE_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }
        assertEquals(listOf("docs/Old.md", "docs/Guide.md"), vcs.repository.rangePatchRequests.last().third)

        // The line numbers belong to HEAD, not to the file on disk.
        onNodeWithText("docs/Guide.md at aaaa").performMouseInput { doubleClick() }
        waitForIdle()
        assertTrue(opened.isEmpty())

        onNodeWithTag(GIT_REPO_COMPARE_UNCOMMITTED_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at worktree") }
        assertEquals(BASE_OID to null, vcs.repository.rangeFileRequests.last())
        assertEquals(VcsDiffSide.WorkingTree, vcs.repository.rangePatchRequests.last().second)

        onNodeWithText("docs/Guide.md at worktree").performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { opened.isNotEmpty() }
        assertEquals(listOf(tempDir.resolve("docs/Guide.md") to 1), opened)

        textIn(GIT_REPO_COMPARE_DETAILS_TEST_TAG, "Open File").performClick()
        assertEquals(tempDir.resolve("docs/Guide.md") to null, opened.last())

        // Each side's list loads once.
        onNodeWithTag(GIT_REPO_COMPARE_UNCOMMITTED_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }
        assertEquals(2, vcs.repository.rangeFileRequests.size)
    }

    @Test
    fun `the view chips switch between the views, and each view keeps its own list and selection`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in eeee") }

        onNodeWithText("Compare").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at aaaa") }
        textIn(GIT_REPO_COMPARE_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }

        // History lists the whole history of HEAD, which needs no base, and selects its own newest commit.
        onNodeWithText("History").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        assertEquals(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = null), vcs.repository.logQueries.last())
        onNodeWithText("Show all files in this commit").assertDoesNotExist()

        onNodeWithText("Commits").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in eeee") }
        onNodeWithText("Compare").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }
        onNodeWithText("History").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        assertEquals(2, vcs.repository.logQueries.size)
        assertEquals(1, vcs.repository.rangeFileRequests.size)
    }

    @Test
    fun `History of a folder lists only its files, until all the commit's files are shown`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY, folder = tempDir.resolve("docs")) } }

        // The newest commit that changed the folder is selected, with the folder's file.
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in ffff") }
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = "docs")), vcs.repository.logQueries)
        onNodeWithText("History · docs").assertIsSelected()
        onNodeWithText("Changed files: 1").assertExists()
        assertFalse(hasText("src/Main.kt"))

        // All files keeps the file shown; each list loads once.
        onNodeWithText("Show all files in this commit").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 2") }
        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "src/Main.kt").assertExists()
        textIn(GIT_REPO_COMMIT_DETAILS_TEST_TAG, "docs/Guide.md in ffff").assertExists()
        onNodeWithText("Show only files in docs").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 1") }
        onNodeWithText("Show all files in this commit").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 2") }
        assertEquals(listOf("docs", null), vcs.repository.fileFolders)

        // Another commit lists the folder's files again.
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in eeee") }
        onNodeWithText("Changed files: 1").assertExists()
        assertEquals("docs", vcs.repository.fileFolders.last())

        // Commits keeps its own list of the whole branch.
        onNodeWithText("Commits").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        assertEquals(VcsLogQuery(tempDir, HEAD_OID, DETECTED_BASE.oid, folder = null), vcs.repository.logQueries.last())
        onNodeWithText("Show all files in this commit").assertDoesNotExist()
        onNodeWithText("History · docs").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in eeee") }
        assertEquals(2, vcs.repository.logQueries.size)
    }

    @Test
    fun `History of a folder that no commit changed says so, and its chip shows the folder's name`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.repository.commits = emptyList()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY, folder = tempDir.resolve("docs").resolve("api")) } }

        waitUntil(timeoutMillis = 5_000) { hasText("No commits changed docs/api") }
        onNodeWithText("History · api").assertIsSelected()
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = "docs/api")), vcs.repository.logQueries)
    }

    @Test
    fun `Changes groups the uncommitted files like git status, and diffs each group between its own sides`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val opened = CopyOnWriteArrayList<Pair<Path, Int?>>()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES, onOpenFile = { path, line -> opened += path to line }) } }

        // The first row is selected: the conflict, compared with HEAD.
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }
        assertEquals(Triple(VcsDiffSide.Commit(HEAD_OID), VcsDiffSide.WorkingTree, listOf("src/Clash.kt")), vcs.repository.rangePatchRequests.last())
        listOf("Conflicts", "Staged", "Not staged", "Untracked").forEach { textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, it).assertExists() }
        // The header counts the listed paths instead of its own count, so the two agree.
        waitUntil(timeoutMillis = 5_000) { hasText("Uncommitted: 6") }
        assertTrue(vcs.repository.logQueries.isEmpty() && vcs.repository.rangeFileRequests.isEmpty(), "the other views load only when shown")

        // Staged compares the index with HEAD. Its line numbers belong to the index, not to the file on disk.
        changeRow("src/Main.kt", 0).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at index") }
        assertEquals(Triple(VcsDiffSide.Commit(HEAD_OID), VcsDiffSide.Index, listOf("src/Main.kt")), vcs.repository.rangePatchRequests.last())
        onNodeWithText("src/Main.kt at index").performMouseInput { doubleClick() }
        waitForIdle()
        assertTrue(opened.isEmpty())

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at index") }
        assertEquals(listOf("docs/Old.md", "docs/Guide.md"), vcs.repository.rangePatchRequests.last().third)

        // Not staged compares the working tree with the index, so a diff line opens the file there.
        changeRow("src/Main.kt", 1).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at worktree") }
        assertEquals(Triple(VcsDiffSide.Index, VcsDiffSide.WorkingTree, listOf("src/Main.kt")), vcs.repository.rangePatchRequests.last())
        onNodeWithText("src/Main.kt at worktree").performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { opened.isNotEmpty() }
        assertEquals(listOf(tempDir.resolve("src/Main.kt") to 1), opened)

        // A deleted file is not on disk to open.
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/Gone.kt").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Gone.kt at worktree") }
        assertFalse(hasText("Open File"))
    }

    @Test
    fun `an untracked file has no diff, a click on a row only selects it, and a double-click opens its file`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val opened = CopyOnWriteArrayList<Pair<Path, Int?>>()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES, onOpenFile = { path, line -> opened += path to line }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }
        val patchLoads = vcs.repository.rangePatchRequests.size

        // A folder is listed once, and is not a file to open.
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "build/").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("New folder, not tracked yet.") }
        assertFalse(hasText("Open File"))

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "notes.txt").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("New file, not tracked yet.") }
        assertEquals(patchLoads, vcs.repository.rangePatchRequests.size, "an untracked file has no diff to load")
        assertTrue(opened.isEmpty())
        textIn(GIT_REPO_CHANGES_DETAILS_TEST_TAG, "Open File").performClick()
        assertEquals(listOf(tempDir.resolve("notes.txt") to null), opened)

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "build/").performMouseInput { doubleClick() }
        waitForIdle()
        assertEquals(1, opened.size)

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/Clash.kt").performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { opened.size == 2 }
        assertEquals(tempDir.resolve("src/Clash.kt") to null, opened.last())
    }

    @Test
    fun `Changes reloads on Refresh and keeps the chosen file, in another group once it moved there`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }
        changeRow("src/Main.kt", 1).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at worktree") }

        // The unstaged edit was staged, so the file is only in Staged now.
        vcs.repository.worktree = listOf(VcsWorktreeEntry("src/Main.kt", previousPath = null, index = 'M', worktree = '.', status = VcsFileStatus.MODIFIED))
        onNodeWithContentDescription("Refresh").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at index") }
        assertEquals(2, vcs.repository.worktreeLoads.get())
        assertFalse(hasText("Not staged"))
        waitUntil(timeoutMillis = 5_000) { hasText("Uncommitted: 1") }

        // Showing the view again does not reload it.
        onNodeWithText("Commits").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        onNodeWithText("Changes").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at index") }
        assertEquals(2, vcs.repository.worktreeLoads.get())
    }

    @Test
    fun `a repository without commits shows only Changes, whose staged files are all new`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "main", headOid = null))))
        vcs.repository.head = null
        vcs.repository.worktree = listOf(VcsWorktreeEntry("src/Main.kt", previousPath = null, index = 'A', worktree = '.', status = VcsFileStatus.ADDED))
        setContent { themed { dialog(tempDir, vcs) } }

        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at index") }
        assertEquals(Triple(VcsDiffSide.Empty, VcsDiffSide.Index, listOf("src/Main.kt")), vcs.repository.rangePatchRequests.last())
        onNodeWithText("No commits yet").assertExists()
        onNodeWithTag(GIT_REPO_BASE_PICKER_TEST_TAG).assertDoesNotExist()
        onNodeWithText("Changes").assertIsEnabled().assertIsSelected()
        onNodeWithText("Compare").assertIsNotEnabled()
        onNodeWithText("History").assertIsNotEnabled()
        onNodeWithText("Commits").assertIsNotEnabled().performClick()
        waitForIdle()
        assertTrue(vcs.repository.logQueries.isEmpty())

        // The first commit brings back the view the dialog opened on.
        vcs.repository.head = HEAD_OID
        vcs.snapshot.value = VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "main", headOid = HEAD_OID)))
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
    }

    @Test
    fun `Add Branch Diff to Agent sends an overview and the whole patch, and says when the attachments are full`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val added = CopyOnWriteArrayList<AgentAttachment>()
        val isAccepted = AtomicBoolean(false)
        val limitText = "Attachment limit reached. Remove an attachment before adding this diff."
        setContent {
            themed {
                dialog(tempDir, vcs, view = AgentGitRepoView.COMPARE, onAddToAgent = {
                    added += it
                    isAccepted.get()
                })
            }
        }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at aaaa") }

        onNodeWithText("Add Branch Diff to Agent").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(limitText) }

        isAccepted.set(true)
        onNodeWithText("Add Branch Diff to Agent").performClick()
        waitUntil(timeoutMillis = 5_000) { added.size == 2 && !hasText(limitText) }

        val attachment = added.last()
        assertEquals("branch feature compared with origin/main, merge base bbbbbbb", attachment.patchLabel)
        assertEquals(".", attachment.relativePath)
        assertEquals(VcsLogQuery(tempDir, HEAD_OID, DETECTED_BASE.oid, folder = null), vcs.repository.logQueries.last())
        assertEquals(Triple(VcsDiffSide.Commit(BASE_OID), VcsDiffSide.Commit(HEAD_OID), emptyList<String>()), vcs.repository.rangePatchRequests.last())
        assertEquals(
            listOf(
                "Full diff: git diff $BASE_OID $HEAD_OID",
                "Commits (2, newest first):",
                "fffffff Merge the docs branch",
                "eeeeeee Write the guide",
                "Changed files (2, +4 -1):",
                "M src/Main.kt +3 -1",
                "R docs/Old.md -> docs/Guide.md +1 -0",
                "",
                "diff --git a/src/Main.kt b/src/Main.kt",
            ),
            attachment.patchContent.orEmpty().lines().take(9),
        )
    }

    @Test
    fun `Fetch says why it is disabled while the agent runs, runs one at a time, and shows the new count once the summary reloads`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val gate = CompletableDeferred<Unit>()
        vcs.repository.fetchGate = gate
        var isAgentRunning by mutableStateOf(true)
        setContent { themed { dialog(tempDir, vcs, isAgentRunning = isAgentRunning) } }
        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/main · 1 behind") }

        onNodeWithText("Fetch").assertIsNotEnabled().performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { hasText("Not available while the agent is running") }

        isAgentRunning = false
        onNodeWithText("Fetch").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { vcs.repository.fetches.get() == 1 }
        onNodeWithText("Fetch").assertIsNotEnabled()

        gate.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { hasText("Fetched · ↓4") }
        onNodeWithText("2 ahead of origin/main · 4 behind").assertExists()
        onNodeWithText("Fetch").assertIsEnabled()
        assertEquals(1, vcs.repository.fetches.get())

        // Git's own report is the caption's tooltip.
        onNodeWithText("Fetched · ↓4").performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("main -> origin/main", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a failed Fetch shows git's message until it is closed, and Run in Terminal runs the same command`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val message = "fatal: 'origin' does not appear to be a git repository"
        vcs.repository.fetchResult = VcsWriteResult.Failed(message, "git fetch --prune")
        val terminals = CopyOnWriteArrayList<Triple<Path, String, String>>()
        setContent {
            themed { dialog(tempDir, vcs, onRunInTerminal = { root, command, title -> terminals += Triple(root, command, title) }) }
        }
        waitUntil(timeoutMillis = 5_000) { hasText("Fetch") }

        onNodeWithText("Fetch").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }
        onNodeWithText(message).assertExists()
        onNodeWithText("Fetched · ↓1").assertDoesNotExist()
        onNodeWithText("Run in Terminal").performClick()
        assertEquals(listOf(Triple(tempDir, "git fetch --prune", "Fetch")), terminals)

        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_WRITE_FAILURE_TEST_TAG))).performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText("Git command failed") }
    }

    @Test
    fun `the menu's Fetch starts once the summary loads, and not while the agent runs`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        var action by mutableStateOf<AgentGitRepoAction?>(AgentGitRepoAction.FETCH)
        var isAgentRunning by mutableStateOf(true)
        setContent { themed { dialog(tempDir, vcs, action = action, isAgentRunning = isAgentRunning) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Fetch") }
        waitForIdle()

        // It does not wait for the agent: the dialog only opens, and its Fetch says why it is disabled.
        isAgentRunning = false
        waitForIdle()
        assertEquals(0, vcs.repository.fetches.get())

        action = null
        waitForIdle()
        action = AgentGitRepoAction.FETCH
        waitUntil(timeoutMillis = 5_000) { hasText("Fetched · ↓4") }
        waitForIdle()
        assertEquals(1, vcs.repository.fetches.get())
    }

    @Test
    fun `the menu's Switch Branch opens the dropdown, and a clean working tree switches without asking`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.uncommitted = VcsRepoResult.Ok(0)
        val changed = CopyOnWriteArrayList<Path>()
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.SWITCH_BRANCH, onWorkingTreeChanged = { changed.add(it) }) } }

        // A remote branch is listed while its local name is free: main is a local branch already, develop is not.
        waitUntil(timeoutMillis = 5_000) { hasText("origin/develop") }
        onNodeWithText("origin/main").assertDoesNotExist()
        onNodeWithTag(GIT_SWITCH_NEW_BRANCH_TEST_TAG).assertTextEquals("New branch from feature…")
        onNodeWithText("main").performClick()

        waitUntil(timeoutMillis = 5_000) { hasText("Switched to main") }
        onNodeWithText("Switch to main?").assertDoesNotExist()
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Local("main")), vcs.repository.switchTargets)
        assertTrue(vcs.repository.stashCommands.isEmpty())
        assertEquals(listOf(tempDir), changed)
    }

    @Test
    fun `with uncommitted changes Switch Branch asks first, and stashes them or keeps them`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Uncommitted: 3") }

        pickSwitchBranch("main")
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to main?") }
        onNodeWithText("You have uncommitted changes.").assertExists()
        onNodeWithText("Cancel").performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText("Switch to main?") }

        pickSwitchBranch("origin/develop")
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to origin/develop?") }
        onNodeWithTag(GIT_SWITCH_STASH_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Stashed changes and switched to develop") }
        assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Push()), vcs.repository.stashCommands)

        pickSwitchBranch("main")
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to main?") }
        onNodeWithTag(GIT_SWITCH_KEEP_CHANGES_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Switched to main") }
        assertEquals(listOf(VcsSwitchTarget.Remote("refs/remotes/origin/develop"), VcsSwitchTarget.Local("main")), vcs.repository.switchTargets)
        assertEquals(1, vcs.repository.stashCommands.size)
    }

    @Test
    fun `a switch that fails after the stash says the changes are in the stash, and offers no terminal without a command`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val message = "fatal: invalid reference: main"
        vcs.repository.switchResult = VcsWriteResult.Failed(message, terminalCommand = null)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Uncommitted: 3") }

        pickSwitchBranch("main")
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to main?") }
        onNodeWithTag(GIT_SWITCH_STASH_TEST_TAG).performClick()

        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }
        onNodeWithText("Your changes are in the stash.").assertExists()
        onNodeWithText(message).assertExists()
        onNodeWithText("Run in Terminal").assertDoesNotExist()
    }

    @Test
    fun `New branch takes a valid name that is not taken, and creates it at HEAD without asking`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Uncommitted: 3") }

        onNodeWithText("Switch Branch").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("main") }
        onNodeWithTag(GIT_SWITCH_NEW_BRANCH_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("New Branch from feature") }

        val name = onNodeWithTag(GIT_NEW_BRANCH_NAME_TEST_TAG)
        val create = onNodeWithTag(GIT_NEW_BRANCH_CREATE_TEST_TAG)
        name.performTextReplacement("my topic")
        waitUntil(timeoutMillis = 5_000) { hasText("Not a valid branch name") }
        create.assertIsNotEnabled()
        name.performKeyInput { pressKey(Key.Enter) }
        name.performTextReplacement("main")
        waitUntil(timeoutMillis = 5_000) { hasText("A branch named main already exists") }
        create.assertIsNotEnabled()
        assertTrue(vcs.repository.switchTargets.isEmpty())

        name.performTextReplacement(" topic ")
        create.assertIsEnabled()
        name.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { hasText("Switched to topic") }
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.New("topic", HEAD_OID)), vcs.repository.switchTargets)
        assertTrue(vcs.repository.stashCommands.isEmpty())
    }

    @Test
    fun `the menu's Stash Changes opens the Stash dialog with the stashes, and Enter stashes with the message`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val changed = CopyOnWriteArrayList<Path>()
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.STASH, onWorkingTreeChanged = { changed.add(it) }) } }

        waitUntil(timeoutMillis = 5_000) { hasText(STASHES[0].message) }
        onNodeWithText("Stashes: 2").assertExists()
        onNodeWithText("stash@{0} · " + historyDateTimeFormat.format(Instant.ofEpochSecond(STASHES[0].time))).assertExists()
        onNodeWithText("stash@{1}").assertExists()

        onNodeWithTag(GIT_STASH_UNTRACKED_TEST_TAG).performClick()
        val message = onNodeWithTag(GIT_STASH_MESSAGE_TEST_TAG)
        message.performTextReplacement("  parser work  ")
        message.performKeyInput { pressKey(Key.Enter) }

        waitUntil(timeoutMillis = 5_000) { hasText("Stashed changes") }
        onNodeWithTag(GIT_STASH_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Push("parser work", shouldIncludeUntracked = false)), vcs.repository.stashCommands)
        assertEquals(listOf(tempDir), changed)
    }

    @Test
    fun `Apply and Pop use their row's stash, the list is read on each open, and a moved list or a conflict says so`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val terminal = CopyOnWriteArrayList<Triple<Path, String, String>>()
        setContent { themed { dialog(tempDir, vcs, onRunInTerminal = { root, command, title -> terminal += Triple(root, command, title) }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Uncommitted: 3") }

        openStashDialog()
        onNodeWithTag("$GIT_STASH_APPLY_TEST_TAG-1").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Applied the stash") }

        vcs.repository.stashResult = VcsWriteResult.Blocked(VcsWriteBlock.STASH_MOVED)
        openStashDialog()
        onNodeWithTag("$GIT_STASH_POP_TEST_TAG-0").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("The stash list changed since it was shown; nothing was done. Try again.") }
        onNodeWithText("Run in Terminal").assertDoesNotExist()

        val conflict = "CONFLICT (content): Merge conflict in a.txt\nThe stash entry is kept in case you need it again."
        vcs.repository.stashResult = VcsWriteResult.Failed(conflict, "git stash pop 'stash@{0}'")
        openStashDialog()
        onNodeWithTag("$GIT_STASH_POP_TEST_TAG-0").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }
        onNodeWithText(conflict).assertExists()
        onNodeWithText("Run in Terminal").performClick()

        assertEquals(listOf(Triple(tempDir, "git stash pop 'stash@{0}'", "Pop Stash")), terminal)
        assertEquals(
            listOf(VcsStashCommand.Apply(STASHES[1]), VcsStashCommand.Pop(STASHES[0]), VcsStashCommand.Pop(STASHES[0])),
            vcs.repository.stashCommands,
        )
        assertEquals(3, vcs.repository.stashLoads.get())
    }

    @Test
    fun `Drop asks first, Cancel goes back to the list, and Drop changes no file`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val changed = CopyOnWriteArrayList<Path>()
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.STASH, onWorkingTreeChanged = { changed.add(it) }) } }
        waitUntil(timeoutMillis = 5_000) { hasText(STASHES[1].message) }

        onNodeWithTag("$GIT_STASH_DROP_TEST_TAG-1").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Drop stash@{1}?") }
        onNodeWithText("Its changes will be deleted. This can't be undone.").assertExists()
        onNodeWithText("Cancel").performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText("Drop stash@{1}?") }
        onNodeWithTag(GIT_STASH_DIALOG_TEST_TAG).assertExists()
        assertTrue(vcs.repository.stashCommands.isEmpty())

        onNodeWithTag("$GIT_STASH_DROP_TEST_TAG-1").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Drop stash@{1}?") }
        onNodeWithTag(GIT_STASH_DROP_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Dropped the stash") }
        onNodeWithTag(GIT_STASH_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Drop(STASHES[1])), vcs.repository.stashCommands)
        assertTrue(changed.isEmpty())
    }

    @Test
    fun `a stash list that cannot be read offers Try Again, and an empty one says there are none`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.stashList = VcsRepoResult.Failed("fatal: bad object refs/stash")
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.STASH) } }

        waitUntil(timeoutMillis = 5_000) { hasText("Couldn't read the repository: fatal: bad object refs/stash") }
        vcs.repository.stashList = VcsRepoResult.Ok(emptyList())
        onNodeWithText("Try Again").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("No stashes") }
        assertEquals(2, vcs.repository.stashLoads.get())
    }

    @Test
    fun `the menu's Commit opens the Commit dialog with the changes, and commits the checked files with the message`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val changed = CopyOnWriteArrayList<Path>()
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.COMMIT, onWorkingTreeChanged = { changed.add(it) }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Commit to feature") && exists(commitFile("notes.txt")) }

        // Only the file with staged and unstaged changes says which version is committed, and a conflict cannot be checked.
        onAllNodesWithText(PARTLY_STAGED).assertCountEquals(1)
        onNodeWithTag(commitFile("src/Main.kt")).assertIsOn().assertTextContains(PARTLY_STAGED)
        onNodeWithTag(commitFile("docs/Guide.md")).assertIsOn().assertTextContains("docs/Old.md → docs/Guide.md")
        onNodeWithTag(commitFile("build")).assertIsOn().assertTextContains("build/")
        onNodeWithTag(commitFile("src/Clash.kt")).assertIsOff().assertIsNotEnabled()

        val message = onNodeWithTag(GIT_COMMIT_MESSAGE_TEST_TAG)
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).assertIsNotEnabled()
        message.performTextReplacement("   ")
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).assertIsNotEnabled()
        message.performTextReplacement("Add the parser")
        onNodeWithTag(commitFile("src/Gone.kt")).performClick().assertIsOff()
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).assertIsEnabled().performClick()

        waitUntil(timeoutMillis = 5_000) { hasText("Committed to feature") }
        onNodeWithTag(GIT_COMMIT_DIALOG_TEST_TAG).assertDoesNotExist()
        onNodeWithText("3 ahead of origin/main · 1 behind").assertExists()
        assertEquals(
            listOf(Triple("Add the parser", listOf("src/Main.kt", "docs/Old.md", "docs/Guide.md", "notes.txt", "build"), listOf("notes.txt", "build"))),
            vcs.repository.commitRequests,
        )
        assertTrue(changed.isEmpty())

        // Opened again, it reads the files again, all checked.
        onNodeWithText("Commit…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(commitFile("src/Gone.kt")) }
        onNodeWithTag(commitFile("src/Gone.kt")).assertIsOn()
        assertFalse(exists(commitFile("notes.txt")))
    }

    @Test
    fun `Ctrl+Enter commits, and Cancel stops a running commit, which keeps the message and says the added files stay staged`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.commitGate = CompletableDeferred()
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Commit…") }

        onNodeWithText("Commit…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(commitFile("notes.txt")) }
        dialogCloseButton().assertExists()
        val message = onNodeWithTag(GIT_COMMIT_MESSAGE_TEST_TAG)
        message.performTextReplacement("Add the parser")
        message.performKeyInput {
            pressKey(Key.Enter)
            pressKey(Key.Enter)
        }
        message.performTextInput("Read the input.")
        assertTrue(vcs.repository.commitRequests.isEmpty())
        message.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }

        // While git runs, only Cancel ends it.
        waitUntil(timeoutMillis = 5_000) { hasText("Running hooks…") }
        assertEquals("Add the parser\n\nRead the input.", vcs.repository.commitRequests.single().first)
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).assertIsNotEnabled()
        onNodeWithText("Commit…").assertIsNotEnabled()
        dialogCloseButton().assertDoesNotExist()

        onNodeWithTag(GIT_COMMIT_CANCEL_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Commit canceled") }
        textIn(GIT_COMMIT_DIALOG_TEST_TAG, "Files added for this commit stay staged.").assertExists()
        message.assertTextContains("Add the parser\n\nRead the input.")
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).assertIsEnabled()

        // Closed, the dialog leaves the result beside the write actions.
        onNodeWithTag(GIT_COMMIT_CANCEL_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(GIT_COMMIT_DIALOG_TEST_TAG)).fetchSemanticsNodes().isEmpty() }
        onNodeWithText("Commit canceled").assertExists()
    }

    @Test
    fun `a failed commit shows git's message in the dialog with Run in Terminal, and an earlier failure is not shown there`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.fetchResult = VcsWriteResult.Failed("fatal: unable to access 'origin'", "git fetch --prune")
        val hookOutput = "lint: src/Main.kt:3: unused import"
        vcs.repository.commitResult = VcsWriteResult.Failed(hookOutput, "git --literal-pathspecs commit --only -m 'Add the parser' -- src/Main.kt")
        val terminals = CopyOnWriteArrayList<Triple<Path, String, String>>()
        setContent { themed { dialog(tempDir, vcs, onRunInTerminal = { root, command, title -> terminals += Triple(root, command, title) }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Fetch") }
        onNodeWithText("Fetch").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }

        onNodeWithText("Commit…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(commitFile("notes.txt")) }
        onNodeWithText("Git command failed").assertDoesNotExist()

        onNodeWithTag(GIT_COMMIT_MESSAGE_TEST_TAG).performTextReplacement("Add the parser")
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(hookOutput) }
        textIn(GIT_COMMIT_DIALOG_TEST_TAG, "Git command failed").assertExists()
        textIn(GIT_COMMIT_DIALOG_TEST_TAG, "Files added for this commit stay staged.").assertExists()
        onNodeWithText("Run in Terminal").performClick()
        assertEquals(listOf(Triple(tempDir, "git --literal-pathspecs commit --only -m 'Add the parser' -- src/Main.kt", "Commit")), terminals)

        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_WRITE_FAILURE_TEST_TAG))).performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText(hookOutput) }
        onNodeWithTag(GIT_COMMIT_DIALOG_TEST_TAG).assertExists()
    }

    /** Opens the Stash dialog from its button and waits for the stash list. */
    private fun ComposeUiTest.openStashDialog() {
        onNodeWithText("Stash…").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(STASHES[0].message) }
    }

    /** Opens Switch Branch's dropdown and picks [branch]. */
    private fun ComposeUiTest.pickSwitchBranch(branch: String) {
        onNodeWithText("Switch Branch").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(branch) }
        onNodeWithText(branch).performClick()
    }

    private fun ComposeUiTest.hasText(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.exists(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** The Commit dialog's own close button, which it hides while git runs. */
    private fun ComposeUiTest.dialogCloseButton() = onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_COMMIT_DIALOG_TEST_TAG)))

    private fun commitFile(path: String) = "$GIT_COMMIT_FILE_TEST_TAG-$path"

    /** The one node showing [text] inside the node tagged [tag]. */
    private fun ComposeUiTest.textIn(tag: String, text: String) = onAllNodesWithText(text).filterToOne(hasAnyAncestor(hasTestTag(tag)))

    /** The Changes row for [path] at [index]: a file with staged and unstaged changes has a row in each group. */
    private fun ComposeUiTest.changeRow(path: String, index: Int) = onAllNodesWithText(path).filter(hasAnyAncestor(hasTestTag(GIT_REPO_CHANGES_LIST_TEST_TAG)))[index]

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings(), content)
    }

    @Composable
    private fun dialog(
        repoRoot: Path,
        vcs: WorkspaceVcsStatusProvider,
        view: AgentGitRepoView = AgentGitRepoView.COMMITS,
        folder: Path? = null,
        action: AgentGitRepoAction? = null,
        isAgentRunning: Boolean = false,
        onOpenCommitInTerminal: (Path, VcsCommit) -> Unit = { _, _ -> },
        onRunInTerminal: (Path, String, String) -> Unit = { _, _, _ -> },
        onOpenFile: (Path, Int?) -> Unit = { _, _ -> },
        onAddToAgent: (AgentAttachment) -> Boolean = { true },
        onDismiss: () -> Unit = {},
        onWorkingTreeChanged: (Path) -> Unit = {},
    ) {
        agentGitRepoDialog(
            request = AgentGitRepoDialogRequest(repoRoot, folder = folder, view = view, action = action),
            workspaceRoot = repoRoot,
            vcs = vcs,
            documents = NoDocuments,
            isAgentRunning = isAgentRunning,
            onOpenTerminal = {},
            onOpenCommitInTerminal = onOpenCommitInTerminal,
            onRunInTerminal = onRunInTerminal,
            onOpenFile = onOpenFile,
            onAddToAgent = onAddToAgent,
            onDismiss = onDismiss,
            onWorkingTreeChanged = onWorkingTreeChanged,
        )
    }
}

private const val PARTLY_STAGED = "Partly staged; the working-tree version is committed"
private val NEW_HEAD = "9".repeat(40)

/** No open documents, so a write has nothing to save or check. */
private object NoDocuments : GitWriteDocuments {
    override suspend fun saveDirty(root: Path): List<Path> = emptyList()

    override suspend fun checkForExternalChanges(root: Path) = Unit

    override fun hasUnsaved(root: Path): Boolean = false
}
