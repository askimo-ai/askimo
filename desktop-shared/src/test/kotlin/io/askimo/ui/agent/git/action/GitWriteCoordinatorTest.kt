/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.model.FakeRepoVcs
import io.askimo.ui.agent.git.model.STASHES
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@AskimoTestHome
class GitWriteCoordinatorTest {

    @Test
    fun `write actions run one at a time, and one that saves first does not run git when a file cannot be saved`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val documents = FakeDocuments(unsaved = listOf(tempDir.resolve("src/Main.kt")))
        val reloads = AtomicInteger()
        val writes = AtomicInteger()
        val write: suspend () -> VcsWriteResult = {
            writes.incrementAndGet()
            VcsWriteResult.Done()
        }

        coroutineScope {
            val reload = {
                reloads.incrementAndGet()
                Job().apply { complete() }
            }
            val coordinator = GitWriteCoordinator(vcs, tempDir, scope = this, reload = reload, documents = documents)
            coordinator.start(GitWriteAction.FETCH, saveFirst = true) { write() }?.join()
            assertEquals(GitWriteFailure.Unsaved(listOf("src/Main.kt")), coordinator.failure)
            assertEquals(0, writes.get())
            assertEquals(0, reloads.get())

            documents.unsaved = emptyList()
            val gate = CompletableDeferred<Unit>()
            val first = coordinator.start(GitWriteAction.FETCH, saveFirst = true) {
                gate.await()
                write()
            }
            assertNull(coordinator.failure)
            assertEquals(GitWriteBlock.BUSY, coordinator.blockFor(isAgentRunning = false))
            assertNull(coordinator.start(GitWriteAction.FETCH, saveFirst = false) { write() })

            gate.complete(Unit)
            first?.join()
            assertEquals(1, writes.get())
            assertEquals(1, reloads.get())
            assertEquals(GitWriteSuccess(GitWriteAction.FETCH, message = null), coordinator.done)
            assertEquals(listOf(tempDir, tempDir), documents.saved)
            assertEquals(listOf(tempDir), documents.checked)
            assertNull(coordinator.blockFor(isAgentRunning = false))
        }
    }

    @Test
    fun `Switch Branch asks first unless the tree is clean, a failed stash stops it, and nothing to stash does not`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()

        coroutineScope {
            val reload = { Job().apply { complete() } }
            val coordinator = GitWriteCoordinator(vcs, tempDir, scope = this, reload = reload, documents = documents, onWorkingTreeChanged = { changed.add(it) })
            assertFalse(coordinator.needsSwitchConfirmation(VcsRepoResult.Ok(0)))
            assertTrue(coordinator.needsSwitchConfirmation(VcsRepoResult.Ok(2)))
            assertTrue(coordinator.needsSwitchConfirmation(null))
            assertTrue(coordinator.needsSwitchConfirmation(VcsRepoResult.Failed("timed out")))
            documents.hasEdits = true
            assertTrue(coordinator.needsSwitchConfirmation(VcsRepoResult.Ok(0)))

            repository.stashResult = VcsWriteResult.Failed("fatal: cannot stash", "git stash push --include-untracked")
            coordinator.switchBranch(VcsSwitchTarget.Local("main"), stashFirst = true)?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.SWITCH, "fatal: cannot stash", "git stash push --include-untracked"), coordinator.failure)
            assertTrue(repository.switchTargets.isEmpty())

            repository.stashResult = VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH)
            coordinator.switchBranch(VcsSwitchTarget.Local("main"), stashFirst = true)?.join()
            assertNull(coordinator.failure)
            assertEquals(GitWriteSuccess(GitWriteAction.SWITCH, message = null), coordinator.done)
            assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Local("main")), repository.switchTargets)
            assertEquals(2, repository.stashCommands.size)
            // The steps after git run after a failure too: a stash may have changed the files before it failed.
            assertEquals(listOf(tempDir, tempDir), changed)
        }
    }

    @Test
    fun `stash commands save the open files first, except Drop, which changes no file`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()

        coroutineScope {
            val reload = { Job().apply { complete() } }
            val coordinator = GitWriteCoordinator(vcs, tempDir, scope = this, reload = reload, documents = documents, onWorkingTreeChanged = { changed.add(it) })
            coordinator.stash(VcsStashCommand.Drop(STASHES[0]))?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.DROP_STASH, message = null), coordinator.done)
            assertTrue(documents.saved.isEmpty())
            assertTrue(changed.isEmpty())

            coordinator.stash(VcsStashCommand.Pop(STASHES[0]))?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.POP_STASH, message = null), coordinator.done)
            assertEquals(listOf(tempDir), documents.saved)
            assertEquals(listOf(tempDir), changed)
        }
    }

    @Test
    fun `a commit saves the open files first and changes no file, and Cancel stops it while git or the save runs`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()
        val reloads = AtomicInteger()

        coroutineScope {
            val reload = {
                reloads.incrementAndGet()
                Job().apply { complete() }
            }
            val coordinator = GitWriteCoordinator(vcs, tempDir, scope = this, reload = reload, documents = documents, onWorkingTreeChanged = { changed.add(it) })
            coordinator.isCommitDialogOpen = true
            coordinator.commit("Add the parser", paths = listOf("src/Main.kt"), addFirst = emptyList())?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.COMMIT, message = "[feature 1234567] Add the parser"), coordinator.done)
            assertFalse(coordinator.isCommitDialogOpen)
            assertEquals(listOf(tempDir), documents.saved)
            assertTrue(changed.isEmpty())

            // Canceled while git runs: the repository is still refreshed, and the added files stay staged.
            vcs.repository.commitGate = CompletableDeferred()
            val commit = coordinator.commit("Add the notes", paths = listOf("notes.txt"), addFirst = listOf("notes.txt"))
            withTimeout(5_000) { while (vcs.repository.commitRequests.size < 2) yield() }
            coordinator.cancel()
            commit?.join()
            assertEquals(GitWriteFailure.Cancelled(hasAddedFiles = true), coordinator.failure)
            assertEquals(2, reloads.get())
            assertEquals(listOf(tempDir, tempDir), documents.checked)

            // Canceled while the open files are saved: git does not run.
            val save = CompletableDeferred<Unit>()
            documents.saveGate = save
            val saving = coordinator.commit("Add the notes", paths = listOf("notes.txt"), addFirst = listOf("notes.txt"))
            withTimeout(5_000) { while (documents.saved.size < 3) yield() }
            coordinator.cancel()
            save.complete(Unit)
            saving?.join()
            assertEquals(GitWriteFailure.Cancelled(hasAddedFiles = false), coordinator.failure)
            assertEquals(2, vcs.repository.commitRequests.size)
            assertNull(coordinator.running)
            assertTrue(changed.isEmpty())
        }
    }
}

/** Open documents of which [unsaved] cannot be saved; it records the roots it saved and checked. */
private class FakeDocuments(@Volatile var unsaved: List<Path>) : GitWriteDocuments {
    val saved = CopyOnWriteArrayList<Path>()
    val checked = CopyOnWriteArrayList<Path>()

    /** Whether a document has edits that are not saved yet. */
    @Volatile var hasEdits = false

    /** Holds each save until it completes, while set. */
    @Volatile var saveGate: CompletableDeferred<Unit>? = null

    override suspend fun saveDirty(root: Path): List<Path> {
        saved.add(root)
        saveGate?.await()
        return unsaved
    }

    override suspend fun checkForExternalChanges(root: Path) {
        checked.add(root)
    }

    override fun hasUnsaved(root: Path): Boolean = hasEdits
}
