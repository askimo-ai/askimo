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
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.askimo.core.config.GitDiffConfig
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.core.vcs.VcsBaseline
import io.askimo.core.vcs.VcsBlame
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsHistoryCursor
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsHistoryEvent
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.core.vcs.diff.LineDiff
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.git.model.GitCommitRef
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.state.AgentGitChangesSnapshot
import io.askimo.ui.agent.git.state.AgentGitDialogRequest
import io.askimo.ui.agent.git.state.AgentGitDialogView
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.SpacingValues
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentGitDialogTest {

    @Test
    fun `double-clicking a new-side line opens that line`(@TempDir tempDir: Path) = runComposeUiTest {
        val opened = mutableListOf<Int>()
        var dismissed = 0
        val request = request(tempDir, "Main.kt")
        setContent {
            themed {
                agentGitDialog(
                    request = request,
                    vcs = NoOpWorkspaceVcsStatusProvider,
                    headOid = null,
                    canAddToAgent = true,
                    onAddToAgent = { true },
                    onRequestRevert = {},
                    onOpenLine = { opened += it },
                    onOpenCommitInTerminal = { _, _ -> },
                    onOpenHistoryInTerminal = null,
                    onDismiss = { dismissed++ },
                )
            }
        }

        onNodeWithText("val y = 2").performMouseInput { doubleClick() }
        assertEquals(emptyList<Int>(), opened, "a removed line has no line in the current file")

        onNodeWithText("val y = 3").performMouseInput { doubleClick() }
        assertEquals(listOf(2), opened)

        onNodeWithTag(AppComponents.DIALOG_CLOSE_TEST_TAG).performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `dialog size follows small windows and stops at the caps on large ones`() {
        assertSize(DpSize(736.dp, 540.dp), AppComponents.fixedDialogSize(DpSize(800.dp, 600.dp)))
        assertSize(DpSize(720.dp, 450.dp), AppComponents.fixedDialogSize(DpSize(760.dp, 500.dp)))
        assertSize(DpSize(600.dp, 360.dp), AppComponents.fixedDialogSize(DpSize(600.dp, 400.dp)))
        assertSize(DpSize(1_280.dp, 860.dp), AppComponents.fixedDialogSize(DpSize(2_560.dp, 1_440.dp)))
    }

    private fun assertSize(expected: DpSize, actual: DpSize) {
        assertEquals(expected.width.value, actual.width.value, 0.01f)
        assertEquals(expected.height.value, actual.height.value, 0.01f)
    }

    @Test
    fun `history streams batches, stops, loads more and shows the selected commit's diff`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeHistoryVcs()
        val request = request(tempDir, "Main.kt").copy(view = AgentGitDialogView.History(), repoRoot = tempDir)
        setContent { themed { historyDialog(request, vcs) } }

        waitUntil { vcs.streams.size == 1 }
        assertNull(vcs.streams[0].from)
        onNodeWithText("Loading history...").assertExists()

        vcs.streams[0].send(VcsHistoryEvent.Commits(listOf(commit(1), commit(2)), cursor(tempDir, 2)))
        waitUntil { onAllNodesWithText("Searching older history... (2 found)").fetchSemanticsNodes().isNotEmpty() }
        onNode(listRow("subject 1")).assertExists()
        onNode(listRow("Author 2 · " + historyDateTimeFormat.format(Instant.ofEpochSecond(commit(2).authorTime)))).assertExists()
        onNodeWithText("new line in c1").assertExists()

        vcs.streams[0].send(VcsHistoryEvent.Commits(listOf(commit(3)), cursor(tempDir, 3)))
        waitUntil { onAllNodesWithText("Searching older history... (3 found)").fetchSemanticsNodes().isNotEmpty() }

        onNodeWithText("Stop").performClick()
        waitUntil { vcs.streams[0].cancelled }
        onNodeWithText("Showing the latest 3 commits.").assertExists()

        onNodeWithText("Load more").performClick()
        waitUntil { vcs.streams.size == 2 }
        assertEquals(cursor(tempDir, 3), vcs.streams[1].from)
        vcs.streams[1].send(VcsHistoryEvent.Commits(listOf(commit(4)), null))
        vcs.streams[1].send(VcsHistoryEvent.End(VcsHistoryEnd.COMPLETE, null))
        waitUntil { onAllNodes(listRow("subject 4")).fetchSemanticsNodes().isNotEmpty() }
        onNode(listRow("subject 1")).assertExists()
        onNodeWithText("Load more").assertDoesNotExist()

        onNode(listRow("subject 4")).performClick()
        waitUntil { onAllNodesWithText("new line in c4").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(commit(4).parentIds.first()), vcs.patchRequests.filter { it.first == commit(4).id }.map { it.second })
    }

    @Test
    fun `switching views keeps the running history stream and closing the dialog cancels it`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeHistoryVcs()
        val request = request(tempDir, "Main.kt").copy(view = AgentGitDialogView.History(), repoRoot = tempDir)
        var open by mutableStateOf(true)
        setContent { themed { if (open) historyDialog(request, vcs) } }

        waitUntil { vcs.streams.size == 1 }
        vcs.streams[0].send(VcsHistoryEvent.Commits(listOf(commit(1)), cursor(tempDir, 1)))
        waitUntil { onAllNodes(listRow("subject 1")).fetchSemanticsNodes().isNotEmpty() }

        onNodeWithText("Changes").performClick()
        onNodeWithText("Changes in Main.kt").assertExists()
        onNodeWithText("History").performClick()
        onNodeWithText("History of Main.kt").assertExists()
        onNode(listRow("subject 1")).assertExists()
        onNodeWithText("Searching older history... (1 found)").assertExists()
        assertEquals(1, vcs.streams.size)
        assertFalse(vcs.streams[0].cancelled)

        open = false
        waitUntil { vcs.streams[0].cancelled }
    }

    @Test
    fun `an idle timeout keeps the commits found so far and Retry continues from the cursor`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeHistoryVcs()
        val request = request(tempDir, "Main.kt").copy(view = AgentGitDialogView.History(), repoRoot = tempDir)
        var head by mutableStateOf("a".repeat(40))
        setContent { themed { historyDialog(request, vcs, head) } }

        waitUntil { vcs.streams.size == 1 }
        vcs.streams[0].send(VcsHistoryEvent.Commits(listOf(commit(1), commit(2)), cursor(tempDir, 2)))
        vcs.streams[0].send(VcsHistoryEvent.End(VcsHistoryEnd.IDLE_TIMEOUT, cursor(tempDir, 2)))
        waitUntil { onAllNodesWithText("Git took too long to respond.").fetchSemanticsNodes().isNotEmpty() }
        onNode(listRow("subject 2")).assertExists()

        onNodeWithText("Retry").performClick()
        waitUntil { vcs.streams.size == 2 }
        assertEquals(cursor(tempDir, 2), vcs.streams[1].from)
        onNode(listRow("subject 1")).assertExists()

        head = "b".repeat(40)
        waitUntil { vcs.streams.size == 3 }
        assertTrue(vcs.streams[1].cancelled)
        assertNull(vcs.streams[2].from, "a new HEAD reloads from the top")
    }

    @Test
    fun `a blame click shows its commit at once and the streaming list does not replace it`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeHistoryVcs()
        val detailsLoaded = CompletableDeferred<Unit>()
        vcs.commitGate = detailsLoaded
        vcs.commitResult = { id -> commit(3).takeIf { it.id == id } }
        val ref = GitCommitRef(tempDir, commit(3).id, "Main.kt", previousCommitId = "e".repeat(40), previousPath = "Old.kt")
        val request = request(tempDir, "Main.kt").copy(view = AgentGitDialogView.History(initialCommit = ref), repoRoot = tempDir)
        setContent { themed { historyDialog(request, vcs) } }

        // The patch loads while the details are still loading, with the blame line's parent and paths.
        waitUntil { vcs.patchRequests.isNotEmpty() && vcs.commitCalls.isNotEmpty() }
        assertEquals(listOf(ref.commitId to ref.previousCommitId), vcs.patchRequests.toList())
        assertEquals(listOf(listOf("Old.kt", "Main.kt")), vcs.patchPaths.toList())
        // The list streams in before the details arrive; its first commit must not replace the opened one.
        waitUntil { vcs.streams.size == 1 }
        vcs.streams[0].send(VcsHistoryEvent.Commits(listOf(commit(1), commit(2), commit(3)), null))
        vcs.streams[0].send(VcsHistoryEvent.End(VcsHistoryEnd.COMPLETE, null))
        waitUntil { onAllNodes(listRow("subject 3")).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        assertEquals(1, vcs.patchRequests.size, "the list's first commit is not auto-selected")

        detailsLoaded.complete(Unit)
        waitUntil { onAllNodesWithText("Renamed from Old.kt").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("new line in c3").assertExists()
    }

    @Test
    fun `a blame-clicked commit whose details fail to load offers Retry`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeHistoryVcs()
        val ref = GitCommitRef(tempDir, commit(3).id, "Main.kt", previousCommitId = commit(3).parentIds.single(), previousPath = "Main.kt")
        val request = request(tempDir, "Main.kt").copy(view = AgentGitDialogView.History(initialCommit = ref), repoRoot = tempDir)
        setContent { themed { historyDialog(request, vcs) } }

        waitUntil { onAllNodesWithText("Git history is unavailable.").fetchSemanticsNodes().isNotEmpty() }
        vcs.commitResult = { commit(3) }
        onNodeWithText("Retry").performClick()

        waitUntil { onAllNodes(hasText("subject 3") and hasAnyAncestor(hasTestTag(GIT_HISTORY_DETAILS_TEST_TAG))).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, vcs.commitCalls.size)
        onNodeWithText("new line in c3").assertExists()
    }

    @Test
    fun `history's list runs from the dialog's left edge to the divider, and the commit keeps a margin on both sides`(@TempDir tempDir: Path) = runComposeUiTest {
        val vcs = FakeHistoryVcs()
        val request = request(tempDir, "Main.kt").copy(view = AgentGitDialogView.History(), repoRoot = tempDir)
        setContent { themed { historyDialog(request, vcs) } }
        waitUntil { vcs.streams.size == 1 }
        vcs.streams[0].send(VcsHistoryEvent.Commits(listOf(commit(1), commit(2)), null))
        vcs.streams[0].send(VcsHistoryEvent.End(VcsHistoryEnd.COMPLETE, null))
        waitUntil { onAllNodesWithText("new line in c1").fetchSemanticsNodes().isNotEmpty() }

        val dialog = onNodeWithTag(GIT_DIALOG_TEST_TAG).getBoundsInRoot()
        val divider = onNodeWithTag(GIT_HISTORY_DIVIDER_TEST_TAG).getBoundsInRoot()
        val list = onNodeWithTag(GIT_HISTORY_LIST_TEST_TAG).getBoundsInRoot()
        val diff = onNodeWithTag(GIT_DIFF_VIEW_TEST_TAG).getBoundsInRoot()
        val margin = SpacingValues().medium
        assertEquals(dialog.left.value, list.left.value, 0.5f, "the list's left edge")
        assertEquals(divider.left.value, list.right.value, 0.5f, "the list's right edge")
        assertEquals((divider.right + margin).value, diff.left.value, 0.5f, "the diff's left edge")
        assertEquals((dialog.right - margin).value, diff.right.value, 0.5f, "the diff's right edge")
    }

    private fun listRow(text: String): SemanticsMatcher = hasText(text, substring = true) and hasAnyAncestor(hasTestTag(GIT_HISTORY_LIST_TEST_TAG))

    @Composable
    private fun historyDialog(request: AgentGitDialogRequest, vcs: WorkspaceVcsStatusProvider, headOid: String = "a".repeat(40)) {
        agentGitDialog(
            request = request,
            vcs = vcs,
            headOid = headOid,
            canAddToAgent = true,
            onAddToAgent = { true },
            onRequestRevert = {},
            onOpenLine = {},
            onOpenCommitInTerminal = { _, _ -> },
            onOpenHistoryInTerminal = null,
            onDismiss = {},
        )
    }

    private fun commit(n: Int) = VcsCommit(
        id = n.toString().padStart(40, 'c'),
        parentIds = listOf(n.toString().padStart(40, 'p')),
        author = "Author $n",
        authorEmail = "a$n@example.com",
        authorTime = 1_700_000_000L - n,
        subject = "subject $n",
        body = "",
        path = "Main.kt",
    )

    private fun cursor(root: Path, skip: Int) = VcsHistoryCursor(root, "a".repeat(40), null, "Main.kt", skip, 0)

    private fun path(root: Path, name: String): String = root.resolve(name).toString()

    private fun request(root: Path, name: String): AgentGitDialogRequest {
        val file = root.resolve(name)
        val baseline = "val x = 1\nval y = 2\nval z = 3\n"
        Files.writeString(file, baseline.replace("val y = 2", "val y = 3"))
        val diff = LineDiff.computeUnified(baseline, Files.readString(file), "a/$name", "b/$name")!!
        return AgentGitDialogRequest(
            path = file.toString(),
            displayPath = name,
            view = AgentGitDialogView.Changes,
            changes = AgentGitChangesSnapshot(diff, baseline, AgentWorkspaceDocumentSessions.get(file.toString())),
            repoRoot = null,
        )
    }

    @Composable
    private fun themed(content: @Composable () -> Unit) {
        askimoTheme(lightColorScheme(), FontSettings(), content)
    }
}

/** History streams the test feeds event by event, and patches that name their commit. */
private class FakeHistoryVcs : WorkspaceVcsStatusProvider {
    class Stream(val from: VcsHistoryCursor?) {
        val events = Channel<VcsHistoryEvent>(Channel.UNLIMITED)

        @Volatile var cancelled = false

        fun send(event: VcsHistoryEvent) {
            events.trySend(event)
            if (event is VcsHistoryEvent.End) events.close()
        }
    }

    val streams = CopyOnWriteArrayList<Stream>()
    val patchRequests = CopyOnWriteArrayList<Pair<String, String?>>()
    val patchPaths = CopyOnWriteArrayList<List<String>>()
    val commitCalls = CopyOnWriteArrayList<String>()

    @Volatile var commitResult: (String) -> VcsCommit? = { null }

    @Volatile var commitGate: CompletableDeferred<Unit>? = null

    override val snapshot: StateFlow<VcsStatusSnapshot> = MutableStateFlow(VcsStatusSnapshot.EMPTY)

    override fun fileHistory(file: Path, from: VcsHistoryCursor?, limit: Int): Flow<VcsHistoryEvent> = flow {
        val stream = Stream(from)
        streams += stream
        try {
            for (event in stream.events) emit(event)
        } catch (e: CancellationException) {
            stream.cancelled = true
            throw e
        }
    }

    override suspend fun commitPatch(
        repoRoot: Path,
        commitId: String,
        parentId: String?,
        paths: List<String>,
        limits: GitDiffConfig,
    ): VcsCommitPatch {
        patchRequests += commitId to parentId
        patchPaths += paths
        val n = commitId.trimStart('c')
        return VcsCommitPatch.Text("diff --git a/Main.kt b/Main.kt\n@@ -1 +1 @@\n-old line\n+new line in c$n\n")
    }

    override suspend fun commit(repoRoot: Path, commitId: String, path: String): VcsCommit? {
        commitCalls += commitId
        commitGate?.await()
        return commitResult(commitId)
    }

    override fun setVisible(files: Collection<Path>, folders: Collection<Path>) = Unit

    override fun setOpenFiles(paths: Collection<Path>, active: Path?) = Unit

    override fun markStale(paths: Collection<Path>) = Unit

    override fun invalidateVisible() = Unit

    override suspend fun baselineContent(file: Path, maxBytes: Int): VcsBaseline = VcsBaseline.Unavailable

    override suspend fun blame(file: Path, contents: String, maxBytes: Int): VcsBlame = VcsBlame.Unavailable

    override fun close() = Unit
}
