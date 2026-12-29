/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import io.askimo.core.vcs.VcsRepoResult
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.model.FakeRepository
import io.askimo.ui.agent.git.model.TAGS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@AskimoTestHome
class AgentGitRepoStateTest {

    @Test
    fun `a selected tag follows refreshed data and returns to HEAD when removed`() {
        val browser = GitRepoBrowserState(view = null, hasFolder = false)
        browser.selection = GitRepoBranchSelection.Tag(TAGS[0])

        val updated = TAGS[0].copy(oid = "9".repeat(40))
        browser.settle(branches = null, tags = VcsRepoResult.Ok(listOf(updated)), stashes = null)
        assertEquals(GitRepoBranchSelection.Tag(updated), browser.selection)

        browser.settle(branches = null, tags = VcsRepoResult.Ok(emptyList()), stashes = null)
        assertEquals(GitRepoBranchSelection.Head, browser.selection)
    }

    @Test
    fun `a write's reload waits for the summary load that a later refresh started`(@TempDir tempDir: Path) = runBlocking {
        val repository = FakeRepository(tempDir)
        val gate = CompletableDeferred<Unit>()
        repository.summaryGate = gate

        coroutineScope {
            val state = AgentGitRepoState(repository, tempDir, scope = this)
            val written = state.refresh()
            yield()
            // HEAD moved meanwhile, as after a switch: this load cancels the first one, which never ends.
            val moved = state.refresh()
            yield()
            assertFalse(written.isCompleted)
            gate.complete(Unit)
            written.join()
            assertTrue(state.summary is VcsRepoResult.Ok)
            assertEquals(1, state.summaryVersion)
            moved.join()
        }
    }

    @Test
    fun `a refresh while the branch, tag and stash lists load loads them again, so they do not stay loading`(@TempDir tempDir: Path) = runBlocking {
        val repository = FakeRepository(tempDir)
        val gate = CompletableDeferred<Unit>()
        repository.listGate = gate

        coroutineScope {
            val state = AgentGitRepoState(repository, tempDir, scope = this)
            // A commit's reload drops the lists, and the Branches column asks for them again.
            state.refresh()
            state.loadBranches()
            state.loadTags()
            state.loadStashList()
            yield()
            // HEAD moved meanwhile: this refresh cancels those loads while the lists are still null.
            state.refresh().join()
            gate.complete(Unit)
            withTimeout(5_000) {
                while (state.branches == null || state.tags == null || state.stashes == null) delay(10)
            }
            assertTrue(state.branches is VcsRepoResult.Ok)
            assertTrue(state.tags is VcsRepoResult.Ok)
            assertTrue(state.stashes is VcsRepoResult.Ok)
            assertEquals(2, repository.branchLoads.get())
            assertEquals(2, repository.tagLoads.get())
            assertEquals(2, repository.stashLoads.get())
        }
    }

    @Test
    fun `a refresh after the lists loaded loads them again without a view asking, so they do not stay loading`(@TempDir tempDir: Path) = runBlocking {
        val repository = FakeRepository(tempDir)

        coroutineScope {
            val state = AgentGitRepoState(repository, tempDir, scope = this)
            state.loadBranches()
            state.loadTags()
            state.loadStashList()
            awaitLists(state)
            // A pull: the write's reload, then the one after HEAD moved. A view keyed on the lists would see null both
            // times and ask only once, so the state reloads them itself.
            state.refresh().join()
            awaitLists(state)
            state.refresh().join()
            awaitLists(state)
            assertTrue(state.branches is VcsRepoResult.Ok)
            assertTrue(state.tags is VcsRepoResult.Ok)
            assertTrue(state.stashes is VcsRepoResult.Ok)
            assertEquals(3, repository.branchLoads.get())
            assertEquals(3, repository.tagLoads.get())
            assertEquals(3, repository.stashLoads.get())
        }
    }

    @Test
    fun `a refresh does not load lists that nothing asked for`(@TempDir tempDir: Path) = runBlocking {
        val repository = FakeRepository(tempDir)

        coroutineScope {
            val state = AgentGitRepoState(repository, tempDir, scope = this)
            state.refresh().join()
            assertEquals(null, state.branches)
            assertEquals(null, state.tags)
            assertEquals(null, state.stashes)
            assertEquals(0, repository.branchLoads.get())
            assertEquals(0, repository.tagLoads.get())
            assertEquals(0, repository.stashLoads.get())
        }
    }

    private suspend fun awaitLists(state: AgentGitRepoState) = withTimeout(5_000) {
        while (state.branches == null || state.tags == null || state.stashes == null) delay(10)
    }
}
