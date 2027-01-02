/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsDiffSide
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsOperationStep
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRebaseProgress
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsResetMode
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
import io.askimo.ui.agent.git.model.BRANCHES
import io.askimo.ui.agent.git.model.DETECTED_BASE
import io.askimo.ui.agent.git.model.FakeRepoVcs
import io.askimo.ui.agent.git.model.FakeRepository
import io.askimo.ui.agent.git.model.HEAD_OID
import io.askimo.ui.agent.git.model.MERGE_COMMIT
import io.askimo.ui.agent.git.model.OLDER_COMMIT
import io.askimo.ui.agent.git.model.STASHES
import io.askimo.ui.agent.git.model.TAGS
import io.askimo.ui.agent.git.model.WORKTREE
import io.askimo.ui.agent.git.model.fakeBranch
import io.askimo.ui.agent.git.model.fakeCommit
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoView
import io.askimo.ui.agent.git.state.GitRepoColumnFocus
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.SpacingValues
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
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.math.abs
import androidx.compose.ui.test.hasText as hasTextMatcher
import androidx.compose.ui.test.isEnabled as isEnabledMatcher

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentGitRepoDialogTest {

    @Test
    fun `choosing a base saves its full ref, Reset clears it, and a saved base that is gone is dropped`(@TempDir tempDir: Path) = runComposeUiTest {
        ApplicationPreferences.setGitBaseRef(tempDir, "refs/heads/gone")
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }

        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/main · 1 behind") }
        rowWith(GIT_REPO_SINCE_BASE_ROW_TEST_TAG, "Changes since origin/main").assertExists()
        onNodeWithText("Saved base gone no longer exists").assertExists()
        assertNull(ApplicationPreferences.getGitBaseRef(tempDir))
        // The pinned row counts the listed paths, so it agrees with the list.
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }

        onNodeWithTag(GIT_REPO_BASE_PICKER_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("origin/develop") }
        onNodeWithText("Reset to detected").assertDoesNotExist()
        textOutsideBranches("origin/develop").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/develop · 1 behind") }
        rowWith(GIT_REPO_SINCE_BASE_ROW_TEST_TAG, "Changes since origin/develop").assertExists()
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
    fun `History lists the branch's commits with those on the base and shows the chosen file's change in the chosen commit`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val terminal = CopyOnWriteArrayList<Pair<Path, VcsCommit>>()
        val dismissed = AtomicInteger()
        setContent {
            themed {
                dialog(
                    tempDir,
                    vcs,
                    view = AgentGitRepoView.HISTORY,
                    onOpenCommitInTerminal = { root, commit -> terminal += root to commit },
                    onDismiss = dismissed::incrementAndGet,
                )
            }
        }

        // The newest commit is selected, with its first file; the commits on the base are listed too, with no filter for them.
        openDiff()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = null)), vcs.repository.logQueries)
        assertFalse(hasText("Not on origin/main"))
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

        textIn(GIT_REPO_FILES_COLUMN_TEST_TAG, "Open in Terminal").performClick()
        assertEquals(listOf(tempDir to MERGE_COMMIT), terminal)
    }

    @Test
    fun `the dialog opens with the diff as a strip, choosing a file opens it and collapses the branches, and the strips and Left slide them back`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY) } }

        // Branches | History | Files, left to right, with the diff a strip and dividers that run to the dialog's bottom edge.
        waitUntil(timeoutMillis = 5_000) { exists(branchRow("refs/heads/feature")) && hasText("Changed files: 2") }
        onNodeWithTag(GIT_REPO_DIFF_STRIP_TEST_TAG).assertExists()
        assertFalse(exists(GIT_REPO_BRANCHES_STRIP_TEST_TAG))
        assertFalse(hasText("src/Main.kt in ffff"), "the collapsed diff is not shown")
        val branches = onNodeWithTag(GIT_REPO_BRANCHES_LIST_TEST_TAG).getBoundsInRoot()
        val history = onNodeWithTag(GIT_REPO_COMMITS_LIST_TEST_TAG).getBoundsInRoot()
        val files = onNodeWithTag(GIT_REPO_FILES_COLUMN_TEST_TAG).getBoundsInRoot()
        assertTrue(branches.right <= history.left && history.right <= files.left, "$branches, $history, $files")
        val dialogBottom = onNodeWithTag(GIT_REPO_DIALOG_TEST_TAG).getBoundsInRoot().bottom
        for (divider in listOf(GIT_REPO_BRANCHES_DIVIDER_TEST_TAG, GIT_REPO_HISTORY_DIVIDER_TEST_TAG, GIT_REPO_FILES_DIVIDER_TEST_TAG)) {
            assertEquals(dialogBottom, onNodeWithTag(divider).getBoundsInRoot().bottom, "$divider runs to the dialog's bottom edge")
        }

        // A drag moves the divider by the whole distance, not only by the last step; the one beside a strip does not move.
        dragDivider(GIT_REPO_BRANCHES_DIVIDER_TEST_TAG, stepX = 20f).let { moved -> assertTrue(moved > 50.dp, "branches divider moved $moved") }
        assertEquals(0.dp, dragDivider(GIT_REPO_FILES_DIVIDER_TEST_TAG, stepX = -20f))

        // Choosing a file shows its diff and collapses the branches: History | Files | Diff.
        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in ffff") && exists(GIT_REPO_BRANCHES_STRIP_TEST_TAG) }
        assertFalse(exists(GIT_REPO_DIFF_STRIP_TEST_TAG))
        assertFalse(exists(GIT_REPO_BRANCHES_LIST_TEST_TAG), "the collapsed branches are not shown")
        val diffLine = textIn(GIT_REPO_DIFF_COLUMN_TEST_TAG, "docs/Guide.md in ffff").getBoundsInRoot()
        assertTrue(onNodeWithTag(GIT_REPO_FILES_COLUMN_TEST_TAG).getBoundsInRoot().right <= diffLine.left)
        // Files widen at the diff's expense, also in this small window, then narrow again.
        fun diffWidth() = onNodeWithTag(GIT_REPO_DIFF_COLUMN_TEST_TAG).getBoundsInRoot().let { it.right - it.left }
        val diffBefore = diffWidth()
        dragDivider(GIT_REPO_FILES_DIVIDER_TEST_TAG, stepX = 20f).let { moved -> assertTrue(moved > 50.dp, "files divider moved $moved") }
        assertTrue(diffWidth() < diffBefore - 50.dp, "the diff narrows from $diffBefore to ${diffWidth()}")
        dragDivider(GIT_REPO_FILES_DIVIDER_TEST_TAG, stepX = -20f).let { moved -> assertTrue(moved < -50.dp, "files divider moved $moved") }
        dragDivider(GIT_REPO_HISTORY_DIVIDER_TEST_TAG, stepX = 20f).let { moved -> assertTrue(moved > 50.dp, "history divider moved $moved") }
        assertEquals(0.dp, dragDivider(GIT_REPO_BRANCHES_DIVIDER_TEST_TAG, stepX = 20f))

        // Left in the commits opens the branches, and the diff's strip the diff; the branches' strip opens them too.
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, MERGE_COMMIT.subject).performClick()
        onNodeWithTag(GIT_REPO_COMMITS_LIST_TEST_TAG).performKeyInput { pressKey(Key.DirectionLeft) }
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_DIFF_STRIP_TEST_TAG) && exists(branchRow("refs/heads/feature")) }
        assertFalse(hasText("docs/Guide.md in ffff"))
        openDiff()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in ffff") }
        onNodeWithTag(GIT_REPO_BRANCHES_STRIP_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_DIFF_STRIP_TEST_TAG) && exists(branchRow("refs/heads/feature")) }
    }

    @Test
    fun `the rows run from divider to divider, the outer columns to the dialog's edges, and the diff keeps a margin on both sides`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY) } }
        waitUntil(timeoutMillis = 5_000) { exists(branchRow("refs/heads/feature")) && hasText("Changed files: 2") }

        val dialog = onNodeWithTag(GIT_REPO_DIALOG_TEST_TAG).getBoundsInRoot()
        val branchesDivider = onNodeWithTag(GIT_REPO_BRANCHES_DIVIDER_TEST_TAG).getBoundsInRoot()
        val historyDivider = onNodeWithTag(GIT_REPO_HISTORY_DIVIDER_TEST_TAG).getBoundsInRoot()
        val filesDivider = onNodeWithTag(GIT_REPO_FILES_DIVIDER_TEST_TAG).getBoundsInRoot()
        assertSpan(dialog.left, branchesDivider.left, branchRow("refs/heads/feature"))
        assertSpan(branchesDivider.right, historyDivider.left, GIT_REPO_UNCOMMITTED_ROW_TEST_TAG)
        assertSpan(branchesDivider.right, historyDivider.left, GIT_REPO_COMMITS_LIST_TEST_TAG)
        assertSpan(historyDivider.right, filesDivider.left, GIT_REPO_COMMIT_FILES_TEST_TAG)

        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in ffff") && exists(GIT_REPO_BRANCHES_STRIP_TEST_TAG) }
        val margin = SpacingValues().small
        assertSpan(onNodeWithTag(GIT_REPO_FILES_DIVIDER_TEST_TAG).getBoundsInRoot().right, dialog.right, GIT_REPO_DIFF_COLUMN_TEST_TAG)
        assertSpan(onNodeWithTag(GIT_REPO_FILES_DIVIDER_TEST_TAG).getBoundsInRoot().right + margin, dialog.right - margin, GIT_DIFF_VIEW_TEST_TAG)
    }

    @Test
    fun `a file's right-click menu opens it in the editor while it is on disk, and keeps Copy Path once it is gone`(@TempDir tempDir: Path) = runComposeUiTest {
        tempDir.resolve("src").createDirectories().resolve("Main.kt").writeText("fun main() {}\n")
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val opened = CopyOnWriteArrayList<Pair<Path, Int?>>()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY, onOpenFile = { path, line -> opened += path to line }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 2") }

        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "src/Main.kt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Copy Path") }
        listOf("Open File", "Open with Default App", "Open Containing Folder").forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Open File").performClick()
        waitUntil(timeoutMillis = 5_000) { opened.isNotEmpty() }
        assertEquals(listOf(tempDir.resolve("src/Main.kt") to null), opened.toList())
        onNodeWithTag(GIT_REPO_DIFF_STRIP_TEST_TAG).assertExists()

        // Neither docs/Guide.md nor its folder is on disk.
        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Copy Path") }
        listOf("Open File", "Open with Default App", "Open Containing Folder").forEach { assertFalse(hasText(it), it) }
    }

    @Test
    fun `a commit file's menu shows the history of the file in a dialog that Close dismisses`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.historyCommits = listOf(fakeCommit("c".repeat(40), emptyList(), "Add the entry point"))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 2") }

        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "src/Main.kt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Show File History") }
        onNodeWithText("Show File History").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_FILE_HISTORY_DIALOG_TEST_TAG) }
        onNodeWithText("History of src/Main.kt").assertExists()
        waitUntil(timeoutMillis = 5_000) { hasText("Add the entry point") }
        textIn(GIT_HISTORY_LIST_TEST_TAG, "Add the entry point").assertExists()
        assertEquals(listOf(tempDir.resolve("src/Main.kt")), vcs.historyRequests.toList())

        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_FILE_HISTORY_DIALOG_TEST_TAG))).performClick()
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_FILE_HISTORY_DIALOG_TEST_TAG) }
        assertTrue(exists(GIT_REPO_COMMIT_FILES_TEST_TAG), "the Repository dialog stays open")
    }

    @Test
    fun `when git cannot list the history of a file, the dialog offers git log for it in the terminal`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.historyEnd = VcsHistoryEnd.UNAVAILABLE
        val terminals = CopyOnWriteArrayList<Triple<Path, String, String>>()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY, onRunInTerminal = { root, command, title -> terminals += Triple(root, command, title) }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 2") }

        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "src/Main.kt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Show File History") }
        onNodeWithText("Show File History").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git history is unavailable.") }
        onNode(hasTextMatcher("Open in Terminal") and hasAnyAncestor(hasTestTag(GIT_FILE_HISTORY_DIALOG_TEST_TAG))).performClick()
        assertEquals(
            listOf(Triple(tempDir, "git log --follow --stat --format=fuller -- 'src/Main.kt'", "Git History: src/Main.kt")),
            terminals.toList(),
        )
    }

    @Test
    fun `Show File History on an uncommitted change follows the old name of a rename, and is disabled for a file no commit has`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.repository.worktree += VcsWorktreeEntry("src/New.kt", previousPath = null, index = 'A', worktree = '.', status = VcsFileStatus.ADDED)
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "docs/Old.md → docs/Guide.md").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Show File History") }
        onNodeWithText("Show File History").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_FILE_HISTORY_DIALOG_TEST_TAG) }
        onNodeWithText("History of docs/Old.md").assertExists()
        assertEquals(listOf(tempDir.resolve("docs/Old.md")), vcs.historyRequests.toList())
        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_FILE_HISTORY_DIALOG_TEST_TAG))).performClick()
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_FILE_HISTORY_DIALOG_TEST_TAG) }

        // A modified file has history, from either of its rows.
        changeRow("src/Main.kt", 1).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Show File History") }
        onNodeWithText("Show File History").assertIsEnabled()
        assertFalse(hasText("Not in any commit yet"))

        // An untracked file and a staged new file have no commit yet.
        listOf("notes.txt", "src/New.kt").forEach { path ->
            onAllNodes(isRoot()).onLast().performMouseInput { click(Offset(1f, 1f)) }
            waitUntil(timeoutMillis = 5_000) { !hasText("Show File History") }
            textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, path).performMouseInput { rightClick() }
            waitUntil(timeoutMillis = 5_000) { hasText("Show File History") }
            onNodeWithText("Show File History").assertIsNotEnabled()
            onNodeWithText("Not in any commit yet").assertExists()
        }
        assertEquals(1, vcs.historyRequests.size)
    }

    @Test
    fun `History keeps the chosen commit on Refresh, and lists the new HEAD's commits when HEAD moves`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY) } }
        waitUntil(timeoutMillis = 5_000) { hasText(OLDER_COMMIT.subject) }
        openDiff()
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in eeee") }

        onNodeWithContentDescription("Refresh").performClick()
        waitUntil(timeoutMillis = 5_000) { vcs.repository.logQueries.size == 2 }
        waitForIdle()
        textIn(GIT_REPO_FILES_COLUMN_TEST_TAG, OLDER_COMMIT.subject).assertExists()

        vcs.repository.head = NEW_HEAD
        vcs.repository.commits = emptyList()
        vcs.snapshot.value = VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = NEW_HEAD)))

        waitUntil(timeoutMillis = 5_000) { vcs.repository.logQueries.last().include == NEW_HEAD && !hasText(OLDER_COMMIT.subject) }
        assertEquals(VcsLogQuery(tempDir, NEW_HEAD, exclude = null, folder = null), vcs.repository.logQueries.last())
    }

    @Test
    fun `Changes since the base shows the range's files, and opens lines only when the new side is the working tree`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val opened = CopyOnWriteArrayList<Pair<Path, Int?>>()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.COMPARE, onOpenFile = { path, line -> opened += path to line }) } }

        // The first file is selected, and the diff shows, with the branches collapsed and not loaded.
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at aaaa") }
        onNodeWithTag(GIT_REPO_BRANCHES_STRIP_TEST_TAG).assertExists()
        assertEquals(0, vcs.repository.branchLoads.get())
        onNodeWithText("2 files · +4 −1 since bbbbbbb").assertExists()
        assertEquals(listOf(VcsDiffSide.Commit(BASE_OID) to VcsDiffSide.Commit(HEAD_OID)), vcs.repository.compareFileRequests())
        assertEquals(Triple(VcsDiffSide.Commit(BASE_OID), VcsDiffSide.Commit(HEAD_OID), listOf("src/Main.kt")), vcs.repository.comparePatches().last())
        // The commits below it are the whole history, those on the base included.
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = null)), vcs.repository.logQueries)

        textIn(GIT_REPO_COMPARE_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }
        assertEquals(listOf("docs/Old.md", "docs/Guide.md"), vcs.repository.comparePatches().last().third)

        // The line numbers belong to HEAD, not to the file on disk.
        onNodeWithText("docs/Guide.md at aaaa").performMouseInput { doubleClick() }
        waitForIdle()
        assertTrue(opened.isEmpty())

        onNodeWithTag(GIT_REPO_COMPARE_UNCOMMITTED_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at worktree") }
        assertEquals(VcsDiffSide.Commit(BASE_OID) to VcsDiffSide.WorkingTree, vcs.repository.compareFileRequests().last())
        assertEquals(VcsDiffSide.WorkingTree, vcs.repository.comparePatches().last().second)

        onNodeWithText("docs/Guide.md at worktree").performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { opened.isNotEmpty() }
        assertEquals(listOf(tempDir.resolve("docs/Guide.md") to 1), opened)

        textIn(GIT_REPO_DIFF_COLUMN_TEST_TAG, "Open File").performClick()
        assertEquals(tempDir.resolve("docs/Guide.md") to null, opened.last())

        // Each side's list loads once.
        onNodeWithTag(GIT_REPO_COMPARE_UNCOMMITTED_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }
        assertEquals(2, vcs.repository.compareFileRequests().size)
    }

    @Test
    fun `the pinned rows and the commits switch what Files and Diff show, and each keeps its own list and selection`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }

        // Without a view, the dialog opens on the uncommitted changes when there are some.
        openDiff()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = null)), vcs.repository.logQueries)
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in eeee") }

        onNodeWithTag(GIT_REPO_SINCE_BASE_ROW_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at aaaa") }
        textIn(GIT_REPO_COMPARE_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }

        onNodeWithTag(GIT_REPO_UNCOMMITTED_ROW_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }
        // The first key after a pinned row shows the commit chosen before it.
        onNodeWithTag(GIT_REPO_COMMITS_LIST_TEST_TAG).requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in eeee") }
        onNodeWithTag(GIT_REPO_SINCE_BASE_ROW_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md at aaaa") }
        assertEquals(1, vcs.repository.logQueries.size)
        assertEquals(1, vcs.repository.compareFileRequests().size)
        assertEquals(1, vcs.repository.worktreeLoads.get())
    }

    @Test
    fun `History of a folder lists only its files, until all the commit's files are shown`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY, folder = tempDir.resolve("docs")) } }

        // The newest commit that changed the folder is selected, with the folder's file.
        openDiff()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in ffff") }
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = "docs")), vcs.repository.logQueries)
        onNodeWithTag(GIT_REPO_FOLDER_FILTER_TEST_TAG).assertIsSelected().assertTextEquals("Only docs")
        onNodeWithText("Changed files: 1").assertExists()
        assertFalse(hasText("src/Main.kt"))

        // All files keeps the file shown; each list loads once.
        onNodeWithText("Show all files in this commit").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 2") }
        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "src/Main.kt").assertExists()
        textIn(GIT_REPO_DIFF_COLUMN_TEST_TAG, "docs/Guide.md in ffff").assertExists()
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

        // Without the folder filter, the whole branch is listed, with every file of a commit.
        onNodeWithTag(GIT_REPO_FOLDER_FILTER_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { vcs.repository.logQueries.size == 2 }
        assertEquals(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = null), vcs.repository.logQueries.last())
        waitUntil(timeoutMillis = 5_000) { hasText("Changed files: 2") }
        onNodeWithText("Show all files in this commit").assertDoesNotExist()
    }

    @Test
    fun `History of a folder that no commit changed says so, and its filter shows the folder's name`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.repository.commits = emptyList()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY, folder = tempDir.resolve("docs").resolve("api")) } }

        waitUntil(timeoutMillis = 5_000) { hasText("No commits changed docs/api") }
        onNodeWithTag(GIT_REPO_FOLDER_FILTER_TEST_TAG).assertIsSelected().assertTextEquals("Only api")
        assertEquals(listOf(VcsLogQuery(tempDir, HEAD_OID, exclude = null, folder = "docs/api")), vcs.repository.logQueries)
    }

    @Test
    fun `with the diff open the files keep their width, the diff and then the history give way, and a collapsed column keeps only its strip`() {
        val defaults = Triple(GIT_REPO_BRANCHES_DEFAULT_WIDTH, GIT_REPO_HISTORY_DEFAULT_WIDTH, GIT_REPO_FILES_DEFAULT_WIDTH)
        fun widths(total: Dp, focus: GitRepoColumnFocus, history: Dp = defaults.second, files: Dp = defaults.third) = gitRepoColumnWidths(total, focus, defaults.first, history, files)

        assertEquals(GitRepoColumnWidths(GIT_REPO_COLUMN_STRIP_WIDTH, 300.dp, 260.dp, 300.dp), widths(900.dp, GitRepoColumnFocus.DIFF))
        assertEquals(GitRepoColumnWidths(200.dp, 300.dp, 360.dp, GIT_REPO_COLUMN_STRIP_WIDTH), widths(900.dp, GitRepoColumnFocus.BRANCHES))
        // However wide the dialog, the other outer column stays a strip.
        assertEquals(GitRepoColumnWidths(GIT_REPO_COLUMN_STRIP_WIDTH, 300.dp, 260.dp, 600.dp), widths(1_200.dp, GitRepoColumnFocus.DIFF))
        assertEquals(GitRepoColumnWidths(200.dp, 300.dp, 660.dp, GIT_REPO_COLUMN_STRIP_WIDTH), widths(1_200.dp, GitRepoColumnFocus.BRANCHES))
        // Wider files narrow the diff first, down to its minimum, then the history, down to its own.
        assertEquals(GitRepoColumnWidths(GIT_REPO_COLUMN_STRIP_WIDTH, 300.dp, 360.dp, 200.dp), widths(900.dp, GitRepoColumnFocus.DIFF, files = 360.dp))
        assertEquals(GitRepoColumnWidths(GIT_REPO_COLUMN_STRIP_WIDTH, 250.dp, 450.dp, 160.dp), widths(900.dp, GitRepoColumnFocus.DIFF, files = 450.dp))
        assertEquals(GitRepoColumnWidths(GIT_REPO_COLUMN_STRIP_WIDTH, 220.dp, 480.dp, 160.dp), widths(900.dp, GitRepoColumnFocus.DIFF, files = 900.dp))
        // A history dragged too wide stops where the diff keeps its minimum; it does not narrow the files.
        assertEquals(GitRepoColumnWidths(GIT_REPO_COLUMN_STRIP_WIDTH, 440.dp, 260.dp, 160.dp), widths(900.dp, GitRepoColumnFocus.DIFF, history = 600.dp))
    }

    @Test
    fun `a branch in the sidebar shows its commits, a remote one with a local namesake can only be viewed, and the current one shows HEAD again`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }

        openBranches()
        onNodeWithTag(branchRow("refs/heads/main")).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_HISTORY_SWITCH_TEST_TAG) }
        textIn(GIT_REPO_HISTORY_COLUMN_TEST_TAG, "main").assertExists()
        assertFalse(exists(GIT_REPO_UNCOMMITTED_ROW_TEST_TAG))
        assertEquals(VcsLogQuery(tempDir, BRANCH_OID, exclude = null, folder = null), vcs.repository.logQueries.last())
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_COMMIT_FILES_TEST_TAG) }
        textIn(GIT_REPO_FILES_COLUMN_TEST_TAG, MERGE_COMMIT.subject).assertExists()

        // Choosing a file slides the diff open.
        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in ffff") }

        openBranches()
        onNodeWithTag(branchRow("refs/remotes/origin/main")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("origin/main").filter(hasAnyAncestor(hasTestTag(GIT_REPO_HISTORY_COLUMN_TEST_TAG))).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(exists(GIT_REPO_HISTORY_SWITCH_TEST_TAG))
        assertFalse(exists(branchSwitch("refs/remotes/origin/main")))

        onNodeWithTag(branchRow("refs/heads/feature")).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_UNCOMMITTED_ROW_TEST_TAG) }
        assertFalse(exists(branchSwitch("refs/heads/feature")))
        assertEquals(1, vcs.repository.branchLoads.get())

        // Switch beside the branch's name switches to it, asking first with changes.
        onNodeWithTag(branchRow("refs/heads/main")).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_HISTORY_SWITCH_TEST_TAG) }
        onNodeWithTag(GIT_REPO_HISTORY_SWITCH_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to main?") }
        onNodeWithTag(GIT_SWITCH_KEEP_CHANGES_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Switched to main") }
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Local("main")), vcs.repository.switchTargets)
    }

    @Test
    fun `tags appear above stashes and selecting one shows its target history`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()
        onNodeWithTag(GIT_REPO_BRANCHES_LIST_TEST_TAG).performScrollToNode(hasTestTag(tagRow("refs/tags/release/v2.0")))
        waitUntil(timeoutMillis = 5_000) { exists(tagRow("refs/tags/release/v2.0")) }
        assertTrue(onNodeWithText("Tags").getBoundsInRoot().top < onNodeWithText("Stashes").getBoundsInRoot().top)
        onNodeWithTag(tagRow("refs/tags/release/v2.0")).performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText("release/v2.0")
                .filter(hasAnyAncestor(hasTestTag(GIT_REPO_HISTORY_COLUMN_TEST_TAG)))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(VcsLogQuery(tempDir, TAGS[0].oid, exclude = null, folder = null), vcs.repository.logQueries.last())
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_COMMIT_FILES_TEST_TAG) }
        textIn(GIT_REPO_FILES_COLUMN_TEST_TAG, MERGE_COMMIT.subject).assertExists()
    }

    @Test
    fun `a stash in the sidebar shows as one entry with Apply, Pop and Drop, and its files against the commit it was saved on`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }

        openBranches()
        waitUntil(timeoutMillis = 5_000) { exists(stashRow(0)) }
        onNodeWithTag(stashRow(0)).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_STASH_ENTRY_TEST_TAG) }
        textIn(GIT_REPO_STASH_ENTRY_TEST_TAG, STASHES[0].message).assertExists()
        listOf(GIT_STASH_APPLY_TEST_TAG, GIT_STASH_POP_TEST_TAG, GIT_STASH_DROP_TEST_TAG).forEach { onNodeWithTag("$it-0").assertIsEnabled() }
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_COMMIT_FILES_TEST_TAG) }
        assertEquals(STASHES[0].oid to HEAD_OID, vcs.repository.fileRequests.last())

        textIn(GIT_REPO_COMMIT_FILES_TEST_TAG, "docs/Old.md → docs/Guide.md").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("docs/Guide.md in 5555") }
        val terminal = hasTextMatcher("Open in Terminal") and
            (hasAnyAncestor(hasTestTag(GIT_REPO_FILES_COLUMN_TEST_TAG)) or hasAnyAncestor(hasTestTag(GIT_REPO_DIFF_COLUMN_TEST_TAG)))
        assertTrue(onAllNodes(terminal).fetchSemanticsNodes().isEmpty(), "a stash is not a commit to show in the terminal")

        onNodeWithTag("$GIT_STASH_DROP_TEST_TAG-0").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Drop stash@{0}?") }
        assertTrue(vcs.repository.stashCommands.isEmpty())
        onNodeWithTag(GIT_STASH_DROP_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Dropped the stash") }
        assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Drop(STASHES[0])), vcs.repository.stashCommands)
    }

    @Test
    fun `dropping a stash keeps the Branches column scrolled where it was`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.branchList = BRANCHES + (1..40).map { fakeBranch("topic-$it", "refs/heads/topic-$it", isRemote = false) }
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()
        onNodeWithTag(GIT_REPO_BRANCHES_LIST_TEST_TAG).performScrollToNode(hasTestTag(stashRow(1)))
        waitUntil(timeoutMillis = 5_000) { exists(stashRow(1)) }
        assertFalse(exists(branchRow("refs/heads/feature")))

        onNodeWithTag(stashRow(1)).performClick()
        waitUntil(timeoutMillis = 5_000) { exists("$GIT_STASH_DROP_TEST_TAG-1") }
        onNodeWithTag("$GIT_STASH_DROP_TEST_TAG-1").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Drop stash@{1}?") }
        repository.stashList = VcsRepoResult.Ok(STASHES.take(1))
        val gate = CompletableDeferred<Unit>()
        repository.listGate = gate
        onNodeWithTag(GIT_STASH_DROP_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Dropped the stash") }
        // While the lists reload, the loaded ones stay, and so does the scroll position.
        waitForIdle()
        assertTrue(exists(stashRow(0)), "the column stays at its bottom while the lists reload")
        assertFalse(exists(branchRow("refs/heads/feature")))
        repository.listGate = null
        gate.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { !exists(stashRow(1)) }
        waitForIdle()
        assertTrue(exists(stashRow(0)), "the column stays at its bottom")
        assertFalse(exists(branchRow("refs/heads/feature")))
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
        // The pinned row counts the listed paths instead of its own count, so the two agree.
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        assertTrue(vcs.repository.compareFileRequests().isEmpty(), "the changes since the base load only when shown")

        // Staged and Not staged rows count the lines of their own diff's sides; a conflict and an untracked file have none.
        waitUntil(timeoutMillis = 5_000) { hasText("+4") && hasText("+7") }
        changeRow("src/Main.kt", 0).assertTextContains("+4").assertTextContains("-2")
        changeRow("src/Main.kt", 1).assertTextContains("+7").assertTextContains("-5")
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/Gone.kt").assertTextContains("+0").assertTextContains("-9")
        // The renamed path is cut in the narrow column, so its tooltip keeps it apart from the rest of the row.
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "Binary").assertExists()
        onAllNodesWithText("+", substring = true).filter(hasAnyAncestor(hasTestTag(GIT_REPO_CHANGES_LIST_TEST_TAG))).assertCountEquals(3)
        assertEquals(
            listOf(VcsDiffSide.Commit(HEAD_OID) to VcsDiffSide.Index, VcsDiffSide.Index to VcsDiffSide.WorkingTree),
            vcs.repository.rangeFileRequests,
        )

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

        // Not staged compares the working tree with the index, so a diff line opens the file there. The pointer leaves
        // the renamed row first: in the narrow Files column its path is cut, and its tooltip covers the rows below.
        onNodeWithTag(GIT_REPO_DIFF_COLUMN_TEST_TAG).performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("docs/Old.md → docs/Guide.md").fetchSemanticsNodes().size == 1 }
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
    fun `an untracked file shows its contents, a click selects it, and diff lines and rows open the file`(@TempDir tempDir: Path) = runComposeUiTest {
        tempDir.resolve("notes.txt").writeText("untracked first\nuntracked second\n")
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
        waitUntil(timeoutMillis = 5_000) { hasText("untracked first") && hasText("untracked second") }
        assertEquals(patchLoads, vcs.repository.rangePatchRequests.size, "an untracked file is read directly, not diffed by Git")
        assertTrue(opened.isEmpty())
        onNodeWithText("untracked second").performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { opened.size == 1 }
        assertEquals(tempDir.resolve("notes.txt") to 2, opened.last())
        textIn(GIT_REPO_DIFF_COLUMN_TEST_TAG, "Open File").performClick()
        assertEquals(tempDir.resolve("notes.txt") to null, opened.last())

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "build/").performMouseInput { doubleClick() }
        waitForIdle()
        assertEquals(2, opened.size)

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/Clash.kt").performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { opened.size == 3 }
        assertEquals(tempDir.resolve("src/Clash.kt") to null, opened.last())
    }

    @Test
    fun `a long path in Changes is shown whole in a tooltip, and its row still selects on a click and opens on a double-click`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val longPath = "src/" + "a-folder-with-a-long-name/".repeat(10) + "Main.kt"
        vcs.repository.worktree += VcsWorktreeEntry(longPath, previousPath = null, index = '.', worktree = 'M', status = VcsFileStatus.MODIFIED)
        val opened = CopyOnWriteArrayList<Pair<Path, Int?>>()
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES, onOpenFile = { path, line -> opened += path to line }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }

        fun count() = onAllNodesWithText(longPath).fetchSemanticsNodes().size
        val paths = count()
        val row = onAllNodesWithText(longPath, useUnmergedTree = true).filterToOne(hasAnyAncestor(hasTestTag(GIT_REPO_CHANGES_LIST_TEST_TAG)))
        row.performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { count() == paths + 1 }

        row.performMouseInput { click(center) }
        waitUntil(timeoutMillis = 5_000) { vcs.repository.rangePatchRequests.last().third == listOf(longPath) }
        assertTrue(opened.isEmpty())
        row.performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { opened.isNotEmpty() }
        assertEquals(listOf(tempDir.resolve(longPath) to null), opened)
    }

    @Test
    fun `a change's menu discards it after asking, with both paths of a rename, and Remove says a deleted file is gone`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }

        // The Not staged row puts back the whole file, as its Staged row would.
        changeRow("src/Main.kt", 1).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Discard Changes…") }
        onNodeWithText("Discard Changes…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_DISCARD_CONFIRM_TEST_TAG) }
        onNodeWithText("Discard the changes to src/Main.kt?").assertExists()
        assertTrue(repository.discardedPaths.isEmpty(), "nothing is discarded before the confirmation")
        onNodeWithTag(GIT_DISCARD_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Discarded the changes to src/Main.kt") }
        assertEquals(listOf(listOf("src/Main.kt")), repository.discardedPaths.toList())

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "docs/Old.md → docs/Guide.md").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Discard Changes…") }
        onNodeWithText("Discard Changes…").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Discard the changes to docs/Guide.md?") }
        val renameText = "The rename is undone: docs/Old.md comes back as it is in the last commit, and docs/Guide.md is deleted. " +
            "Staged and unstaged changes, and unsaved edits in the editor, are lost. This can't be undone."
        onNodeWithText(renameText).assertExists()
        onNodeWithTag(GIT_DISCARD_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { repository.discardedPaths.size == 2 }
        assertEquals(listOf("docs/Old.md", "docs/Guide.md"), repository.discardedPaths.last())

        // src/Gone.kt is already deleted, so Remove is there but has nothing to delete.
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/Gone.kt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Discard Changes…") }
        onNodeWithText("Remove…").assertIsNotEnabled()
        onNodeWithText("Already deleted from the disk").assertExists()
    }

    @Test
    fun `Remove deletes a file, an untracked folder or a conflict after asking, and a file HEAD lacks has no Discard Changes`(@TempDir tempDir: Path) = runComposeUiTest {
        tempDir.resolve("notes.txt").writeText("notes\n")
        tempDir.resolve("build").createDirectories()
        tempDir.resolve("src").createDirectories().resolve("New.kt").writeText("new\n")
        tempDir.resolve("src/Clash.kt").writeText("<<<<<<< ours\n")
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.worktree += VcsWorktreeEntry("src/New.kt", previousPath = null, index = 'A', worktree = '.', status = VcsFileStatus.ADDED)
        repository.worktree += VcsWorktreeEntry("src/Added.kt", previousPath = null, index = 'A', worktree = 'D', status = VcsFileStatus.DELETED)
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "notes.txt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Remove…") }
        assertFalse(hasText("Discard Changes…"))
        onNodeWithText("Remove…").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Remove notes.txt?") }
        onNodeWithText("The file is deleted from the disk. This can't be undone.").assertExists()
        assertTrue(repository.removedPaths.isEmpty(), "nothing is removed before the confirmation")
        onNodeWithTag(GIT_DISCARD_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Removed notes.txt") }

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "build/").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Remove…") }
        onNodeWithText("Remove…").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("The folder and everything in it are deleted from the disk. This can't be undone.") }
        onNodeWithTag(GIT_DISCARD_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { repository.removedPaths.size == 2 }
        assertEquals(listOf("notes.txt", "build"), repository.removedPaths.toList())

        // A conflict has Mark Resolved instead of Discard Changes, and Remove too.
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/Clash.kt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Mark Resolved") && hasText("Remove…") }
        assertFalse(hasText("Discard Changes…"))
        onNodeWithText("Remove…").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Remove src/Clash.kt?") }
        onNodeWithTag(GIT_DISCARD_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { repository.removedPaths.size == 3 }

        // A staged new file can only be removed, which takes it out of the staged changes too; Cancel keeps it.
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/New.kt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Remove…") }
        assertFalse(hasText("Discard Changes…"))
        onNodeWithText("Remove…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_DISCARD_CONFIRM_TEST_TAG) }
        onNodeWithText("The file is deleted from the disk and taken out of the staged changes. This can't be undone.").assertExists()
        onNodeWithText("Cancel").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_DISCARD_CONFIRM_TEST_TAG) }
        assertEquals(3, repository.removedPaths.size)

        // A staged new file that is already gone can still be taken out of the staged changes, from either row.
        changeRow("src/Added.kt", 1).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Remove…") }
        onNodeWithText("Remove…").assertIsEnabled()
        onNodeWithText("Remove…").performClick()
        val goneText = "The file is already deleted from the disk. Remove takes it out of the staged changes, so the next commit doesn't add it."
        waitUntil(timeoutMillis = 5_000) { hasText(goneText) }
        onNodeWithTag(GIT_DISCARD_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { repository.removedPaths.size == 4 }
        assertEquals(listOf("notes.txt", "build", "src/Clash.kt", "src/Added.kt"), repository.removedPaths.toList())
        assertTrue(repository.discardedPaths.isEmpty())
    }

    @Test
    fun `Remove says why it is disabled while the agent runs, and the open menu follows`(@TempDir tempDir: Path) = runComposeUiTest {
        tempDir.resolve("notes.txt").writeText("notes\n")
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        var isAgentRunning by mutableStateOf(true)
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES, isAgentRunning = isAgentRunning) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }

        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "notes.txt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Remove…") }
        onNodeWithText("Remove…").assertIsNotEnabled()
        onNodeWithText("Not available while the agent is running").assertExists()
        onNodeWithText("Copy Path").assertIsEnabled()

        isAgentRunning = false
        waitUntil(timeoutMillis = 5_000) { !hasText("Not available while the agent is running") }
        onNodeWithText("Remove…").assertIsEnabled()
    }

    @Test
    fun `Discard Changes and Remove are disabled with the banner's sentence while a merge is in progress`(@TempDir tempDir: Path) = runComposeUiTest {
        tempDir.resolve("src").createDirectories().resolve("Main.kt").writeText("main\n")
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.repository.operation = VcsRepoOperation.MERGE
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES) } }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") && exists(GIT_OPERATION_BANNER_TEST_TAG) }
        fun sentences() = onAllNodesWithText("A merge is in progress.").fetchSemanticsNodes().size
        val inBanner = sentences()

        changeRow("src/Main.kt", 1).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Discard Changes…") }
        onNodeWithText("Discard Changes…").assertIsNotEnabled()
        onNodeWithText("Remove…").assertIsNotEnabled()
        assertEquals(inBanner + 2, sentences())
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
        waitUntil(timeoutMillis = 5_000) { isUncommitted("1") }

        // Showing the changes again does not reload them.
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, MERGE_COMMIT.subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
        onNodeWithTag(GIT_REPO_UNCOMMITTED_ROW_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at index") }
        assertEquals(2, vcs.repository.worktreeLoads.get())
    }

    @Test
    fun `a repository without commits shows only its uncommitted changes, whose staged files are all new`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "main", headOid = null))))
        vcs.repository.head = null
        vcs.repository.worktree = listOf(VcsWorktreeEntry("src/Main.kt", previousPath = null, index = 'A', worktree = '.', status = VcsFileStatus.ADDED))
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY) } }

        openDiff()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt at index") }
        assertEquals(Triple(VcsDiffSide.Empty, VcsDiffSide.Index, listOf("src/Main.kt")), vcs.repository.rangePatchRequests.last())
        // Without HEAD, the staged lines are counted against nothing, and Not staged, which has no rows, is not counted.
        waitUntil(timeoutMillis = 5_000) { vcs.repository.rangeFileRequests.isNotEmpty() }
        assertEquals(listOf(VcsDiffSide.Empty to VcsDiffSide.Index), vcs.repository.rangeFileRequests)
        textIn(GIT_REPO_HISTORY_COLUMN_TEST_TAG, "No commits yet").assertExists()
        onNodeWithTag(GIT_REPO_UNCOMMITTED_ROW_TEST_TAG).assertExists()
        listOf(GIT_REPO_SINCE_BASE_ROW_TEST_TAG, GIT_REPO_BASE_PICKER_TEST_TAG, GIT_REPO_COMMITS_LIST_TEST_TAG)
            .forEach { assertFalse(exists(it), "$it before the first commit") }
        assertTrue(vcs.repository.logQueries.isEmpty())

        // The first commit brings back the item the dialog opened on.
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
        assertEquals(Triple(VcsDiffSide.Commit(BASE_OID), VcsDiffSide.Commit(HEAD_OID), emptyList<String>()), vcs.repository.comparePatches().last())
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
    fun `Fetch says why it is disabled while the agent runs, runs one at a time with its progress, and shows the new count once the summary reloads`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val gate = CompletableDeferred<Unit>()
        vcs.repository.fetchGate = gate
        vcs.repository.fetchOutput = listOf(VcsOutputLine("Receiving objects:  50% (1/2)", isRedrawn = true))
        var isAgentRunning by mutableStateOf(true)
        setContent { themed { dialog(tempDir, vcs, isAgentRunning = isAgentRunning) } }
        waitUntil(timeoutMillis = 5_000) { hasText("2 ahead of origin/main · 1 behind") }

        onNodeWithText("Fetch").assertIsNotEnabled().performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { hasText("Not available while the agent is running") }

        isAgentRunning = false
        onNodeWithText("Fetch").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { vcs.repository.fetches.get() == 1 }
        onNodeWithText("Fetch").assertIsNotEnabled()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_WRITE_OUTPUT_TEST_TAG) }
        textIn(GIT_WRITE_OUTPUT_TEST_TAG, "Receiving objects:  50% (1/2)").assertExists()

        gate.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { hasText("Fetched · ↓4") }
        onNodeWithTag(GIT_WRITE_OUTPUT_TEST_TAG).assertDoesNotExist()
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
    fun `with two repositories the title picks one, on the same view without the folder and the action, but not while a write runs`(@TempDir tempDir: Path) = runComposeUiTest {
        val app = tempDir.resolve("app")
        val lib = tempDir.resolve("libs/lib")
        val vcs = FakeRepoVcs(app)
        val gate = CompletableDeferred<Unit>()
        vcs.repository.fetchGate = gate
        var roots by mutableStateOf(listOf(app))
        val picked = CopyOnWriteArrayList<AgentGitRepoDialogRequest>()
        setContent {
            themed {
                dialog(
                    app,
                    vcs,
                    view = AgentGitRepoView.HISTORY,
                    folder = app.resolve("src"),
                    workspaceRoot = tempDir,
                    repoRoots = roots,
                    onSelectRepo = { picked += it },
                )
            }
        }
        waitUntil(timeoutMillis = 5_000) { hasText("Fetch") }
        onNodeWithText("Repository · app").assertExists()
        onNodeWithTag(GIT_REPO_PICKER_TEST_TAG).assertDoesNotExist()

        roots = listOf(app, lib)
        onNodeWithTag(GIT_REPO_PICKER_TEST_TAG).assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(Path.of("libs", "lib").toString()) }
        // app sits directly in the workspace, so its path would only repeat its name.
        onAllNodesWithText("app", useUnmergedTree = true).assertCountEquals(1)
        onNodeWithText("lib").performClick()
        assertEquals(listOf(AgentGitRepoDialogRequest(lib, view = AgentGitRepoView.HISTORY)), picked)

        onNodeWithText("Fetch").performClick()
        waitUntil(timeoutMillis = 5_000) { vcs.repository.fetches.get() == 1 }
        onNodeWithTag(GIT_REPO_PICKER_TEST_TAG).assertIsNotEnabled()
        gate.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { hasText("Fetched · ↓4") }
        onNodeWithTag(GIT_REPO_PICKER_TEST_TAG).assertIsEnabled()
    }

    @Test
    fun `the menu's Switch Branch opens the branches, and a double-click with a clean working tree switches without asking`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.uncommitted = VcsRepoResult.Ok(0)
        vcs.repository.worktree = emptyList()
        val changed = CopyOnWriteArrayList<Path>()
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.SWITCH_BRANCH, onWorkingTreeChanged = { changed.add(it) }) } }

        // Every branch is listed, with the diff collapsed beside them.
        waitUntil(timeoutMillis = 5_000) { exists(branchRow("refs/remotes/origin/develop")) }
        onNodeWithTag(GIT_REPO_DIFF_STRIP_TEST_TAG).assertExists()
        onNodeWithTag(branchRow("refs/remotes/origin/main")).assertExists()
        onNodeWithTag(GIT_SWITCH_NEW_BRANCH_TEST_TAG).assertContentDescriptionEquals("New branch from feature…")
        onNodeWithTag(branchRow("refs/heads/main")).performMouseInput { doubleClick() }

        waitUntil(timeoutMillis = 5_000) { hasText("Switched to main") }
        onNodeWithText("Switch to main?").assertDoesNotExist()
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Local("main")), vcs.repository.switchTargets)
        assertTrue(vcs.repository.stashCommands.isEmpty())
        assertEquals(listOf(tempDir), changed)
    }

    @Test
    fun `a branch row shows its counts but not its time, and a long name whole to its right`(@TempDir tempDir: Path) = runComposeUiTest {
        val longName = "feature/" + "a-name-much-too-long-for-the-branches-column-".repeat(2) + "end"
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.uncommitted = VcsRepoResult.Ok(0)
        vcs.repository.worktree = emptyList()
        vcs.repository.branchList = BRANCHES + fakeBranch(longName, "refs/heads/$longName", isRemote = false).copy(ahead = 2, committerTime = 1_700_000_000)
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.SWITCH_BRANCH) } }
        waitUntil(timeoutMillis = 5_000) { exists(branchRow("refs/heads/$longName")) }
        val row = onNodeWithTag(branchRow("refs/heads/$longName"))
        row.assertTextEquals(longName, "↑2")

        // A name that fits has no tooltip.
        val mainCount = onAllNodesWithText("main", useUnmergedTree = true).fetchSemanticsNodes().size
        onNodeWithTag(branchRow("refs/heads/main")).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(mainCount, onAllNodesWithText("main", useUnmergedTree = true).fetchSemanticsNodes().size)

        // A cut name shows whole in a tooltip, one more node with the name.
        val nameCount = onAllNodesWithText(longName, useUnmergedTree = true).fetchSemanticsNodes().size
        row.performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(longName, useUnmergedTree = true).fetchSemanticsNodes().size == nameCount + 1 }
        val rowBounds = row.fetchSemanticsNode().boundsInWindow
        val tooltipBounds = onAllNodesWithText(longName).filterToOne(!hasClickAction()).fetchSemanticsNode().boundsInWindow
        assertTrue(tooltipBounds.left > rowBounds.left && tooltipBounds.center.y in rowBounds.top..rowBounds.bottom, "$tooltipBounds beside $rowBounds")

        row.performMouseInput { doubleClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Switched to $longName") }
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Local(longName)), vcs.repository.switchTargets)
    }

    @Test
    fun `with uncommitted changes Switch Branch asks first, and stashes them or keeps them`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }

        pickSwitchBranch("refs/heads/main")
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to main?") }
        onNodeWithText("You have uncommitted changes.").assertExists()
        onNodeWithText("Cancel").performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText("Switch to main?") }

        pickSwitchBranch("refs/remotes/origin/develop")
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to origin/develop?") }
        onNodeWithTag(GIT_SWITCH_STASH_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Stashed changes and switched to develop") }
        assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Push()), vcs.repository.stashCommands)

        pickSwitchBranch("refs/heads/main")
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
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }

        pickSwitchBranch("refs/heads/main")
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
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }

        openBranches()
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
    fun `the checked-out branch's menu has New Branch from it, which creates it at HEAD without asking`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        onNodeWithTag(branchRow("refs/heads/feature")).performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { exists(branchMenu("refs/heads/feature")) }
        onNodeWithTag(branchMenu("refs/heads/feature")).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("New Branch from feature…") }
        onNodeWithText("New Branch from feature…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_NEW_BRANCH_NAME_TEST_TAG) }
        onNodeWithText("New Branch from feature").assertExists()

        onNodeWithTag(GIT_NEW_BRANCH_NAME_TEST_TAG).performTextReplacement("topic")
        onNodeWithTag(GIT_NEW_BRANCH_CREATE_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Switched to topic") }
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.New("topic", HEAD_OID)), vcs.repository.switchTargets)
        assertTrue(vcs.repository.stashCommands.isEmpty())
    }

    @Test
    fun `the detached HEAD row's menu has New Branch from its commit`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.branch = null
        vcs.repository.branchList = BRANCHES.map { it.copy(isCurrent = false) }
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        onNodeWithTag(GIT_REPO_DETACHED_ROW_TEST_TAG).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("New Branch from aaaaaaa…") }
        onNodeWithText("Copy Commit ID").assertExists()
        onNodeWithText("New Branch from aaaaaaa…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_NEW_BRANCH_NAME_TEST_TAG) }
        onNodeWithText("New Branch from aaaaaaa").assertExists()

        onNodeWithTag(GIT_NEW_BRANCH_NAME_TEST_TAG).performTextReplacement("rescue")
        onNodeWithTag(GIT_NEW_BRANCH_CREATE_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Switched to rescue") }
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.New("rescue", HEAD_OID)), vcs.repository.switchTargets)
    }

    @Test
    fun `the menu's New Branch asks for the name at once, and creates the branch at HEAD without asking`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.NEW_BRANCH) } }

        waitUntil(timeoutMillis = 5_000) { exists(GIT_NEW_BRANCH_NAME_TEST_TAG) }
        onNodeWithText("New Branch from feature").assertExists()
        assertTrue(vcs.repository.switchTargets.isEmpty())

        onNodeWithTag(GIT_NEW_BRANCH_NAME_TEST_TAG).performTextReplacement("topic")
        onNodeWithTag(GIT_NEW_BRANCH_CREATE_TEST_TAG).performClick()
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
        textIn(GIT_STASH_DIALOG_TEST_TAG, "stash@{1}").assertExists()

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
        // On the diff, so the collapsed sidebar does not read the stash list too.
        setContent {
            themed {
                dialog(
                    tempDir,
                    vcs,
                    view = AgentGitRepoView.CHANGES,
                    onRunInTerminal = { root, command, title -> terminal += Triple(root, command, title) },
                )
            }
        }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }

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
        // On the diff, so the collapsed sidebar does not read the stash list too.
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES, action = AgentGitRepoAction.STASH) } }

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
    fun `a file path that does not fit in the Commit dialog is cut, and shown whole in a tooltip`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val longPath = "src/" + "a-folder-with-a-long-name/".repeat(10) + "Main.kt"
        vcs.repository.worktree += VcsWorktreeEntry(longPath, previousPath = null, index = '.', worktree = 'M', status = VcsFileStatus.MODIFIED)
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.COMMIT) } }
        waitUntil(timeoutMillis = 5_000) { exists(commitFile(longPath)) }

        // The Changes view behind the dialog lists the files too, so a tooltip is one more node with the path.
        fun count(path: String) = onAllNodesWithText(path).fetchSemanticsNodes().size
        val shortPaths = count("src/Main.kt")
        val longPaths = count(longPath)

        // A path that fits has no tooltip.
        commitFilePath("src/Main.kt").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(2_000)
        assertEquals(shortPaths, count("src/Main.kt"))

        commitFilePath(longPath).performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { count(longPath) == longPaths + 1 }
    }

    @Test
    fun `Ctrl+Enter commits, and Cancel stops a running commit, which keeps the message and says the added files stay staged`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.commitGate = CompletableDeferred()
        vcs.repository.commitOutput = listOf(VcsOutputLine("lint: checking 3 files"))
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

        // While git runs, only Cancel ends it, and the hooks' output shows as it arrives.
        waitUntil(timeoutMillis = 5_000) { hasText("Running hooks…") }
        waitUntil(timeoutMillis = 5_000) { hasText("lint: checking 3 files") }
        onNode(hasTestTag(GIT_WRITE_OUTPUT_TEST_TAG) and hasAnyAncestor(hasTestTag(GIT_COMMIT_DIALOG_TEST_TAG))).assertExists()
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
    fun `a failed commit shows its whole output in the dialog with Run in Terminal, and an earlier failure is not shown there`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.fetchResult = VcsWriteResult.Failed("fatal: unable to access 'origin'", "git fetch --prune")
        val hookOutput = "lint: checking 1 file\nlint: src/Main.kt:3: unused import\nGit did not finish within 600 seconds and was stopped."
        vcs.repository.commitOutput = listOf(VcsOutputLine("lint: checking 1 file"), VcsOutputLine("lint: src/Main.kt:3: unused import"))
        vcs.repository.commitResult = VcsWriteResult.Failed(
            message = "lint: src/Main.kt:3: unused import",
            terminalCommand = "git --literal-pathspecs commit --only -m 'Add the parser' -- src/Main.kt",
            stopReason = "Git did not finish within 600 seconds and was stopped.",
        )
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

    @Test
    fun `Commit and Push pushes after the commit, and a push that fails shows beside the write actions with Run in Terminal`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.pushGate = CompletableDeferred()
        vcs.repository.pushOutput = listOf(VcsOutputLine("To origin"))
        val terminals = CopyOnWriteArrayList<Triple<Path, String, String>>()
        setContent { themed { dialog(tempDir, vcs, action = AgentGitRepoAction.COMMIT, onRunInTerminal = { root, command, title -> terminals += Triple(root, command, title) }) } }
        waitUntil(timeoutMillis = 5_000) { exists(commitFile("notes.txt")) }

        // Without an upstream, the push goes to origin under the branch's name.
        val push = onNodeWithTag(GIT_COMMIT_PUSH_TEST_TAG).assertIsOff().assertTextEquals("Push to origin/feature after committing")
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).assertTextEquals("Commit")
        push.performClick().assertIsOn()
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).assertTextEquals("Commit and Push")
        onNodeWithTag(GIT_COMMIT_MESSAGE_TEST_TAG).performTextReplacement("Add the parser")
        // Kept for the next commit.
        onNodeWithTag(commitFile("src/Gone.kt")).performClick()
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).performClick()

        waitUntil(timeoutMillis = 5_000) { hasText("Pushing…") && hasText("To origin") }
        push.assertIsNotEnabled()
        vcs.repository.pushGate?.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { hasText("Committed and pushed to feature") }
        onNodeWithTag(GIT_COMMIT_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(1, vcs.repository.commitRequests.size)
        assertEquals(1, vcs.repository.pushes.get())

        // The choice is kept while the Repository dialog is open; the commit is made, so the dialog closes on a failed push.
        vcs.repository.pushGate = null
        vcs.repository.pushResult = VcsWriteResult.Failed("! [rejected] feature -> feature (fetch first)", "git push")
        onNodeWithText("Commit…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(commitFile("src/Gone.kt")) }
        onNodeWithTag(GIT_COMMIT_PUSH_TEST_TAG).assertIsOn()
        onNodeWithTag(GIT_COMMIT_MESSAGE_TEST_TAG).performTextReplacement("Remove the old file")
        onNodeWithTag(GIT_COMMIT_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Committed, but the push failed") }
        onNodeWithTag(GIT_COMMIT_DIALOG_TEST_TAG).assertDoesNotExist()
        onNodeWithText("Run in Terminal").performClick()
        assertEquals(listOf(Triple(tempDir, "git push", "Push")), terminals)
    }

    @Test
    fun `Pull and Push sit between Fetch and Stash, Pull says why it is disabled, and Push publishes a branch without an upstream`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Pull…") }

        val lefts = listOf("Fetch", "Pull…", "Push", "Stash…", "Commit…").map { onNodeWithText(it).getBoundsInRoot().left }
        assertEquals(lefts.sorted(), lefts)

        onNodeWithText("Pull…").assertIsNotEnabled().performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { hasText("feature doesn't track a remote branch") }
        onNodeWithText("Push").assertIsEnabled().performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { hasText("Publish feature to origin and track it") }
        onNodeWithText("Push").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Pushed to feature") }
        assertEquals(1, vcs.repository.pushes.get())
    }

    @Test
    fun `the Pull dialog selects the Git setting, warns when Fast-forward only will fail, and Rebase always stashes first`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.trackUpstream(ahead = 1, behind = 2)
        vcs.repository.pullModeResult = VcsRepoResult.Ok(VcsPullMode.MERGE)
        val diverged = "feature and origin/feature both have new commits. Fast-forward only will fail; choose Merge or Rebase."
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Pull…") }

        onNodeWithText("Push").performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { hasText("Push ↑1 to origin/feature") }

        onNodeWithText("Pull…").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { exists(pullMode(VcsPullMode.MERGE)) }
        onNodeWithText("Pull from origin/feature").assertExists()
        onNodeWithText("↓2 to pull · ↑1 to push, as of the last fetch").assertExists()
        rowWith(pullMode(VcsPullMode.MERGE), "(your Git setting)").assertIsSelected()
        onNodeWithTag(GIT_PULL_STASH_TEST_TAG).assertIsOff().assertIsEnabled()
        onNodeWithText(diverged).assertDoesNotExist()

        onNodeWithTag(pullMode(VcsPullMode.FAST_FORWARD_ONLY)).performClick().assertIsSelected()
        onNodeWithText(diverged).assertExists()
        // Rebase needs a clean tree: its stash is checked and locked, and the user's own choice comes back after.
        onNodeWithTag(pullMode(VcsPullMode.REBASE)).performClick()
        onNodeWithTag(GIT_PULL_STASH_TEST_TAG).assertIsOn().assertIsNotEnabled()
        onNodeWithText(diverged).assertDoesNotExist()
        onNodeWithTag(pullMode(VcsPullMode.MERGE)).performClick()
        onNodeWithTag(GIT_PULL_STASH_TEST_TAG).assertIsOff().performClick().assertIsOn()

        onNodeWithTag(GIT_PULL_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Pulled from origin/feature and restored your changes") }
        onNodeWithTag(GIT_PULL_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(VcsPullMode.MERGE), vcs.repository.pulls)
        assertEquals(listOf(VcsStashCommand.Push("Before pull"), VcsStashCommand.Pop(STASHES[0])), vcs.repository.stashCommands)
    }

    @Test
    fun `a Fast-forward only pull that fails says to pull with Merge or Rebase, and a rejected push says to pull first`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        repository.trackUpstream(ahead = 1, behind = 2)
        repository.uncommitted = VcsRepoResult.Ok(0)
        repository.worktree = emptyList()
        val command = "git pull --no-recurse-submodules --no-rebase --ff-only"
        repository.pullResult = VcsWriteResult.Failed("fatal: Not possible to fast-forward, aborting.", command)
        repository.pushResult = VcsWriteResult.Failed("! [rejected] feature -> feature (fetch first)", "git push")
        val terminals = CopyOnWriteArrayList<Triple<Path, String, String>>()
        setContent { themed { dialog(tempDir, vcs, onRunInTerminal = { root, command, title -> terminals += Triple(root, command, title) }) } }
        waitUntil(timeoutMillis = 5_000) { hasText("Pull…") }

        // Without a Git setting, Fast-forward only; with a clean working tree, nothing to stash.
        onNodeWithText("Pull…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(pullMode(VcsPullMode.FAST_FORWARD_ONLY)) }
        onNodeWithTag(pullMode(VcsPullMode.FAST_FORWARD_ONLY)).assertIsSelected()
        onNodeWithText("(your Git setting)").assertDoesNotExist()
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_PULL_STASH_TEST_TAG) }
        onNodeWithTag(GIT_PULL_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }
        onNodeWithText("Both sides have new commits. Pull again with Merge or Rebase.").assertExists()
        onNodeWithText("Run in Terminal").performClick()
        assertEquals(listOf(Triple(tempDir, command, "Pull")), terminals)

        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_WRITE_FAILURE_TEST_TAG))).performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText("Git command failed") }
        onNodeWithText("Push").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }
        onNodeWithText("origin/feature and feature have both changed. Pull first or, if you rebased feature, use Force push from Push… in its menu.").assertExists()
    }

    @Test
    fun `the menu's Pull opens the Pull dialog and its Push pushes, and Push says when there is nothing to push`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        repository.trackUpstream(ahead = 2, behind = 0)
        repository.pulledHead = null
        var action by mutableStateOf<AgentGitRepoAction?>(AgentGitRepoAction.PULL)
        setContent { themed { dialog(tempDir, vcs, action = action) } }
        waitUntil(timeoutMillis = 5_000) { exists(pullMode(VcsPullMode.FAST_FORWARD_ONLY)) }

        // HEAD did not move.
        onNodeWithTag(GIT_PULL_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Already up to date with origin/feature") }

        repository.aheadOfUpstream = 0
        action = null
        waitForIdle()
        action = AgentGitRepoAction.PUSH
        waitUntil(timeoutMillis = 5_000) { hasText("Pushed to origin/feature") }
        assertEquals(1, repository.pushes.get())
        onNodeWithText("Push").assertIsNotEnabled().performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { hasText("feature is up to date with origin/feature") }
    }

    @Test
    fun `a branch's menu opens on a right-click or its More button without selecting the row, and rebases either way after asking`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        // HEAD stays put, so the first rebase finds the branch up to date and the second one's target keeps its id.
        repository.rebasedHead = null
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        onNodeWithTag(branchRow("refs/heads/main")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Rebase feature onto main…") }
        listOf("Switch to main and Rebase It onto feature…", "Interactive Rebase feature onto main in Terminal", "Copy Name").forEach { onNodeWithText(it).assertExists() }
        assertTrue(exists(GIT_REPO_UNCOMMITTED_ROW_TEST_TAG), "the right-click keeps HEAD selected")
        assertFalse(exists(GIT_REPO_HISTORY_SWITCH_TEST_TAG))

        onNodeWithText("Rebase feature onto main…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REBASE_DIALOG_TEST_TAG) }
        onNodeWithText("Rebase feature onto main").assertExists()
        onNodeWithText("Moves the commits of feature that aren't on main on top of main. Each moved commit gets a new ID.").assertExists()
        onNodeWithText("Your uncommitted changes are put aside and come back when the rebase ends.").assertExists()
        assertTrue(repository.rebases.isEmpty())
        onNodeWithTag(GIT_REBASE_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("feature is already up to date with main") }
        onNodeWithTag(GIT_REBASE_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(BRANCH_OID to null), repository.rebases.toList())

        onNodeWithTag(branchRow("refs/heads/main")).performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { exists(branchMenu("refs/heads/main")) }
        onNodeWithTag(branchMenu("refs/heads/main")).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Switch to main and Rebase It onto feature…") }
        onNodeWithText("Switch to main and Rebase It onto feature…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REBASE_DIALOG_TEST_TAG) }
        onNodeWithText("Rebase main onto feature").assertExists()
        onNodeWithText("Switches to main first. Your uncommitted changes come along.").assertExists()
        onNodeWithText("Your uncommitted changes are put aside and come back when the rebase ends.").assertDoesNotExist()
        onNodeWithTag(GIT_REBASE_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Rebased main onto feature") }
        assertEquals(listOf(BRANCH_OID to null, HEAD_OID to "main"), repository.rebases.toList())
    }

    @Test
    fun `the checked-out branch's menu says why an item is disabled, and runs Interactive Rebase from the merge base in a terminal`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val terminals = CopyOnWriteArrayList<Triple<Path, String, String>>()
        var isAgentRunning by mutableStateOf(true)
        setContent { themed { dialog(tempDir, vcs, isAgentRunning = isAgentRunning, onRunInTerminal = { root, command, title -> terminals += Triple(root, command, title) }) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        // While the agent runs, every write says so; Copy Name still works.
        onNodeWithTag(branchRow("refs/heads/feature")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Rebase onto origin/main…") }
        assertEquals(6, onAllNodesWithText("Not available while the agent is running").fetchSemanticsNodes().size)
        onNodeWithText("New Branch from feature…").assertIsNotEnabled()
        onNodeWithText("Rename Branch…").assertIsNotEnabled()
        onNodeWithText("Copy Name").assertIsEnabled()
        onNodeWithText("Interactive Rebase in Terminal").assertIsNotEnabled()

        // The open menu follows: once the run ends, only Pull still says why.
        isAgentRunning = false
        waitUntil(timeoutMillis = 5_000) { !hasText("Not available while the agent is running") }
        onNodeWithText("New Branch from feature…").assertIsEnabled()
        onNodeWithText("feature doesn't track a remote branch").assertExists()
        onNodeWithText("Interactive Rebase in Terminal").performClick()
        waitUntil(timeoutMillis = 5_000) { terminals.isNotEmpty() }
        assertEquals(listOf(Triple(tempDir, "git rebase -i --autostash $BASE_OID", "Interactive Rebase: feature")), terminals.toList())
    }

    @Test
    fun `a rebase in progress shows its step, Continue waits for the conflicts to be marked resolved, and Skip and Abort ask first`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.operation = VcsRepoOperation.REBASE
        repository.rebaseProgress = VcsRebaseProgress(step = 2, total = 3, branch = "feature", stoppedOid = OLDER_COMMIT.id, subject = OLDER_COMMIT.subject, hasAutostash = true)
        tempDir.resolve("src").createDirectories()
        tempDir.resolve("src/Clash.kt").writeText("<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> topic\n")
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.CHANGES) } }
        waitUntil(timeoutMillis = 5_000) { exists(GIT_OPERATION_BANNER_TEST_TAG) }
        onNodeWithText("Rebasing feature, step 2 of 3.").assertExists()
        onNodeWithText("Your uncommitted changes come back when the rebase ends.").assertExists()
        assertFalse(hasText("Pull…"), "the banner replaces the write actions")

        // The conflict is the first row, so it is selected and shows its Mark Resolved button.
        waitUntil(timeoutMillis = 5_000) { exists(markResolved("src/Clash.kt")) }
        onNodeWithTag(operationStep(VcsOperationStep.CONTINUE)).assertIsNotEnabled().performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { hasText("Mark the conflicted file resolved first") }

        // The file still has markers, so Mark Resolved asks first.
        onNodeWithTag(markResolved("src/Clash.kt")).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt still has conflict markers") }
        onNodeWithText("Git will record it with the markers in it.").assertExists()
        assertTrue(repository.resolvedPaths.isEmpty())
        repository.worktree = WORKTREE.filter { it.status != VcsFileStatus.CONFLICTED }
        onNodeWithTag(GIT_MARK_RESOLVED_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Marked src/Clash.kt resolved") }
        assertEquals(listOf(listOf("src/Clash.kt")), repository.resolvedPaths.toList())
        waitUntil(timeoutMillis = 5_000) { !exists(markResolved("src/Clash.kt")) }
        onNodeWithTag(operationStep(VcsOperationStep.CONTINUE)).assertIsEnabled()

        onNodeWithTag(operationStep(VcsOperationStep.SKIP)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Skip this commit?") }
        onNodeWithText("Write the guide (eeeeeee) is left out of feature, with its changes. Conflicts you resolved in it are lost.").assertExists()
        assertTrue(repository.steps.isEmpty())
        onNodeWithTag(operationConfirm(VcsOperationStep.SKIP)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Skipped the commit") }

        repository.afterWrite = {
            repository.operation = null
            repository.rebaseProgress = null
        }
        onNodeWithTag(operationStep(VcsOperationStep.ABORT)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Abort the rebase?") }
        onNodeWithText("feature goes back to where it was before the rebase. Conflicts you resolved are lost.").assertExists()
        onNodeWithText("Your put-aside changes come back.").assertExists()
        onNodeWithTag(operationConfirm(VcsOperationStep.ABORT)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Rebase aborted. feature is back where it was.") }
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_OPERATION_BANNER_TEST_TAG) && hasText("Pull…") }
        assertEquals(listOf(VcsOperationStep.SKIP, VcsOperationStep.ABORT), repository.steps.toList())
    }

    @Test
    fun `a rebase that stops at a conflict shows the uncommitted changes and the step, and Continue finishes it once the file is marked resolved`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.rebaseResult = VcsWriteResult.Failed("CONFLICT (content): Merge conflict in src/Clash.kt", "git rebase --autostash $BRANCH_OID")
        repository.afterWrite = {
            repository.operation = VcsRepoOperation.REBASE
            repository.rebaseProgress = VcsRebaseProgress(step = 1, total = 2, branch = "feature", stoppedOid = OLDER_COMMIT.id, subject = OLDER_COMMIT.subject, hasAutostash = false)
        }
        setContent { themed { dialog(tempDir, vcs, view = AgentGitRepoView.HISTORY) } }
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_COMMIT_FILES_TEST_TAG) }
        assertFalse(exists(GIT_REPO_CHANGES_LIST_TEST_TAG))

        openBranches()
        onNodeWithTag(branchRow("refs/heads/main")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Rebase feature onto main…") }
        onNodeWithText("Rebase feature onto main…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REBASE_CONFIRM_TEST_TAG) }
        onNodeWithTag(GIT_REBASE_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Stopped at a conflict in step 1 of 2. Resolve the files, mark them resolved, then Continue.") }
        onNodeWithText("Rebasing feature, step 1 of 2.").assertExists()
        assertFalse(hasText("Git command failed"), "a stop is not a failure")
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_CHANGES_LIST_TEST_TAG) && hasText("src/Clash.kt at worktree") }

        // The row's right-click menu marks it resolved; a file without markers needs no confirmation.
        repository.worktree = WORKTREE.filter { it.status != VcsFileStatus.CONFLICTED }
        textIn(GIT_REPO_CHANGES_LIST_TEST_TAG, "src/Clash.kt").performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Mark Resolved") }
        onNodeWithText("Copy Path").assertExists()
        assertFalse(hasText("Discard Changes…"), "a conflict is Mark Resolved's")
        onNodeWithText("Remove…").assertIsNotEnabled()
        onNodeWithText("Mark Resolved").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Marked src/Clash.kt resolved") }
        assertEquals(listOf(listOf("src/Clash.kt")), repository.resolvedPaths.toList())

        repository.afterWrite = {
            repository.operation = null
            repository.rebaseProgress = null
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(operationStep(VcsOperationStep.CONTINUE)) and isEnabledMatcher()).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag(operationStep(VcsOperationStep.CONTINUE)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Rebase finished") }
        assertEquals(listOf(VcsOperationStep.CONTINUE), repository.steps.toList())
        assertFalse(exists(GIT_OPERATION_BANNER_TEST_TAG))
    }

    @Test
    fun `a merge commit's Cherry-pick item is disabled and says to use the terminal`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openMainCommits()

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, MERGE_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Cherry-pick onto feature…") }
        onNodeWithText("Cherry-pick onto feature…").assertIsNotEnabled()
        onNodeWithText("Use the terminal for a merge commit").assertExists()
        assertTrue(vcs.repository.cherryPicks.isEmpty())
    }

    @Test
    fun `a commit's menu cherry-picks it onto the checked-out branch after asking, and the options start off`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openMainCommits()

        openCherryPick(OLDER_COMMIT)
        onNodeWithText("Cherry-pick eeeeeee onto feature?").assertExists()
        onNode(hasTextMatcher(OLDER_COMMIT.subject) and hasAnyAncestor(hasTestTag(GIT_CHERRY_PICK_DIALOG_TEST_TAG))).assertExists()
        onNodeWithText("Applies the changes of this commit to feature as a new commit, with a new ID.").assertExists()
        onNodeWithText("You have uncommitted changes. Git refuses if the commit changes the same files; commit or stash them first.").assertExists()
        onNodeWithTag(GIT_CHERRY_PICK_RECORD_ORIGIN_TEST_TAG).assertIsOff().assertIsEnabled()
        onNodeWithTag(GIT_CHERRY_PICK_NO_COMMIT_TEST_TAG).assertIsOff()

        // Without a commit there is no message to add a line to, so that option is off and greyed out.
        onNodeWithTag(GIT_CHERRY_PICK_RECORD_ORIGIN_TEST_TAG).performClick()
        onNodeWithTag(GIT_CHERRY_PICK_NO_COMMIT_TEST_TAG).performClick()
        onNodeWithTag(GIT_CHERRY_PICK_RECORD_ORIGIN_TEST_TAG).assertIsOff().assertIsNotEnabled()
        onNodeWithTag(GIT_CHERRY_PICK_NO_COMMIT_TEST_TAG).performClick()
        onNodeWithTag(GIT_CHERRY_PICK_RECORD_ORIGIN_TEST_TAG).assertIsOn().assertIsEnabled()
        assertTrue(repository.cherryPicks.isEmpty())

        onNodeWithTag(GIT_CHERRY_PICK_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Cherry-picked eeeeeee onto feature") }
        onNodeWithTag(GIT_CHERRY_PICK_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(Triple(OLDER_COMMIT.id, true, false)), repository.cherryPicks.toList())
    }

    @Test
    fun `the upstream-only group's commits have a Cherry-pick menu on their More button, and without committing says so`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.trackUpstream(ahead = 1, behind = 2)
        repository.logFor = ::upstreamLog
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_UPSTREAM_ONLY_TEST_TAG) && hasText(OLDER_COMMIT.subject) }
        onNodeWithTag(GIT_REPO_UPSTREAM_ONLY_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(UPSTREAM_ONLY[0].subject) }

        val upstream = "$GIT_COMMIT_MENU_TEST_TAG-${UPSTREAM_ONLY[0].id}"
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, UPSTREAM_ONLY[0].subject).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(upstream) }
        onNodeWithTag(upstream).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Cherry-pick onto feature…") }
        onNodeWithText("Cherry-pick onto feature…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_CHERRY_PICK_DIALOG_TEST_TAG) }
        onNodeWithTag(GIT_CHERRY_PICK_NO_COMMIT_TEST_TAG).performClick()
        onNodeWithTag(GIT_CHERRY_PICK_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Applied 7777777 to the working tree. Nothing was committed.") }
        assertEquals(listOf(Triple(UPSTREAM_ONLY[0].id, false, true)), repository.cherryPicks.toList())
    }

    @Test
    fun `a cherry-pick that stops at a conflict shows its banner with Continue, Skip and Abort, which ask first`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.cherryPickResult = VcsWriteResult.Failed("CONFLICT (content): Merge conflict in src/Clash.kt", "git cherry-pick ${OLDER_COMMIT.id}")
        repository.afterWrite = { repository.operation = VcsRepoOperation.CHERRY_PICK }
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openMainCommits()
        openCherryPick(OLDER_COMMIT)
        onNodeWithTag(GIT_CHERRY_PICK_CONFIRM_TEST_TAG).performClick()

        waitUntil(timeoutMillis = 5_000) { hasText("Stopped at a conflict. Resolve the files, mark them resolved, then Continue, or Skip this commit.") }
        onNodeWithText("A cherry-pick is in progress.").assertExists()
        onNodeWithText("Resolve any conflicts and mark the files resolved, then Continue. If the commit is already in this branch, Skip it.").assertExists()
        assertFalse(hasText("Git command failed"), "a stop is not a failure")
        assertEquals(listOf(Triple(OLDER_COMMIT.id, false, false)), repository.cherryPicks.toList())

        onNodeWithTag(operationStep(VcsOperationStep.SKIP)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Skip this commit?") }
        onNodeWithText("The commit is left out of feature, with its changes. Conflicts you resolved in it are lost.").assertExists()
        assertTrue(repository.steps.isEmpty())
        onNodeWithTag(operationConfirm(VcsOperationStep.SKIP)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Skipped the commit") }

        repository.afterWrite = { repository.operation = null }
        onNodeWithTag(operationStep(VcsOperationStep.ABORT)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Abort the cherry-pick?") }
        onNodeWithText("feature goes back to where it was before the cherry-pick. Conflicts you resolved are lost.").assertExists()
        onNodeWithTag(operationConfirm(VcsOperationStep.ABORT)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Cherry-pick aborted. feature is back where it was.") }
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_OPERATION_BANNER_TEST_TAG) }
        assertEquals(listOf(VcsOperationStep.SKIP, VcsOperationStep.ABORT), repository.steps.toList())
    }

    @Test
    fun `a refused cherry-pick says nothing was committed, and, applied without committing, where a conflict would be`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.cherryPickResult = VcsWriteResult.Failed("error: your local changes would be overwritten by cherry-pick.", "git cherry-pick ${OLDER_COMMIT.id}")
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openMainCommits()

        openCherryPick(OLDER_COMMIT)
        onNodeWithTag(GIT_CHERRY_PICK_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_WRITE_FAILURE_TEST_TAG) }
        onNodeWithText("Nothing was committed. If your uncommitted changes are in the way, commit or stash them, then try again.").assertExists()
        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_WRITE_FAILURE_TEST_TAG))).performClick()
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_WRITE_FAILURE_TEST_TAG) }

        openCherryPick(OLDER_COMMIT)
        onNodeWithTag(GIT_CHERRY_PICK_NO_COMMIT_TEST_TAG).performClick()
        onNodeWithTag(GIT_CHERRY_PICK_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) {
            hasText("Nothing was committed. If git stopped at a conflict, resolve it in the Uncommitted changes list; otherwise commit or stash your own uncommitted changes first.")
        }
        assertEquals(listOf(Triple(OLDER_COMMIT.id, false, false), Triple(OLDER_COMMIT.id, false, true)), repository.cherryPicks.toList())
    }

    @Test
    fun `a commit of the checked-out branch has a Revert menu, not a Cherry-pick one, and a merge commit's is disabled`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(MERGE_COMMIT.subject) }

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, MERGE_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Revert Commit…") }
        onNodeWithText("Revert Commit…").assertIsNotEnabled()
        onNodeWithText("Use the terminal for a merge commit").assertExists()
        assertFalse(hasText("Cherry-pick onto feature…"))
        assertTrue(vcs.repository.reverts.isEmpty())
    }

    @Test
    fun `a commit's menu reverts it on the checked-out branch after asking, and not committing starts off`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        openRevert(OLDER_COMMIT)
        onNodeWithText("Revert eeeeeee on feature?").assertExists()
        onNode(hasTextMatcher(OLDER_COMMIT.subject) and hasAnyAncestor(hasTestTag(GIT_REVERT_DIALOG_TEST_TAG))).assertExists()
        onNodeWithText("Adds a new commit to feature that undoes the changes of this commit. The commit itself stays in the history.").assertExists()
        onNodeWithText("You have uncommitted changes. Git refuses if the commit changes the same files; commit or stash them first.").assertExists()
        onNodeWithTag(GIT_REVERT_NO_COMMIT_TEST_TAG).assertIsOff()
        assertTrue(repository.reverts.isEmpty())

        onNodeWithTag(GIT_REVERT_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Reverted eeeeeee on feature") }
        onNodeWithTag(GIT_REVERT_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(OLDER_COMMIT.id to false), repository.reverts.toList())

        openRevert(OLDER_COMMIT)
        onNodeWithTag(GIT_REVERT_NO_COMMIT_TEST_TAG).performClick()
        onNodeWithTag(GIT_REVERT_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Reverted eeeeeee in the working tree. Nothing was committed.") }
        assertEquals(listOf(OLDER_COMMIT.id to false, OLDER_COMMIT.id to true), repository.reverts.toList())
    }

    @Test
    fun `a commit's Reset asks for a mode, starting on Mixed, warns before Hard, and runs the one chosen`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        openReset(OLDER_COMMIT)
        onNodeWithText("Reset feature to eeeeeee?").assertExists()
        onNode(hasTextMatcher(OLDER_COMMIT.subject) and hasAnyAncestor(hasTestTag(GIT_RESET_DIALOG_TEST_TAG))).assertExists()
        onNodeWithTag(resetMode(VcsResetMode.MIXED)).assertIsSelected()
        assertFalse(hasText("You have uncommitted changes. A hard reset discards them, and they cannot be restored."))
        onNodeWithTag(resetMode(VcsResetMode.HARD)).performClick().assertIsSelected()
        onNodeWithText("You have uncommitted changes. A hard reset discards them, and they cannot be restored.").assertExists()
        assertTrue(repository.resets.isEmpty())

        onNodeWithTag(GIT_RESET_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Reset feature to eeeeeee. It was at aaaaaaa.") }
        onNodeWithTag(GIT_RESET_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf(OLDER_COMMIT.id to VcsResetMode.HARD), repository.resets.toList())

        openReset(OLDER_COMMIT)
        onNodeWithTag(resetMode(VcsResetMode.MIXED)).assertIsSelected()
        onNodeWithTag(GIT_RESET_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { repository.resets.size == 2 }
        assertEquals(OLDER_COMMIT.id to VcsResetMode.MIXED, repository.resets.last())

        openReset(OLDER_COMMIT)
        onNodeWithText("Cancel").performClick()
        onNodeWithTag(GIT_RESET_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(2, repository.resets.size)
    }

    @Test
    fun `Reset is disabled on the commit the branch is at already, and with no branch checked out`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.head = OLDER_COMMIT.id
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Reset feature to Here…") }
        onNodeWithText("Reset feature to Here…").assertIsNotEnabled()
        onNodeWithText("feature is already at this commit").assertExists()
        assertTrue(vcs.repository.resets.isEmpty())
    }

    @Test
    fun `Reset on a detached HEAD says to switch to a branch first`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.branch = null
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Reset aaaaaaa to Here…") }
        onNodeWithText("Reset aaaaaaa to Here…").assertIsNotEnabled()
        onNodeWithText("Switch to a branch to reset it").assertExists()
        assertTrue(vcs.repository.resets.isEmpty())
    }

    @Test
    fun `Checkout Commit on a clean working tree detaches HEAD at the commit at once, with no dialog`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.repository.uncommitted = VcsRepoResult.Ok(0)
        vcs.repository.worktree = emptyList()
        val changed = CopyOnWriteArrayList<Path>()
        setContent { themed { dialog(tempDir, vcs, onWorkingTreeChanged = { changed.add(it) }) } }
        waitUntil(timeoutMillis = 5_000) { hasText(OLDER_COMMIT.subject) }

        pickCheckout(OLDER_COMMIT)
        waitUntil(timeoutMillis = 5_000) { hasText("Checked out eeeeeee (detached HEAD)") }
        onNodeWithText("Check out eeeeeee?").assertDoesNotExist()
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Detached(OLDER_COMMIT.id)), vcs.repository.switchTargets)
        assertTrue(vcs.repository.stashCommands.isEmpty())
        assertEquals(listOf(tempDir), changed)
    }

    @Test
    fun `with uncommitted changes Checkout Commit asks first, and stashes them or keeps them`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        pickCheckout(OLDER_COMMIT)
        waitUntil(timeoutMillis = 5_000) { hasText("Check out eeeeeee?") }
        onNodeWithText("You have uncommitted changes.").assertExists()
        onNodeWithText("Cancel").performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText("Check out eeeeeee?") }
        assertTrue(vcs.repository.switchTargets.isEmpty())

        pickCheckout(OLDER_COMMIT)
        waitUntil(timeoutMillis = 5_000) { hasText("Check out eeeeeee?") }
        onNodeWithTag(GIT_SWITCH_STASH_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Stashed changes and checked out eeeeeee (detached HEAD)") }
        assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Push()), vcs.repository.stashCommands)
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Detached(OLDER_COMMIT.id)), vcs.repository.switchTargets)
    }

    @Test
    fun `another branch's commit has Checkout Commit next to Cherry-pick, and keeping the changes checks it out`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openMainCommits()

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Checkout Commit") }
        onNodeWithText("Cherry-pick onto feature…").assertIsEnabled()
        onNodeWithText("Checkout Commit").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Check out eeeeeee?") }
        onNodeWithTag(GIT_SWITCH_KEEP_CHANGES_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Checked out eeeeeee (detached HEAD)") }
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Detached(OLDER_COMMIT.id)), vcs.repository.switchTargets)
        assertTrue(vcs.repository.stashCommands.isEmpty())
    }

    @Test
    fun `Checkout Commit is disabled on the commit HEAD is already detached at`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir)
        vcs.repository.branch = null
        vcs.repository.head = OLDER_COMMIT.id
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Checkout Commit") }
        onNodeWithText("Checkout Commit").assertIsNotEnabled()
        onNodeWithText("HEAD is already detached at this commit").assertExists()
        assertTrue(vcs.repository.switchTargets.isEmpty())
    }

    @Test
    fun `Create Tag asks for a valid new name, adds an optional message, and creates the tag without publishing it`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        openCreateTag(OLDER_COMMIT)
        onNodeWithText("Create tag at eeeeeee").assertExists()
        onNodeWithTag(GIT_CREATE_TAG_DIALOG_TEST_TAG).assertExists()
        onNodeWithText("Message (optional)").assertExists()
        onNodeWithTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG).assertIsNotEnabled()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_CREATE_TAG_PUBLISH_TEST_TAG) }
        onNodeWithTag(GIT_CREATE_TAG_PUBLISH_TEST_TAG).assertIsOff()

        // The tag list loads with the dialog, so a name that is taken is refused.
        onNodeWithTag(GIT_CREATE_TAG_NAME_TEST_TAG).performTextReplacement("v1.0")
        waitUntil(timeoutMillis = 5_000) { hasText("A tag named v1.0 already exists") }
        onNodeWithTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG).assertIsNotEnabled()
        onNodeWithTag(GIT_CREATE_TAG_NAME_TEST_TAG).performTextReplacement("bad..name")
        waitUntil(timeoutMillis = 5_000) { hasText("Not a valid tag name") }
        onNodeWithTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG).assertIsNotEnabled()

        onNodeWithTag(GIT_CREATE_TAG_NAME_TEST_TAG).performTextReplacement("  v3.0 ")
        onNodeWithTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG).assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Created tag v3.0") }
        onNodeWithTag(GIT_CREATE_TAG_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf("create v3.0 ${OLDER_COMMIT.id}"), repository.tagWrites.toList())
    }

    @Test
    fun `Create Tag with a message and Publish creates an annotated tag and pushes it, and says when only the push failed`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        openCreateTag(OLDER_COMMIT)
        waitUntil(timeoutMillis = 5_000) { exists(GIT_CREATE_TAG_PUBLISH_TEST_TAG) }
        onNodeWithText("Publish the tag to origin").assertExists()
        onNodeWithTag(GIT_CREATE_TAG_NAME_TEST_TAG).performTextReplacement("v3.0")
        onNodeWithTag(GIT_CREATE_TAG_MESSAGE_TEST_TAG).performTextReplacement("Release 3.0")
        onNodeWithTag(GIT_CREATE_TAG_PUBLISH_TEST_TAG).performClick()
        onNodeWithTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Created tag v3.0 and published it to origin") }
        assertEquals(listOf("create v3.0 ${OLDER_COMMIT.id} -m Release 3.0", "push origin v3.0"), repository.tagWrites.toList())

        // The tag stays when the push fails, and the title says so.
        repository.tagWrites.clear()
        repository.pushTagResult = VcsWriteResult.Failed("! [remote rejected] v4.0 (permission denied)", "git push origin refs/tags/v4.0")
        openCreateTag(OLDER_COMMIT)
        waitUntil(timeoutMillis = 5_000) { exists(GIT_CREATE_TAG_PUBLISH_TEST_TAG) }
        onNodeWithTag(GIT_CREATE_TAG_NAME_TEST_TAG).performTextReplacement("v4.0")
        onNodeWithTag(GIT_CREATE_TAG_PUBLISH_TEST_TAG).performClick()
        onNodeWithTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Created v4.0, but could not publish it to origin") }
        assertEquals(listOf("create v4.0 ${OLDER_COMMIT.id}", "push origin v4.0"), repository.tagWrites.toList())
        assertTrue(repository.tagList.any { it.fullName == "refs/tags/v4.0" })
    }

    @Test
    fun `without a remote Create Tag has no Publish option`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.tagRemoteResult = VcsRepoResult.Ok(null)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        openCreateTag(OLDER_COMMIT)
        onNodeWithTag(GIT_CREATE_TAG_NAME_TEST_TAG).performTextReplacement("v3.0")
        assertFalse(exists(GIT_CREATE_TAG_PUBLISH_TEST_TAG))
        onNodeWithTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Created tag v3.0") }
        assertEquals(listOf("create v3.0 ${OLDER_COMMIT.id}"), repository.tagWrites.toList())
    }

    @Test
    fun `a commit of another branch has Create Tag between Checkout Commit and Cherry-pick`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openMainCommits()

        openCreateTag(OLDER_COMMIT)
        onNodeWithText("Create tag at eeeeeee").assertExists()
    }

    @Test
    fun `every commit's menu ends with Copy Commit ID, which copies the full SHA-1, even when Revert is disabled`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val clipboard = RecordingClipboard()
        setContent { CompositionLocalProvider(LocalClipboardManager provides clipboard) { themed { dialog(tempDir, vcs) } } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(MERGE_COMMIT.subject) }

        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, MERGE_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Copy Commit ID") }
        onNodeWithText("Revert Commit…").assertIsNotEnabled()
        onNodeWithText("Copy Commit ID").assertIsEnabled().performClick()
        assertEquals(MERGE_COMMIT.id, clipboard.getText()?.text)

        openMainCommits()
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Copy Commit ID") }
        onNodeWithText("Copy Commit ID").performClick()
        assertEquals(OLDER_COMMIT.id, clipboard.getText()?.text)
    }

    @Test
    fun `a revert that stops at a conflict shows its banner with Continue, Skip and Abort, which ask first`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.revertResult = VcsWriteResult.Failed("CONFLICT (content): Merge conflict in src/Clash.kt", "git revert --no-edit ${OLDER_COMMIT.id}")
        repository.afterWrite = { repository.operation = VcsRepoOperation.REVERT }
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }
        openRevert(OLDER_COMMIT)
        onNodeWithTag(GIT_REVERT_CONFIRM_TEST_TAG).performClick()

        waitUntil(timeoutMillis = 5_000) { hasText("Stopped at a conflict. Resolve the files, mark them resolved, then Continue, or Skip this commit.") }
        onNodeWithText("A revert is in progress.").assertExists()
        onNodeWithText("Resolve any conflicts and mark the files resolved, then Continue, or Skip this commit.").assertExists()
        assertFalse(hasText("Git command failed"), "a stop is not a failure")
        assertEquals(listOf(OLDER_COMMIT.id to false), repository.reverts.toList())

        onNodeWithTag(operationStep(VcsOperationStep.SKIP)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Skip this commit?") }
        onNodeWithText("This commit is not reverted in feature. Conflicts you resolved in it are lost.").assertExists()
        assertTrue(repository.steps.isEmpty())
        onNodeWithTag(operationConfirm(VcsOperationStep.SKIP)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Skipped the commit") }

        repository.afterWrite = { repository.operation = null }
        onNodeWithTag(operationStep(VcsOperationStep.ABORT)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Abort the revert?") }
        onNodeWithText("feature goes back to where it was before the revert. Conflicts you resolved are lost.").assertExists()
        onNodeWithTag(operationConfirm(VcsOperationStep.ABORT)).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Revert aborted. feature is back where it was.") }
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_OPERATION_BANNER_TEST_TAG) }
        assertEquals(listOf(VcsOperationStep.SKIP, VcsOperationStep.ABORT), repository.steps.toList())
    }

    @Test
    fun `a refused revert says nothing was committed, and, without committing, where a conflict would be`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.revertResult = VcsWriteResult.Failed("error: your local changes would be overwritten by revert.", "git revert --no-edit ${OLDER_COMMIT.id}")
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") && hasText(OLDER_COMMIT.subject) }

        openRevert(OLDER_COMMIT)
        onNodeWithTag(GIT_REVERT_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_WRITE_FAILURE_TEST_TAG) }
        onNodeWithText("Nothing was committed. If your uncommitted changes are in the way, commit or stash them, then try again.").assertExists()
        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_WRITE_FAILURE_TEST_TAG))).performClick()
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_WRITE_FAILURE_TEST_TAG) }

        openRevert(OLDER_COMMIT)
        onNodeWithTag(GIT_REVERT_NO_COMMIT_TEST_TAG).performClick()
        onNodeWithTag(GIT_REVERT_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) {
            hasText("Nothing was committed. If git stopped at a conflict, resolve it in the Uncommitted changes list; otherwise commit or stash your own uncommitted changes first.")
        }
        assertEquals(listOf(OLDER_COMMIT.id to false, OLDER_COMMIT.id to true), repository.reverts.toList())
    }

    @Test
    fun `Push from the branch's menu warns when the upstream has new commits, and Force push says what it removes and pushes with a lease`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.trackUpstream(ahead = 1, behind = 2)
        repository.pushResult = VcsWriteResult.Failed("! [rejected] feature -> feature (stale info)", "git push --force-with-lease")
        val behind = "origin/feature has commits that feature doesn't. Push will be rejected. Pull first or, if you rebased feature, Force push."
        val removes = "2 commits on origin/feature that aren't on feature will be removed from the remote."
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        onNodeWithTag(branchRow("refs/heads/feature")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Push…") }
        onNodeWithText("Push…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_PUSH_DIALOG_TEST_TAG) }
        onNodeWithText("Push feature to origin/feature").assertExists()
        onNodeWithText("↑1 to push · ↓2 to pull, as of the last fetch").assertExists()
        onNodeWithText(behind).assertExists()
        onNodeWithText(removes).assertDoesNotExist()
        onNodeWithTag(GIT_PUSH_CONFIRM_TEST_TAG).assertTextContains("Push")

        onNodeWithTag(GIT_PUSH_FORCE_TEST_TAG).assertIsOff().performClick().assertIsOn()
        onNodeWithText(behind).assertDoesNotExist()
        onNodeWithText(removes).assertExists()
        onNodeWithTag(GIT_PUSH_CONFIRM_TEST_TAG).assertTextContains("Force Push").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }
        onNodeWithTag(GIT_PUSH_DIALOG_TEST_TAG).assertDoesNotExist()
        onNodeWithText("Force push refuses when origin/feature has commits you haven't seen. Fetch, look at them in History, then try again.").assertExists()

        // Opened again, Force push is off.
        repository.pushResult = VcsWriteResult.Done()
        onNodeWithTag(branchRow("refs/heads/feature")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Push…") }
        onNodeWithText("Push…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_PUSH_DIALOG_TEST_TAG) }
        onNodeWithTag(GIT_PUSH_FORCE_TEST_TAG).assertIsOff().performClick()
        onNodeWithTag(GIT_PUSH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Force-pushed to origin/feature") }
        assertEquals(listOf(true, true), repository.pushForces.toList())
    }

    @Test
    fun `Delete Branch always deletes the local branch, offers its upstream unchecked, deletes only the remote one from its menu, and is not on the checked-out branch's menu`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.branchList = BRANCHES + topicAndUpstream()
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        openDeleteBranch("refs/heads/topic")
        onNodeWithText("Delete topic?").assertExists()
        onNodeWithText("Deletes the local branch topic, even when it has commits that aren't on any other branch. Those commits are lost with it.").assertExists()
        onNodeWithText("Also delete the remote branch origin/topic").assertExists()
        onNodeWithText("Removes it from the remote for everyone. If that fails, the local branch is still deleted.").assertExists()
        onNodeWithTag(GIT_DELETE_BRANCH_REMOTE_TEST_TAG).assertIsOff().performClick().assertIsOn()
        assertTrue(repository.deletedBranches.isEmpty())
        onNodeWithTag(GIT_DELETE_BRANCH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted topic and origin/topic") }
        onNodeWithTag(GIT_DELETE_BRANCH_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf("topic", "refs/remotes/origin/topic"), repository.deletedBranches.toList())
        waitUntil(timeoutMillis = 5_000) { !exists(branchRow("refs/heads/topic")) && !exists(branchRow("refs/remotes/origin/topic")) }

        // A local branch without an upstream has no checkbox.
        openDeleteBranch("refs/heads/main")
        onNodeWithText("Deletes the local branch main, even when it has commits that aren't on any other branch. Those commits are lost with it.").assertExists()
        assertFalse(exists(GIT_DELETE_BRANCH_REMOTE_TEST_TAG))
        onNodeWithTag(GIT_DELETE_BRANCH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted main") }
        assertEquals(listOf("topic", "refs/remotes/origin/topic", "main"), repository.deletedBranches.toList())

        // A remote branch's menu deletes only it.
        openDeleteBranch("refs/remotes/origin/develop")
        onNodeWithText("Delete origin/develop?").assertExists()
        onNodeWithText("Removes origin/develop from the remote for everyone. Git refuses when it has commits you haven't fetched.").assertExists()
        assertFalse(exists(GIT_DELETE_BRANCH_REMOTE_TEST_TAG))
        onNodeWithTag(GIT_DELETE_BRANCH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted origin/develop") }
        assertEquals(listOf("topic", "refs/remotes/origin/topic", "main", "refs/remotes/origin/develop"), repository.deletedBranches.toList())

        onNodeWithTag(branchRow("refs/heads/feature")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Copy Name") }
        assertFalse(hasText("Delete Branch…"), "git can't delete the checked-out branch")
    }

    @Test
    fun `Delete Branch keeps the upstream when unchecked, keeps the local branch deleted when the remote one fails, and says to fetch`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.branchList = BRANCHES.map { if (it.ref.shortName == "main") it.copy(upstream = "origin/main") else it } + topicAndUpstream()
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        openDeleteBranch("refs/heads/main")
        onNodeWithTag(GIT_DELETE_BRANCH_REMOTE_TEST_TAG).assertIsOff()
        onNodeWithTag(GIT_DELETE_BRANCH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted main") }
        assertEquals(listOf("main"), repository.deletedBranches.toList())
        waitUntil(timeoutMillis = 5_000) { !exists(branchRow("refs/heads/main")) }
        assertTrue(exists(branchRow("refs/remotes/origin/main")))

        repository.deleteRemoteBranchResult = VcsWriteResult.Failed("! [rejected] topic (stale info)", "git push --delete origin topic")
        openDeleteBranch("refs/heads/topic")
        onNodeWithTag(GIT_DELETE_BRANCH_REMOTE_TEST_TAG).performClick()
        onNodeWithTag(GIT_DELETE_BRANCH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted topic, but not origin/topic") }
        onNodeWithText("Fetch, then try again: origin/topic may already be deleted on the remote, or have new commits.").assertExists()
        onNodeWithText("! [rejected] topic (stale info)").assertExists()
        assertEquals(listOf("main", "topic", "refs/remotes/origin/topic"), repository.deletedBranches.toList())
        waitUntil(timeoutMillis = 5_000) { !exists(branchRow("refs/heads/topic")) }
        assertTrue(exists(branchRow("refs/remotes/origin/topic")))

        openDeleteBranch("refs/remotes/origin/develop")
        onNodeWithTag(GIT_DELETE_BRANCH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Fetch, then try again: origin/develop may already be deleted on the remote, or have new commits.") }
        onNodeWithText("Git command failed").assertExists()
        assertEquals(listOf("main", "topic", "refs/remotes/origin/topic", "refs/remotes/origin/develop"), repository.deletedBranches.toList())
    }

    @Test
    fun `Rename Branch is on local branches' menus only, refuses the same name, a taken one and a bad one, and renames the branch, the checked-out one too`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.branchList = BRANCHES + topicAndUpstream()
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        openRenameBranch("refs/heads/topic")
        onNodeWithText("Rename topic").assertExists()
        onNodeWithText("Only the local branch is renamed. origin/topic on the remote keeps its name, and this branch keeps tracking it.").assertExists()
        val name = onNodeWithTag(GIT_RENAME_BRANCH_NAME_TEST_TAG)
        val rename = onNodeWithTag(GIT_RENAME_BRANCH_CONFIRM_TEST_TAG)
        name.assertTextContains("topic")
        rename.assertIsNotEnabled()
        name.performTextReplacement("main")
        waitUntil(timeoutMillis = 5_000) { hasText("A branch named main already exists") }
        rename.assertIsNotEnabled()
        name.performTextReplacement("my topic")
        waitUntil(timeoutMillis = 5_000) { hasText("Not a valid branch name") }
        rename.assertIsNotEnabled()
        name.performKeyInput { pressKey(Key.Enter) }
        assertTrue(repository.renamedBranches.isEmpty())

        name.performTextReplacement("  topic-2 ")
        rename.assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Renamed topic to topic-2") }
        onNodeWithTag(GIT_RENAME_BRANCH_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf("topic -> topic-2"), repository.renamedBranches.toList())
        waitUntil(timeoutMillis = 5_000) { exists(branchRow("refs/heads/topic-2")) && !exists(branchRow("refs/heads/topic")) }

        // The checked-out branch can be renamed, and Enter renames.
        openRenameBranch("refs/heads/feature")
        onNodeWithText("Rename feature").assertExists()
        onAllNodesWithText("Only the local branch is renamed", substring = true).assertCountEquals(0)
        val featureName = onNodeWithTag(GIT_RENAME_BRANCH_NAME_TEST_TAG)
        featureName.performTextReplacement("feature-2")
        featureName.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { hasText("Renamed feature to feature-2") }
        assertEquals(listOf("topic -> topic-2", "feature -> feature-2"), repository.renamedBranches.toList())

        onNodeWithTag(branchRow("refs/remotes/origin/develop")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Copy Name") }
        assertFalse(hasText("Rename Branch…"), "a remote branch is renamed on its remote, which this does not do")
    }

    @Test
    fun `Rename Branch says why git refused`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.renameBranchResult = VcsWriteResult.Failed("fatal: Branch rename failed", "git branch -m main trunk")
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        openRenameBranch("refs/heads/main")
        onNodeWithTag(GIT_RENAME_BRANCH_NAME_TEST_TAG).performTextReplacement("trunk")
        onNodeWithTag(GIT_RENAME_BRANCH_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Git command failed") }
        onNodeWithText("fatal: Branch rename failed").assertExists()
        assertTrue(exists(branchRow("refs/heads/main")))
    }

    @Test
    fun `a tag's menu pushes it to the remote after asking, and has New Branch, Copy and Delete`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()
        scrollToTag("refs/tags/v1.0")

        onNodeWithTag(tagRow("refs/tags/v1.0")).performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { exists(tagMenu("refs/tags/v1.0")) }
        onNodeWithTag(tagMenu("refs/tags/v1.0")).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Push Tag to origin…") }
        listOf("New Branch from v1.0…", "Copy Name", "Copy Commit ID", "Delete Tag…").forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Push Tag to origin…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_PUSH_TAG_DIALOG_TEST_TAG) }
        onNodeWithText("Push v1.0 to origin?").assertExists()
        assertTrue(repository.tagWrites.isEmpty())
        onNodeWithTag(GIT_PUSH_TAG_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Pushed v1.0 to origin") }
        onNodeWithTag(GIT_PUSH_TAG_DIALOG_TEST_TAG).assertDoesNotExist()
        assertEquals(listOf("push origin v1.0"), repository.tagWrites.toList())
    }

    @Test
    fun `Delete Tag deletes the local tag, and the remote one first when asked to, and says so when only the remote one went`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        openDeleteTag("refs/tags/release/v2.0")
        onNodeWithText("Delete tag release/v2.0?").assertExists()
        onNodeWithTag(GIT_DELETE_TAG_LOCAL_TEST_TAG).assertIsOn().performClick()
        onNodeWithTag(GIT_DELETE_TAG_REMOTE_TEST_TAG).assertIsOff()
        onNodeWithTag(GIT_DELETE_TAG_CONFIRM_TEST_TAG).assertIsNotEnabled()
        onNodeWithTag(GIT_DELETE_TAG_LOCAL_TEST_TAG).performClick()
        onNodeWithTag(GIT_DELETE_TAG_REMOTE_TEST_TAG).performClick()
        onNodeWithTag(GIT_DELETE_TAG_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted tag release/v2.0 here and from origin") }
        assertEquals(listOf("delete origin release/v2.0", "delete release/v2.0"), repository.tagWrites.toList())
        waitUntil(timeoutMillis = 5_000) { !exists(tagRow("refs/tags/release/v2.0")) }

        repository.deleteTagResult = VcsWriteResult.Failed("error: tag 'v1.0' not found.", "git tag -d v1.0")
        openDeleteTag("refs/tags/v1.0")
        onNodeWithTag(GIT_DELETE_TAG_REMOTE_TEST_TAG).performClick()
        onNodeWithTag(GIT_DELETE_TAG_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted v1.0 from origin, but not the local tag") }
        assertEquals(listOf("delete origin v1.0", "delete v1.0"), repository.tagWrites.drop(2))
    }

    @Test
    fun `without a remote, a tag's Push is disabled and Delete Tag offers only the local tag`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.tagRemoteResult = VcsRepoResult.Ok(null)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()
        scrollToTag("refs/tags/v1.0")

        onNodeWithTag(tagRow("refs/tags/v1.0")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Push Tag…") }
        onNodeWithText("Push Tag…").performClick()
        assertFalse(exists(GIT_PUSH_TAG_DIALOG_TEST_TAG))
        onNodeWithText("Delete Tag…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_DELETE_TAG_DIALOG_TEST_TAG) }
        assertFalse(exists(GIT_DELETE_TAG_REMOTE_TEST_TAG))
        onNodeWithTag(GIT_DELETE_TAG_CONFIRM_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Deleted tag v1.0") }
        assertEquals(listOf("delete v1.0"), repository.tagWrites.toList())
    }

    @Test
    fun `a tag's New Branch creates the branch at the tag's commit, asking first with changes`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()
        scrollToTag("refs/tags/v1.0")

        onNodeWithTag(tagRow("refs/tags/v1.0")).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("New Branch from v1.0…") }
        onNodeWithText("New Branch from v1.0…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_NEW_BRANCH_NAME_TEST_TAG) }
        onNodeWithText("New Branch from v1.0").assertExists()
        onNodeWithTag(GIT_NEW_BRANCH_NAME_TEST_TAG).performTextReplacement("hotfix")
        onNodeWithTag(GIT_NEW_BRANCH_CREATE_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_SWITCH_KEEP_CHANGES_TEST_TAG) }
        assertTrue(vcs.repository.switchTargets.isEmpty())
        onNodeWithTag(GIT_SWITCH_KEEP_CHANGES_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("Switched to hotfix") }
        assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.New("hotfix", TAGS[1].oid)), vcs.repository.switchTargets)
    }

    @Test
    fun `a branch that diverged from its upstream lists the upstream's own commits in a group that opens on a click, and marks its unpushed commits`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.trackUpstream(ahead = 1, behind = 2)
        repository.logFor = ::upstreamLog
        setContent { themed { dialog(tempDir, vcs) } }
        openDiff()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Clash.kt at worktree") }

        // Closed, the group shows its count and what to do, without loading its commits.
        rowWith(GIT_REPO_UPSTREAM_ONLY_TEST_TAG, "Only on origin/feature").assertExists()
        upstreamOnlyCaption("Pull to combine, or Force push to replace them").assertExists()
        rowWith(GIT_REPO_UPSTREAM_ONLY_TEST_TAG, "2").assertExists()
        assertFalse(hasText(UPSTREAM_ONLY[0].subject))
        assertFalse(repository.logQueries.any { it.include == UPSTREAM_OID })
        // Only the branch's commit that is not on the upstream is marked.
        waitUntil(timeoutMillis = 5_000) { unpushedMarks().fetchSemanticsNodes().isNotEmpty() }
        unpushedMarks().assertCountEquals(1)
        assertTrue(VcsLogQuery(tempDir, HEAD_OID, UPSTREAM_OID, folder = null) in repository.logQueries)

        onNodeWithTag(GIT_REPO_UPSTREAM_ONLY_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(UPSTREAM_ONLY[1].subject) }
        assertEquals(VcsLogQuery(tempDir, UPSTREAM_OID, HEAD_OID, folder = null), repository.logQueries.last())
        // The pointer rests on the header, and its tooltip would cover the row below until the pointer leaves.
        onNodeWithTag(GIT_REPO_DIFF_COLUMN_TEST_TAG).performMouseInput { moveTo(center) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Pull to combine, or Force push to replace them").fetchSemanticsNodes().size == 1 }
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, UPSTREAM_ONLY[0].subject).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in 7777") }

        // Closed again, the group's commits go, and Files and Diff show the branch's commit.
        onNodeWithTag(GIT_REPO_UPSTREAM_ONLY_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { !hasText(UPSTREAM_ONLY[0].subject) }
        waitUntil(timeoutMillis = 5_000) { hasText("src/Main.kt in ffff") }
    }

    @Test
    fun `an unpushed commit's row has a green bar on its left edge and a green tint, and a pushed commit's row has neither`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        vcs.repository.trackUpstream(ahead = 1, behind = 0)
        vcs.repository.logFor = { query -> if (query.exclude == UPSTREAM_OID) listOf(MERGE_COMMIT) else null }
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { unpushedMarks().fetchSemanticsNodes().isNotEmpty() && hasText(OLDER_COMMIT.subject) }
        waitForIdle()

        val green = AppColors.CategoricalHue.GREEN.colors(isDark = false)
        val surface = lightColorScheme().surface
        val unpushed = commitRowPixels(MERGE_COMMIT.subject)
        val pushed = commitRowPixels(OLDER_COMMIT.subject)
        assertSameColor(green.fill, unpushed.edge)
        assertSameColor(green.softContainer.compositeOver(surface), unpushed.background)
        assertSameColor(surface, pushed.edge)
        assertSameColor(surface, pushed.background)
    }

    @Test
    fun `a branch only behind its upstream says to pull, marks no commit, and shows the group above its commits`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.trackUpstream(ahead = 0, behind = 2)
        repository.logFor = { query -> if (query.include == UPSTREAM_OID) UPSTREAM_ONLY else null }
        setContent { themed { dialog(tempDir, vcs) } }

        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_UPSTREAM_ONLY_TEST_TAG) && hasText(OLDER_COMMIT.subject) }
        upstreamOnlyCaption("Pull to bring them into feature").assertExists()
        unpushedMarks().assertCountEquals(0)
        assertFalse(repository.logQueries.any { it.exclude == UPSTREAM_OID })

        onNodeWithTag(GIT_REPO_UPSTREAM_ONLY_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(UPSTREAM_ONLY[0].subject) }
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, OLDER_COMMIT.subject).assertExists()
    }

    @Test
    fun `the upstream of a diverged branch says so, Show shows the branch with the upstream's commits apart, and Push opens the Push dialog`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.trackUpstream(ahead = 1, behind = 2)
        repository.logFor = ::upstreamLog
        repository.branchList = BRANCHES + fakeBranch("origin/feature", "refs/remotes/origin/feature", isRemote = true)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        onNodeWithTag(branchRow("refs/remotes/origin/feature")).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_UPSTREAM_NOTE_TEST_TAG) }
        onNodeWithText("origin/feature and feature have diverged: ↑1 only on feature, ↓2 only here.").assertExists()

        onNodeWithTag(GIT_REPO_UPSTREAM_NOTE_PUSH_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_PUSH_DIALOG_TEST_TAG) }
        onNodeWithTag(GIT_PUSH_FORCE_TEST_TAG).assertIsOff()
        onNodeWithText("Cancel").performClick()
        waitUntil(timeoutMillis = 5_000) { !exists(GIT_PUSH_DIALOG_TEST_TAG) }

        onNodeWithTag(GIT_REPO_UPSTREAM_NOTE_SHOW_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(UPSTREAM_ONLY[0].subject) }
        assertFalse(exists(GIT_REPO_UPSTREAM_NOTE_TEST_TAG))
        assertEquals(VcsLogQuery(tempDir, UPSTREAM_OID, HEAD_OID, folder = null), repository.logQueries.last())
        textIn(GIT_REPO_HISTORY_COLUMN_TEST_TAG, MERGE_COMMIT.subject).assertExists()
    }

    @Test
    fun `the upstream of a branch only behind it has no note`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeRepoVcs(tempDir, VcsStatusSnapshot(repos = mapOf(tempDir to VcsRepoInfo(tempDir, "feature", headOid = HEAD_OID))))
        val repository = vcs.repository
        repository.trackUpstream(ahead = 0, behind = 2)
        repository.branchList = BRANCHES + fakeBranch("origin/feature", "refs/remotes/origin/feature", isRemote = true)
        setContent { themed { dialog(tempDir, vcs) } }
        waitUntil(timeoutMillis = 5_000) { isUncommitted("6") }
        openBranches()

        onNodeWithTag(branchRow("refs/remotes/origin/feature")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("origin/feature").filter(hasAnyAncestor(hasTestTag(GIT_REPO_HISTORY_COLUMN_TEST_TAG))).fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 5_000) { hasText(MERGE_COMMIT.subject) }
        assertFalse(exists(GIT_REPO_UPSTREAM_NOTE_TEST_TAG))
    }

    /** The "Only on" group's caption, whether it fits or is cut with a tooltip. */
    private fun ComposeUiTest.upstreamOnlyCaption(text: String) = onAllNodesWithText(text, useUnmergedTree = true).filterToOne(hasAnyAncestor(hasTestTag(GIT_REPO_UPSTREAM_ONLY_TEST_TAG)))

    private fun ComposeUiTest.unpushedMarks() = onAllNodes(hasTestTag(GIT_COMMIT_UNPUSHED_TEST_TAG), useUnmergedTree = true)

    private class RowPixels(val edge: Color, val background: Color)

    /** The color at the left edge of the History row with [subject], and in its top padding, past the text's start. */
    private fun ComposeUiTest.commitRowPixels(subject: String): RowPixels {
        val pixels = onAllNodes(hasClickAction() and hasText(subject, substring = true))
            .filterToOne(hasAnyAncestor(hasTestTag(GIT_REPO_COMMITS_LIST_TEST_TAG)))
            .captureToImage()
            .toPixelMap()
        return RowPixels(edge = pixels[1, pixels.height / 2], background = pixels[pixels.width / 2, 1])
    }

    private fun assertSameColor(expected: Color, actual: Color) {
        fun delta(a: Float, b: Float) = abs(a - b) * 255
        val isClose = delta(expected.red, actual.red) <= 2 && delta(expected.green, actual.green) <= 2 && delta(expected.blue, actual.blue) <= 2
        assertTrue(isClose, "expected $expected but was $actual")
    }

    /** The upstream's own commits, and of the branch's, only [MERGE_COMMIT] is not on the upstream. */
    private fun upstreamLog(query: VcsLogQuery): List<VcsCommit>? = when {
        query.include == UPSTREAM_OID -> UPSTREAM_ONLY
        query.exclude == UPSTREAM_OID -> listOf(MERGE_COMMIT)
        else -> null
    }

    /** Makes `feature` track `origin/feature`, [ahead] of it and [behind] it as of the last fetch. */
    private fun FakeRepository.trackUpstream(ahead: Int, behind: Int) {
        upstream = VcsRef("origin/feature", "refs/remotes/origin/feature", UPSTREAM_OID)
        aheadOfUpstream = ahead
        behindUpstream = behind
    }

    private fun pullMode(mode: VcsPullMode) = "$GIT_PULL_MODE_TEST_TAG-${mode.name}"

    /** Opens the Stash dialog from its button and waits for the stash list. */
    private fun ComposeUiTest.openStashDialog() {
        onNodeWithText("Stash…").performClick()
        waitUntil(timeoutMillis = 5_000) { hasText(STASHES[0].message) }
    }

    /** Slides the branches open when they are collapsed, and waits until they have stopped moving. */
    private fun ComposeUiTest.openBranches() {
        if (exists(GIT_REPO_BRANCHES_STRIP_TEST_TAG)) onNodeWithTag(GIT_REPO_BRANCHES_STRIP_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_DIFF_STRIP_TEST_TAG) && exists(branchRow("refs/heads/feature")) }
    }

    /** Opens the Branches column and selects `main`, so History lists its commits, which the checked-out branch can cherry-pick. */
    private fun ComposeUiTest.openMainCommits() {
        openBranches()
        onNodeWithTag(branchRow("refs/heads/main")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("main").filter(hasAnyAncestor(hasTestTag(GIT_REPO_HISTORY_COLUMN_TEST_TAG))).fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 5_000) { hasText(OLDER_COMMIT.subject) }
    }

    /** Opens the Cherry-pick dialog from the right-click menu of [commit]'s row in History. */
    private fun ComposeUiTest.openCherryPick(commit: VcsCommit) {
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, commit.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Cherry-pick onto feature…") }
        onNodeWithText("Cherry-pick onto feature…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_CHERRY_PICK_DIALOG_TEST_TAG) }
    }

    /** Opens the Revert dialog from the right-click menu of [commit]'s row in the checked-out branch's History. */
    private fun ComposeUiTest.openRevert(commit: VcsCommit) {
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, commit.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Revert Commit…") }
        onNodeWithText("Revert Commit…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REVERT_DIALOG_TEST_TAG) }
    }

    /** Opens the Reset dialog from the right-click menu of [commit]'s row in the checked-out branch's History. */
    private fun ComposeUiTest.openReset(commit: VcsCommit) {
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, commit.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Reset feature to Here…") }
        onNodeWithText("Reset feature to Here…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_RESET_DIALOG_TEST_TAG) }
    }

    private fun resetMode(mode: VcsResetMode) = "$GIT_RESET_MODE_TEST_TAG-${mode.name}"

    /** Opens the Create Tag dialog from the right-click menu of [commit]'s row in History. */
    private fun ComposeUiTest.openCreateTag(commit: VcsCommit) {
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, commit.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Create Tag…") }
        onNodeWithText("Create Tag…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_CREATE_TAG_DIALOG_TEST_TAG) }
    }

    /** Picks Checkout Commit from the right-click menu of [commit]'s row in History. */
    private fun ComposeUiTest.pickCheckout(commit: VcsCommit) {
        textIn(GIT_REPO_COMMITS_LIST_TEST_TAG, commit.subject).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Checkout Commit") }
        onNodeWithText("Checkout Commit").performClick()
    }

    /** Slides the diff open once the columns show, when it is collapsed, and waits until it has stopped moving. */
    private fun ComposeUiTest.openDiff() {
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_DIFF_STRIP_TEST_TAG) || exists(GIT_REPO_BRANCHES_STRIP_TEST_TAG) }
        if (exists(GIT_REPO_DIFF_STRIP_TEST_TAG)) onNodeWithTag(GIT_REPO_DIFF_STRIP_TEST_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_REPO_BRANCHES_STRIP_TEST_TAG) }
    }

    /** Selects the branch [fullName] in the sidebar and clicks its Switch icon. */
    private fun ComposeUiTest.pickSwitchBranch(fullName: String) {
        openBranches()
        waitUntil(timeoutMillis = 5_000) { exists(branchRow(fullName)) }
        onNodeWithTag(branchRow(fullName)).performClick()
        waitUntil(timeoutMillis = 5_000) { exists(branchSwitch(fullName)) }
        onNodeWithTag(branchSwitch(fullName)).performClick()
    }

    /** Opens the Delete Branch dialog from the menu of the branch [fullName]'s row. */
    private fun ComposeUiTest.openDeleteBranch(fullName: String) {
        waitUntil(timeoutMillis = 5_000) { exists(branchRow(fullName)) }
        onNodeWithTag(branchRow(fullName)).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Delete Branch…") }
        onNodeWithText("Delete Branch…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_DELETE_BRANCH_DIALOG_TEST_TAG) }
    }

    /** Opens the Rename Branch dialog from the menu of the branch [fullName]'s row. */
    private fun ComposeUiTest.openRenameBranch(fullName: String) {
        waitUntil(timeoutMillis = 5_000) { exists(branchRow(fullName)) }
        onNodeWithTag(branchRow(fullName)).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Rename Branch…") }
        onNodeWithText("Rename Branch…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_RENAME_BRANCH_DIALOG_TEST_TAG) }
    }

    /** Scrolls the Branches column to the tag [fullName]'s row. */
    private fun ComposeUiTest.scrollToTag(fullName: String) {
        onNodeWithTag(GIT_REPO_BRANCHES_LIST_TEST_TAG).performScrollToNode(hasTestTag(tagRow(fullName)))
        waitUntil(timeoutMillis = 5_000) { exists(tagRow(fullName)) }
    }

    /** Opens the Delete Tag dialog from the menu of the tag [fullName]'s row. */
    private fun ComposeUiTest.openDeleteTag(fullName: String) {
        scrollToTag(fullName)
        onNodeWithTag(tagRow(fullName)).performMouseInput { rightClick() }
        waitUntil(timeoutMillis = 5_000) { hasText("Delete Tag…") }
        onNodeWithText("Delete Tag…").performClick()
        waitUntil(timeoutMillis = 5_000) { exists(GIT_DELETE_TAG_DIALOG_TEST_TAG) }
    }

    /** The local branch `topic`, which tracks `origin/topic`, and `origin/topic`. */
    private fun topicAndUpstream() = listOf(
        fakeBranch("topic", "refs/heads/topic", isRemote = false).copy(upstream = "origin/topic"),
        fakeBranch("origin/topic", "refs/remotes/origin/topic", isRemote = true),
    )

    private fun branchRow(fullName: String) = "$GIT_REPO_BRANCH_ROW_TEST_TAG-$fullName"

    private fun tagRow(fullName: String) = "$GIT_REPO_TAG_ROW_TEST_TAG-$fullName"

    private fun tagMenu(fullName: String) = "$GIT_REPO_TAG_MENU_TEST_TAG-$fullName"

    private fun branchSwitch(fullName: String) = "$GIT_REPO_BRANCH_SWITCH_TEST_TAG-$fullName"

    private fun branchMenu(fullName: String) = "$GIT_REPO_BRANCH_MENU_TEST_TAG-$fullName"

    private fun markResolved(path: String) = "$GIT_MARK_RESOLVED_TEST_TAG-$path"

    private fun operationStep(step: VcsOperationStep) = "$GIT_OPERATION_STEP_TEST_TAG-${step.name}"

    private fun operationConfirm(step: VcsOperationStep) = "$GIT_OPERATION_CONFIRM_TEST_TAG-${step.name}"

    private fun stashRow(index: Int) = "$GIT_REPO_STASH_ROW_TEST_TAG-$index"

    /** Whether the pinned Uncommitted changes row counts [count] paths. */
    private fun ComposeUiTest.isUncommitted(count: String) = onAllNodes(hasTestTag(GIT_REPO_UNCOMMITTED_ROW_TEST_TAG) and hasTextMatcher(count)).fetchSemanticsNodes().isNotEmpty()

    /** The clickable row tagged [tag], which merges [text] into itself. */
    private fun ComposeUiTest.rowWith(tag: String, text: String) = onNode(hasTestTag(tag) and hasTextMatcher(text))

    /** The diffs loaded for the changes since the base, leaving out those of the uncommitted changes, which load too. */
    private fun FakeRepository.comparePatches() = rangePatchRequests.filter { it.first == VcsDiffSide.Commit(BASE_OID) }

    /** The file lists loaded for the changes since the base, leaving out the line counts of the uncommitted changes. */
    private fun FakeRepository.compareFileRequests() = rangeFileRequests.filter { it.first == VcsDiffSide.Commit(BASE_OID) }

    private fun ComposeUiTest.hasText(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.exists(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** The Commit dialog's own close button, which it hides while git runs. */
    private fun ComposeUiTest.dialogCloseButton() = onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(GIT_COMMIT_DIALOG_TEST_TAG)))

    private fun commitFile(path: String) = "$GIT_COMMIT_FILE_TEST_TAG-$path"

    /** The path's text in its Commit dialog row, which the row's checkbox semantics merge away. */
    private fun ComposeUiTest.commitFilePath(path: String) = onAllNodesWithText(path, useUnmergedTree = true).filterToOne(hasAnyAncestor(hasTestTag(commitFile(path))))

    /** The one node showing [text] outside the Branches column, such as in a picker above it. */
    private fun ComposeUiTest.textOutsideBranches(text: String) = onAllNodesWithText(text).filterToOne(!hasAnyAncestor(hasTestTag(GIT_REPO_BRANCHES_COLUMN_TEST_TAG)))

    /** The one node showing [text] inside the node tagged [tag]. */
    private fun ComposeUiTest.textIn(tag: String, text: String) = onAllNodesWithText(text).filterToOne(hasAnyAncestor(hasTestTag(tag)))

    /** Drags the divider tagged [tag] in five steps of [stepX] pixels and returns how far it moved. */
    private fun ComposeUiTest.dragDivider(tag: String, stepX: Float): Dp {
        val before = onNodeWithTag(tag).getBoundsInRoot().left
        onNodeWithTag(tag).performMouseInput {
            moveTo(center)
            press()
            repeat(5) { moveBy(Offset(stepX, 0f)) }
            release()
        }
        waitForIdle()
        return onNodeWithTag(tag).getBoundsInRoot().left - before
    }

    /** Asserts that the node tagged [tag] runs from [left] to [right], to within half a pixel. */
    private fun ComposeUiTest.assertSpan(left: Dp, right: Dp, tag: String) {
        val bounds = onNodeWithTag(tag).getBoundsInRoot()
        assertEquals(left.value, bounds.left.value, 0.5f, "$tag's left edge")
        assertEquals(right.value, bounds.right.value, 0.5f, "$tag's right edge")
    }

    /** The Changes row for [path] at [index]: a file with staged and unstaged changes has a row in each group. */
    private fun ComposeUiTest.changeRow(path: String, index: Int) = onAllNodesWithText(path).filter(hasAnyAncestor(hasTestTag(GIT_REPO_CHANGES_LIST_TEST_TAG)))[index]

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings(), content)
    }

    private class RecordingClipboard : ClipboardManager {
        private var copied: AnnotatedString? = null

        override fun setText(annotatedString: AnnotatedString) {
            copied = annotatedString
        }

        override fun getText(): AnnotatedString? = copied
    }

    @Composable
    private fun dialog(
        repoRoot: Path,
        vcs: WorkspaceVcsStatusProvider,
        view: AgentGitRepoView? = null,
        folder: Path? = null,
        action: AgentGitRepoAction? = null,
        isAgentRunning: Boolean = false,
        onOpenCommitInTerminal: (Path, VcsCommit) -> Unit = { _, _ -> },
        onRunInTerminal: (Path, String, String) -> Unit = { _, _, _ -> },
        onOpenFile: (Path, Int?) -> Unit = { _, _ -> },
        onAddToAgent: (AgentAttachment) -> Boolean = { true },
        onDismiss: () -> Unit = {},
        onWorkingTreeChanged: (Path) -> Unit = {},
        workspaceRoot: Path = repoRoot,
        repoRoots: List<Path> = emptyList(),
        onSelectRepo: (AgentGitRepoDialogRequest) -> Unit = {},
    ) {
        agentGitRepoDialog(
            request = AgentGitRepoDialogRequest(repoRoot, folder = folder, view = view, action = action),
            workspaceRoot = workspaceRoot,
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
            repoRoots = repoRoots,
            onSelectRepo = onSelectRepo,
        )
    }
}

private const val PARTLY_STAGED = "Partly staged; the working-tree version is committed"
private val NEW_HEAD = "9".repeat(40)

/** The tip of `main`, which [BRANCHES] lists. */
private val BRANCH_OID = "d".repeat(40)

/** The tip of `origin/feature`, which `feature` tracks. */
private val UPSTREAM_OID = "8".repeat(40)

/** The commits on `origin/feature` that `feature` does not have, as after a squash: newest first. */
private val UPSTREAM_ONLY = listOf(
    fakeCommit("7".repeat(40), listOf("3".repeat(40)), "Fix the review comments"),
    fakeCommit("3".repeat(40), listOf(BASE_OID), "Start the feature"),
)

/** No open documents, so a write has nothing to save or check. */
private object NoDocuments : GitWriteDocuments {
    override suspend fun saveDirty(root: Path): List<Path> = emptyList()

    override suspend fun checkForExternalChanges(root: Path) = Unit

    override fun hasUnsaved(root: Path): Boolean = false
}
