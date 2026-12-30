/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import io.askimo.core.vcs.VcsOperationStep
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRebaseProgress
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsResetMode
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.git.model.BASE_OID
import io.askimo.ui.agent.git.model.BRANCHES
import io.askimo.ui.agent.git.model.FakeRepoVcs
import io.askimo.ui.agent.git.model.FakeRepository
import io.askimo.ui.agent.git.model.HEAD_OID
import io.askimo.ui.agent.git.model.OLDER_COMMIT
import io.askimo.ui.agent.git.model.REBASED_HEAD_OID
import io.askimo.ui.agent.git.model.STASHES
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.milliseconds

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
            assertFalse(coordinator.mayHaveChanges(VcsRepoResult.Ok(0)))
            assertTrue(coordinator.mayHaveChanges(VcsRepoResult.Ok(2)))
            assertTrue(coordinator.mayHaveChanges(null))
            assertTrue(coordinator.mayHaveChanges(VcsRepoResult.Failed("timed out")))
            documents.hasEdits = true
            assertTrue(coordinator.mayHaveChanges(VcsRepoResult.Ok(0)))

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

    @Test
    fun `Commit and Fetch show their output as it arrives, and a failure keeps it with why git was stopped`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val stopReason = "Git did not finish within 600 seconds and was stopped."

        coroutineScope {
            val coordinator = GitWriteCoordinator(vcs, tempDir, scope = this, reload = { Job().apply { complete() } }, documents = FakeDocuments(unsaved = emptyList()))
            repository.commitGate = CompletableDeferred()
            repository.commitOutput = listOf(
                VcsOutputLine(""),
                VcsOutputLine("\u001B[32mlint\u001B[0m: ok   "),
                VcsOutputLine("tests:  50% (1/2)", isRedrawn = true),
                VcsOutputLine("tests: 100% (2/2), done."),
            )
            val message = "tests: 100% (2/2), done.\n$stopReason"
            repository.commitResult = VcsWriteResult.Failed(message, "git commit", stopReason)
            val commit = coordinator.commit("Add the parser", paths = listOf("src/Main.kt"), addFirst = emptyList())
            withTimeout(5_000) { while (repository.commitRequests.isEmpty()) yield() }
            // A redrawn line is replaced by the next one, as in a terminal.
            val output = listOf("lint: ok", "tests: 100% (2/2), done.")
            assertEquals(output, coordinator.output)

            repository.commitGate?.complete(Unit)
            commit?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.COMMIT, message, "git commit", output = output, stopReason = stopReason), coordinator.failure)

            repository.fetchOutput = listOf(VcsOutputLine("From origin"))
            val fetch = coordinator.fetch()
            assertEquals(emptyList<String>(), coordinator.output)
            fetch?.join()
            assertEquals(listOf("From origin"), coordinator.output)
            assertNull(coordinator.failure)
        }
    }

    @Test
    fun `Commit and Push pushes once the commit was made, and closes the dialog even when the push fails or is canceled`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val committed = VcsOutputLine("[feature 1234567] Add the parser")
        val output = listOf("[feature 1234567] Add the parser", "To origin")

        coroutineScope {
            val coordinator = GitWriteCoordinator(vcs, tempDir, scope = this, reload = { Job().apply { complete() } }, documents = FakeDocuments(unsaved = emptyList()))
            repository.commitOutput = listOf(committed)
            repository.pushOutput = listOf(VcsOutputLine("To origin"))
            repository.pushGate = CompletableDeferred()
            coordinator.isCommitDialogOpen = true
            val pushed = coordinator.commit("Add the parser", paths = listOf("src/Main.kt"), addFirst = emptyList(), shouldPush = true)
            withTimeout(5_000.milliseconds) { while (repository.pushes.get() < 1) yield() }
            // One action from the commit through the push: its output goes on, and the dialog says that it pushes.
            assertTrue(coordinator.isPushing)
            assertEquals(GitWriteAction.COMMIT, coordinator.running)
            assertEquals(output, coordinator.output)
            repository.pushGate?.complete(Unit)
            pushed?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.PUSH, message = "To origin\n   1234567..89abcde  feature -> feature", hasCommitted = true), coordinator.done)
            assertFalse(coordinator.isPushing)
            assertFalse(coordinator.isCommitDialogOpen)

            // The commit was made, so the dialog closes, and the files added for it are committed rather than staged.
            repository.pushGate = null
            repository.pushResult = VcsWriteResult.Failed("! [rejected] feature -> feature (fetch first)", "git push")
            coordinator.isCommitDialogOpen = true
            coordinator.commit("Add the notes", paths = listOf("notes.txt"), addFirst = listOf("notes.txt"), shouldPush = true)?.join()
            assertEquals(
                GitWriteFailure.Git(GitWriteAction.PUSH, "! [rejected] feature -> feature (fetch first)", "git push", output = output, hasCommitted = true),
                coordinator.failure,
            )
            assertFalse(coordinator.isCommitDialogOpen)

            repository.pushGate = CompletableDeferred()
            coordinator.isCommitDialogOpen = true
            val canceled = coordinator.commit("Add the docs", paths = listOf("docs.md"), addFirst = emptyList(), shouldPush = true)
            withTimeout(5_000.milliseconds) { while (repository.pushes.get() < 3) yield() }
            coordinator.cancel()
            canceled?.join()
            assertEquals(GitWriteFailure.Cancelled(hasCommitted = true), coordinator.failure)
            assertFalse(coordinator.isCommitDialogOpen)
            assertFalse(coordinator.isPushing)

            // A commit that fails does not push, and the dialog stays open to show why.
            repository.commitResult = VcsWriteResult.Failed("nothing added to commit", "git commit")
            coordinator.isCommitDialogOpen = true
            coordinator.commit("Add the docs", paths = listOf("docs.md"), addFirst = emptyList(), shouldPush = true)?.join()
            assertEquals(3, repository.pushes.get())
            assertEquals(GitWriteFailure.Git(GitWriteAction.COMMIT, "nothing added to commit", "git commit", output = output.take(1)), coordinator.failure)
            assertTrue(coordinator.isCommitDialogOpen)
        }
    }

    @Test
    fun `Pull stashes first and restores the changes after, and keeps them in the stash when the pull or the restore fails`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()
        val loaded = (repository.summary(tempDir, savedBase = null) as VcsRepoResult.Ok).value

        coroutineScope {
            val coordinator = GitWriteCoordinator(
                vcs,
                tempDir,
                scope = this,
                reload = { Job().apply { complete() } },
                documents = documents,
                onWorkingTreeChanged = { changed.add(it) },
                summary = { loaded.copy(headOid = repository.head) },
            )
            coordinator.pull(VcsPullMode.MERGE, stashFirst = true, stashMessage = "Before pull")?.join()
            assertEquals(listOf(VcsStashCommand.Push("Before pull"), VcsStashCommand.Pop(STASHES[0])), repository.stashCommands)
            assertEquals(listOf(VcsPullMode.MERGE), repository.pulls)
            assertEquals(GitWriteSuccess(GitWriteAction.PULL, "Updating 1234567..89abcde\nFast-forward", hasStashedChanges = true), coordinator.done)
            assertEquals(listOf(tempDir), documents.saved)
            assertEquals(listOf(tempDir), changed)

            // A pull that fails keeps the changes in the stash, and gives the mode for the hint.
            repository.stashCommands.clear()
            repository.head = HEAD_OID
            val command = "git pull --no-recurse-submodules --no-rebase --ff-only"
            repository.pullResult = VcsWriteResult.Failed("fatal: Not possible to fast-forward, aborting.", command)
            coordinator.pull(VcsPullMode.FAST_FORWARD_ONLY, stashFirst = true)?.join()
            assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Push()), repository.stashCommands)
            assertEquals(
                GitWriteFailure.Git(
                    GitWriteAction.PULL,
                    "fatal: Not possible to fast-forward, aborting.",
                    command,
                    hasStashedChanges = true,
                    pullMode = VcsPullMode.FAST_FORWARD_ONLY,
                ),
                coordinator.failure,
            )

            // A restore that conflicts keeps the stash and the pull, and has no Run in Terminal: popping again fails too.
            repository.stashCommands.clear()
            repository.pullResult = VcsWriteResult.Done("Fast-forward")
            val conflict = "CONFLICT (content): Merge conflict in a.txt\nThe stash entry is kept in case you need it again."
            repository.popResult = VcsWriteResult.Failed(conflict, "git stash pop stash@{0}")
            coordinator.pull(VcsPullMode.MERGE, stashFirst = true)?.join()
            assertEquals(listOf(VcsStashCommand.Push(), VcsStashCommand.Pop(STASHES[0])), repository.stashCommands)
            assertEquals(
                GitWriteFailure.Git(
                    GitWriteAction.PULL,
                    conflict,
                    terminalCommand = null,
                    hasStashedChanges = true,
                    output = conflict.lines(),
                    pullMode = VcsPullMode.MERGE,
                    hasPulled = true,
                ),
                coordinator.failure,
            )

            // A stash that fails stops the pull; with nothing to stash, it pulls and restores nothing.
            repository.stashCommands.clear()
            repository.stashResult = VcsWriteResult.Failed("fatal: cannot stash", "git stash push --include-untracked")
            coordinator.pull(VcsPullMode.MERGE, stashFirst = true)?.join()
            assertEquals(3, repository.pulls.size)
            assertEquals(
                GitWriteFailure.Git(
                    GitWriteAction.PULL,
                    "fatal: cannot stash",
                    "git stash push --include-untracked",
                    output = listOf("fatal: cannot stash"),
                    pullMode = VcsPullMode.MERGE,
                ),
                coordinator.failure,
            )

            repository.stashCommands.clear()
            repository.head = HEAD_OID
            repository.stashResult = VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH)
            coordinator.pull(VcsPullMode.FAST_FORWARD_ONLY, stashFirst = true)?.join()
            assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Push()), repository.stashCommands)
            assertEquals(GitWriteSuccess(GitWriteAction.PULL, "Fast-forward"), coordinator.done)

            // The pop needs the new stash: when the list does not show it, the pull does not run.
            repository.stashResult = VcsWriteResult.Done()
            repository.stashList = VcsRepoResult.Ok(emptyList())
            coordinator.pull(VcsPullMode.MERGE, stashFirst = true)?.join()
            assertEquals(4, repository.pulls.size)
            assertEquals(GitWriteFailure.Blocked(VcsWriteBlock.STASH_MOVED, hasStashedChanges = true), coordinator.failure)
        }
    }

    @Test
    fun `the Pull dialog selects the Git setting once, or Fast-forward only, and Pull says when it was up to date`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val loaded = (repository.summary(tempDir, savedBase = null) as VcsRepoResult.Ok).value

        coroutineScope {
            repository.pullModeResult = VcsRepoResult.Ok(VcsPullMode.REBASE)
            val coordinator = GitWriteCoordinator(
                vcs,
                tempDir,
                scope = this,
                reload = { Job().apply { complete() } },
                documents = FakeDocuments(unsaved = emptyList()),
                summary = { loaded.copy(headOid = repository.head) },
            )
            coordinator.loadPullSetting()
            coordinator.pullMode = VcsPullMode.MERGE
            coordinator.loadPullSetting()
            assertEquals(1, repository.pullModeLoads.get())
            assertEquals(VcsRepoResult.Ok(VcsPullMode.REBASE), coordinator.pullSetting)
            assertEquals(VcsPullMode.MERGE, coordinator.pullMode)

            repository.pullModeResult = VcsRepoResult.Ok(null)
            val withoutSetting = GitWriteCoordinator(vcs, tempDir, scope = this, reload = { Job().apply { complete() } }, documents = FakeDocuments(unsaved = emptyList()))
            withoutSetting.loadPullSetting()
            assertEquals(VcsPullMode.FAST_FORWARD_ONLY, withoutSetting.pullMode)

            repository.pullModeResult = VcsRepoResult.Failed("timed out")
            val unread = GitWriteCoordinator(vcs, tempDir, scope = this, reload = { Job().apply { complete() } }, documents = FakeDocuments(unsaved = emptyList()))
            unread.loadPullSetting()
            assertEquals(VcsPullMode.FAST_FORWARD_ONLY, unread.pullMode)

            repository.pulledHead = null
            coordinator.pull(VcsPullMode.FAST_FORWARD_ONLY, stashFirst = false)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.PULL, "Updating 1234567..89abcde\nFast-forward", isUpToDate = true), coordinator.done)
            assertTrue(repository.stashCommands.isEmpty())
        }
    }

    @Test
    fun `Pull with Rebase lets git put the changes aside, notes changes left in the stash, and stops at a conflict`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, FakeDocuments(unsaved = emptyList()))
            coordinator.pull(VcsPullMode.REBASE, stashFirst = true)?.join()
            assertTrue(repository.stashCommands.isEmpty())
            assertEquals(listOf(true), repository.pullAutostash)
            assertEquals(GitWriteSuccess(GitWriteAction.PULL, "Updating 1234567..89abcde\nFast-forward"), coordinator.done)

            repository.afterWrite = { repository.stashCount++ }
            coordinator.pull(VcsPullMode.REBASE, stashFirst = true)?.join()
            assertEquals(true, coordinator.done?.hasStashConflict)

            repository.pullResult = VcsWriteResult.Failed("CONFLICT (content): Merge conflict in a.txt", "git pull --rebase --autostash")
            repository.afterWrite = { stopAt(repository, step = 1) }
            coordinator.pull(VcsPullMode.REBASE, stashFirst = true)?.join()
            assertEquals(GitWriteFailure.Stopped(GitWriteAction.PULL, 1, 2, "CONFLICT (content): Merge conflict in a.txt"), coordinator.failure)

            // Merge keeps Askimo's own stash, and a merge that stops is a failure with its banner.
            repository.operation = null
            repository.afterWrite = { repository.operation = VcsRepoOperation.MERGE }
            repository.stashResult = VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH)
            coordinator.pull(VcsPullMode.MERGE, stashFirst = true)?.join()
            assertEquals(listOf(true, true, true, false), repository.pullAutostash)
            assertEquals(listOf<VcsStashCommand>(VcsStashCommand.Push()), repository.stashCommands)
            assertTrue(coordinator.failure is GitWriteFailure.Git)
        }
    }

    @Test
    fun `Rebase saves first, says whether it moved the branch, and notes changes left in the stash`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()
        val main = VcsRef("main", "refs/heads/main", BASE_OID)

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            coordinator.rebase(main)?.join()
            val success = "Successfully rebased and updated refs/heads/feature."
            assertEquals(GitWriteSuccess(GitWriteAction.REBASE, success, branch = "feature", onto = "main"), coordinator.done)
            assertEquals(listOf(BASE_OID to null), repository.rebases)
            assertEquals(listOf(tempDir), documents.saved)
            assertEquals(listOf(tempDir), changed)

            repository.rebasedHead = null
            coordinator.rebase(main)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.REBASE, success, isUpToDate = true, branch = "feature", onto = "main"), coordinator.done)

            // The other direction checks the branch out first; its own tip tells whether it moved.
            val other = BRANCHES.first { it.ref.shortName == "main" }
            repository.rebasedHead = REBASED_HEAD_OID
            repository.afterWrite = { repository.stashCount++ }
            val feature = VcsRef("feature", "refs/heads/feature", HEAD_OID)
            coordinator.rebase(feature, other)?.join()
            assertEquals(feature.oid to other.ref.shortName, repository.rebases.last())
            assertEquals(
                GitWriteSuccess(GitWriteAction.REBASE, success, hasStashConflict = true, branch = other.ref.shortName, onto = "feature"),
                coordinator.done,
            )
        }
    }

    @Test
    fun `a rebase that stops is Stopped, and the steps go on, stop again, finish or fail`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents)
            val conflict = "CONFLICT (content): Merge conflict in a.txt"
            repository.rebaseResult = VcsWriteResult.Failed(conflict, "git rebase --autostash $BASE_OID")
            repository.afterWrite = { stopAt(repository, step = 1) }
            coordinator.rebase(VcsRef("main", "refs/heads/main", BASE_OID))?.join()
            assertEquals(GitWriteFailure.Stopped(GitWriteAction.REBASE, 1, 2, conflict), coordinator.failure)

            // A Continue that git refuses leaves the rebase at the same commit: a failure, with Run in Terminal.
            val unmerged = "error: you must edit all merge conflicts and then mark them as resolved using git add"
            repository.stepResult = VcsWriteResult.Failed(unmerged, "git rebase --continue")
            repository.afterWrite = {}
            coordinator.operationStep(VcsOperationStep.CONTINUE)?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.CONTINUE, unmerged, "git rebase --continue"), coordinator.failure)

            repository.stepResult = VcsWriteResult.Failed(conflict, "git rebase --skip")
            repository.afterWrite = { stopAt(repository, step = 2) }
            coordinator.operationStep(VcsOperationStep.SKIP)?.join()
            assertEquals(GitWriteFailure.Stopped(GitWriteAction.SKIP, 2, 2, conflict), coordinator.failure)

            repository.stepResult = VcsWriteResult.Done()
            repository.afterWrite = {
                repository.operation = null
                repository.rebaseProgress = null
            }
            coordinator.operationStep(VcsOperationStep.CONTINUE)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.CONTINUE, null, operation = VcsRepoOperation.REBASE, branch = "feature"), coordinator.done)
            assertEquals(listOf(VcsOperationStep.CONTINUE, VcsOperationStep.SKIP, VcsOperationStep.CONTINUE), repository.steps)
            assertEquals(4, documents.saved.size)

            repository.operation = VcsRepoOperation.MERGE
            coordinator.operationStep(VcsOperationStep.ABORT)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.ABORT, null, operation = VcsRepoOperation.MERGE, branch = "feature"), coordinator.done)

            repository.stepResult = VcsWriteResult.Blocked(VcsWriteBlock.NO_OPERATION)
            coordinator.operationStep(VcsOperationStep.CONTINUE)?.join()
            assertEquals(GitWriteFailure.Blocked(VcsWriteBlock.NO_OPERATION), coordinator.failure)
        }
    }

    @Test
    fun `Cherry-pick saves first, passes its options, and says what it picked`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            val short = OLDER_COMMIT.id.take(7)
            coordinator.cherryPick(OLDER_COMMIT, recordOrigin = false, noCommit = false)?.join()
            val success = "[feature abc1234] Fix the parser"
            assertEquals(GitWriteSuccess(GitWriteAction.CHERRY_PICK, success, branch = "feature", commit = short), coordinator.done)
            assertEquals(listOf(Triple(OLDER_COMMIT.id, false, false)), repository.cherryPicks)
            assertEquals(listOf(tempDir), documents.saved)
            assertEquals(listOf(tempDir), changed)

            coordinator.cherryPick(OLDER_COMMIT, recordOrigin = true, noCommit = true)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.CHERRY_PICK, success, branch = "feature", commit = short, isUncommitted = true), coordinator.done)
            assertEquals(Triple(OLDER_COMMIT.id, true, true), repository.cherryPicks.last())
        }
    }

    @Test
    fun `a cherry-pick that stops is Stopped, and its steps finish or abort it`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents)
            val conflict = "CONFLICT (content): Merge conflict in a.txt"
            repository.cherryPickResult = VcsWriteResult.Failed(conflict, "git cherry-pick ${OLDER_COMMIT.id}")
            repository.afterWrite = { repository.operation = VcsRepoOperation.CHERRY_PICK }
            coordinator.cherryPick(OLDER_COMMIT, recordOrigin = false, noCommit = false)?.join()
            assertEquals(GitWriteFailure.Stopped(GitWriteAction.CHERRY_PICK, null, null, conflict, operation = VcsRepoOperation.CHERRY_PICK), coordinator.failure)

            // A Continue that git refuses leaves the cherry-pick in progress: a failure, with Run in Terminal.
            val unmerged = "error: Committing is not possible because you have unmerged files."
            repository.stepResult = VcsWriteResult.Failed(unmerged, "git cherry-pick --continue")
            repository.afterWrite = {}
            coordinator.operationStep(VcsOperationStep.CONTINUE)?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.CONTINUE, unmerged, "git cherry-pick --continue"), coordinator.failure)

            repository.stepResult = VcsWriteResult.Done()
            repository.afterWrite = { repository.operation = null }
            coordinator.operationStep(VcsOperationStep.ABORT)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.ABORT, null, operation = VcsRepoOperation.CHERRY_PICK, branch = "feature"), coordinator.done)
        }
    }

    @Test
    fun `a cherry-pick that git refuses or that conflicts without a commit is a failure, not Stopped`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents)
            val refused = "error: Your local changes to the following files would be overwritten by merge:\n\ta.txt"
            repository.cherryPickResult = VcsWriteResult.Failed(refused, "git cherry-pick ${OLDER_COMMIT.id}")
            coordinator.cherryPick(OLDER_COMMIT, recordOrigin = false, noCommit = false)?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.CHERRY_PICK, refused, "git cherry-pick ${OLDER_COMMIT.id}"), coordinator.failure)

            // With no commit git leaves the conflicts in the tree and nothing in progress.
            coordinator.cherryPick(OLDER_COMMIT, recordOrigin = false, noCommit = true)?.join()
            assertEquals(
                GitWriteFailure.Git(GitWriteAction.CHERRY_PICK, refused, "git cherry-pick ${OLDER_COMMIT.id}", isUncommitted = true),
                coordinator.failure,
            )
        }
    }

    @Test
    fun `Checkout detaches HEAD at the commit, stashing first only when asked, and says its short id`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            val short = OLDER_COMMIT.id.take(7)
            coordinator.checkout(OLDER_COMMIT.id, stashFirst = false)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.CHECKOUT, message = null, commit = short), coordinator.done)
            assertEquals(listOf<VcsSwitchTarget>(VcsSwitchTarget.Detached(OLDER_COMMIT.id)), repository.switchTargets)
            assertTrue(repository.stashCommands.isEmpty())
            assertEquals(listOf(tempDir), documents.saved)
            assertEquals(listOf(tempDir), changed)

            coordinator.checkout(OLDER_COMMIT.id, stashFirst = true)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.CHECKOUT, message = null, commit = short, hasStashedChanges = true), coordinator.done)
            assertEquals(1, repository.stashCommands.size)

            repository.stashResult = VcsWriteResult.Failed("fatal: cannot stash", "git stash push --include-untracked")
            repository.switchTargets.clear()
            coordinator.checkout(OLDER_COMMIT.id, stashFirst = true)?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.CHECKOUT, "fatal: cannot stash", "git stash push --include-untracked"), coordinator.failure)
            assertTrue(repository.switchTargets.isEmpty())
        }
    }

    @Test
    fun `Revert saves first, passes its option, and says what it undid`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            val short = OLDER_COMMIT.id.take(7)
            coordinator.revert(OLDER_COMMIT, noCommit = false)?.join()
            val success = "[feature abc1234] Revert \"Fix the parser\""
            assertEquals(GitWriteSuccess(GitWriteAction.REVERT, success, branch = "feature", commit = short), coordinator.done)
            assertEquals(listOf(OLDER_COMMIT.id to false), repository.reverts)
            assertEquals(listOf(tempDir), documents.saved)
            assertEquals(listOf(tempDir), changed)

            coordinator.revert(OLDER_COMMIT, noCommit = true)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.REVERT, success, branch = "feature", commit = short, isUncommitted = true), coordinator.done)
            assertEquals(OLDER_COMMIT.id to true, repository.reverts.last())
        }
    }

    @Test
    fun `Reset saves first, passes its mode, and says which commit the branch moved to and where it was`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            coordinator.reset(OLDER_COMMIT, VcsResetMode.HARD)?.join()
            val success = GitWriteSuccess(GitWriteAction.RESET, "HEAD is now at eeeeeee Write the guide", branch = "feature", commit = "eeeeeee", previous = "aaaaaaa")
            assertEquals(success, coordinator.done)
            assertEquals(listOf(OLDER_COMMIT.id to VcsResetMode.HARD), repository.resets)
            assertEquals(listOf(tempDir), documents.saved)
            assertEquals(listOf(tempDir), changed)

            coordinator.reset(OLDER_COMMIT, VcsResetMode.SOFT)?.join()
            assertEquals(OLDER_COMMIT.id to VcsResetMode.SOFT, repository.resets.last())
        }
    }

    @Test
    fun `a revert that stops is Stopped, and its steps finish or abort it`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents)
            val conflict = "CONFLICT (content): Merge conflict in a.txt"
            repository.revertResult = VcsWriteResult.Failed(conflict, "git revert --no-edit ${OLDER_COMMIT.id}")
            repository.afterWrite = { repository.operation = VcsRepoOperation.REVERT }
            coordinator.revert(OLDER_COMMIT, noCommit = false)?.join()
            assertEquals(GitWriteFailure.Stopped(GitWriteAction.REVERT, null, null, conflict, operation = VcsRepoOperation.REVERT), coordinator.failure)

            repository.stepResult = VcsWriteResult.Done()
            repository.afterWrite = { repository.operation = null }
            coordinator.operationStep(VcsOperationStep.ABORT)?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.ABORT, null, operation = VcsRepoOperation.REVERT, branch = "feature"), coordinator.done)
        }
    }

    @Test
    fun `a revert that git refuses or that conflicts without a commit is a failure, not Stopped`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents)
            val refused = "error: Your local changes to the following files would be overwritten by merge:\n\ta.txt"
            repository.revertResult = VcsWriteResult.Failed(refused, "git revert --no-edit ${OLDER_COMMIT.id}")
            coordinator.revert(OLDER_COMMIT, noCommit = false)?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.REVERT, refused, "git revert --no-edit ${OLDER_COMMIT.id}"), coordinator.failure)

            // With no commit git leaves the conflicts in the tree and nothing in progress.
            coordinator.revert(OLDER_COMMIT, noCommit = true)?.join()
            assertEquals(
                GitWriteFailure.Git(GitWriteAction.REVERT, refused, "git revert --no-edit ${OLDER_COMMIT.id}", isUncommitted = true),
                coordinator.failure,
            )
        }
    }

    @Test
    fun `Force Push forces, and Mark Resolved saves first and marks one file`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents)
            coordinator.push(force = true)?.join()
            assertEquals(listOf(true), repository.pushForces)
            assertEquals(GitWriteAction.FORCE_PUSH, coordinator.done?.action)

            repository.pushResult = VcsWriteResult.Failed("! [rejected] feature -> feature (stale info)", "git push --force-with-lease --force-if-includes")
            coordinator.push(force = true)?.join()
            assertEquals(GitWriteAction.FORCE_PUSH, (coordinator.failure as GitWriteFailure.Git).action)
            assertTrue(documents.saved.isEmpty())

            coordinator.markResolved("src/a.txt")?.join()
            assertEquals(listOf(listOf("src/a.txt")), repository.resolvedPaths)
            assertEquals(GitWriteSuccess(GitWriteAction.MARK_RESOLVED, null, path = "src/a.txt"), coordinator.done)
            assertEquals(listOf(tempDir), documents.saved)

            tempDir.resolve("a.txt").writeText("<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> feature\n")
            assertTrue(coordinator.hasConflictMarkers("a.txt"))
            assertEquals(2, documents.saved.size)
        }
    }

    @Test
    fun `conflict markers are lines git writes in a text file`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("a.txt")
        file.writeText("one\n<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> 1234567 (subject)\n")
        assertTrue(gitConflictMarkersIn(file))
        file.writeText("one\n>>>>>>> theirs\n")
        assertTrue(gitConflictMarkersIn(file))
        file.writeText("one\n  <<<<<<< indented\n=======\n<<<<<<<\n")
        assertFalse(gitConflictMarkersIn(file))
        file.writeBytes(byteArrayOf(0) + "<<<<<<< HEAD\n".toByteArray())
        assertFalse(gitConflictMarkersIn(file))
        assertFalse(gitConflictMarkersIn(tempDir.resolve("missing.txt")))
    }

    @Test
    fun `Push alone pushes without saving or committing, and a failure is not the commit's`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()

        coroutineScope {
            val coordinator = GitWriteCoordinator(
                vcs,
                tempDir,
                scope = this,
                reload = { Job().apply { complete() } },
                documents = documents,
                onWorkingTreeChanged = { changed.add(it) },
            )
            repository.pushOutput = listOf(VcsOutputLine("To origin"))
            coordinator.push()?.join()
            assertEquals(GitWriteSuccess(GitWriteAction.PUSH, "To origin\n   1234567..89abcde  feature -> feature"), coordinator.done)
            assertEquals(listOf("To origin"), coordinator.output)
            assertTrue(documents.saved.isEmpty())
            assertTrue(changed.isEmpty())
            assertTrue(repository.commitRequests.isEmpty())

            repository.pushResult = VcsWriteResult.Failed("! [rejected] feature -> feature (fetch first)", "git push")
            coordinator.push()?.join()
            assertEquals(
                GitWriteFailure.Git(GitWriteAction.PUSH, "! [rejected] feature -> feature (fetch first)", "git push", output = listOf("To origin")),
                coordinator.failure,
            )
        }
    }

    @Test
    fun `Delete Branch deletes the local branch first, stops when that fails, and keeps it deleted when the remote one fails`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()
        val remote = VcsRef("origin/topic", "refs/remotes/origin/topic", "d".repeat(40))
        val remoteGone = "error: unable to delete 'topic': remote ref does not exist"
        val checkedOut = "error: cannot delete branch 'topic' used by worktree at '/elsewhere'"

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            repository.deleteRemoteBranchResult = VcsWriteResult.Done()
            coordinator.deleteBranch("topic", remote)?.join()
            assertEquals(listOf("topic", "refs/remotes/origin/topic"), repository.deletedBranches.toList())
            assertEquals(GitWriteSuccess(GitWriteAction.DELETE_BRANCH, message = null, branch = "topic", remoteBranch = "origin/topic"), coordinator.done)

            // Deleting the remote branch is optional: when it fails, the local one stays deleted and the failure says so.
            repository.deletedBranches.clear()
            repository.deleteRemoteBranchResult = VcsWriteResult.Failed(remoteGone, terminalCommand = null)
            coordinator.deleteBranch("topic", remote)?.join()
            assertEquals(listOf("topic", "refs/remotes/origin/topic"), repository.deletedBranches.toList())
            assertEquals(
                GitWriteFailure.Git(GitWriteAction.DELETE_BRANCH, remoteGone, terminalCommand = null, remoteBranch = "origin/topic", deletedLocalBranch = "topic"),
                coordinator.failure,
            )

            // A local failure stops before the remote one.
            repository.deletedBranches.clear()
            repository.deleteRemoteBranchResult = VcsWriteResult.Done()
            repository.deleteBranchResult = VcsWriteResult.Failed(checkedOut, "git branch -D topic")
            coordinator.deleteBranch("topic", remote)?.join()
            assertEquals(listOf("topic"), repository.deletedBranches.toList())
            assertEquals(GitWriteFailure.Git(GitWriteAction.DELETE_BRANCH, checkedOut, "git branch -D topic"), coordinator.failure)

            // From a remote branch's menu, only the remote one.
            repository.deletedBranches.clear()
            coordinator.deleteBranch(local = null, remote)?.join()
            assertEquals(listOf("refs/remotes/origin/topic"), repository.deletedBranches.toList())
            assertEquals(GitWriteSuccess(GitWriteAction.DELETE_BRANCH, message = null, remoteBranch = "origin/topic"), coordinator.done)
            // No file changes, so nothing is saved first and no tab is checked for a missing file.
            assertTrue(documents.saved.isEmpty())
            assertTrue(changed.isEmpty())
        }
    }

    @Test
    fun `Rename Branch names both branches in its result, fails with git's message, and saves nothing`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()
        val exists = "fatal: a branch named 'main' already exists"

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            coordinator.renameBranch("topic", "topic-2")?.join()
            assertEquals(listOf("topic -> topic-2"), repository.renamedBranches.toList())
            assertEquals(GitWriteSuccess(GitWriteAction.RENAME_BRANCH, message = null, branch = "topic-2", previous = "topic"), coordinator.done)

            repository.renameBranchResult = VcsWriteResult.Failed(exists, "git branch -m topic main")
            coordinator.renameBranch("topic", "main")?.join()
            assertEquals(GitWriteFailure.Git(GitWriteAction.RENAME_BRANCH, exists, "git branch -m topic main"), coordinator.failure)
            // No file changes, so nothing is saved first and no tab is checked for a missing file.
            assertTrue(documents.saved.isEmpty())
            assertTrue(changed.isEmpty())
        }
    }

    @Test
    fun `Delete Tag deletes the remote tag first and stops when that fails`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val rejected = "! [remote rejected] v1.0 (permission denied)"

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, FakeDocuments(unsaved = emptyList()))
            repository.deleteRemoteTagResult = VcsWriteResult.Failed(rejected, "git push --delete origin refs/tags/v1.0")
            coordinator.deleteTag("v1.0", isLocal = true, remote = "origin")?.join()
            assertEquals(listOf("delete origin v1.0"), repository.tagWrites.toList())
            assertEquals(
                GitWriteFailure.Git(GitWriteAction.DELETE_TAG, rejected, "git push --delete origin refs/tags/v1.0", tag = "v1.0", remote = "origin"),
                coordinator.failure,
            )

            repository.deleteRemoteTagResult = VcsWriteResult.Done()
            coordinator.deleteTag("v1.0", isLocal = false, remote = "origin")?.join()
            assertEquals(listOf("delete origin v1.0", "delete origin v1.0"), repository.tagWrites.toList())
            assertEquals(GitWriteSuccess(GitWriteAction.DELETE_TAG, message = null, tag = "v1.0", remote = "origin"), coordinator.done)
        }
    }

    @Test
    fun `Create Tag creates the tag, and publishing it is optional`(@TempDir tempDir: Path) = runBlocking {
        val vcs = FakeRepoVcs(tempDir)
        val repository = vcs.repository
        val documents = FakeDocuments(unsaved = emptyList())
        val changed = CopyOnWriteArrayList<Path>()
        val oid = "e".repeat(40)
        val rejected = "! [remote rejected] x (permission denied)"
        val exists = "fatal: tag 'x' already exists"

        coroutineScope {
            val coordinator = coordinator(vcs, tempDir, documents, onWorkingTreeChanged = { changed.add(it) })
            coordinator.createTag("x", oid, message = null, remote = null)?.join()
            assertEquals(listOf("create x $oid"), repository.tagWrites.toList())
            assertEquals(GitWriteSuccess(GitWriteAction.CREATE_TAG, message = null, tag = "x"), coordinator.done)

            repository.tagWrites.clear()
            repository.pushTagResult = VcsWriteResult.Done()
            coordinator.createTag("y", oid, message = "Release y", remote = "origin")?.join()
            assertEquals(listOf("create y $oid -m Release y", "push origin y"), repository.tagWrites.toList())
            assertEquals(GitWriteSuccess(GitWriteAction.CREATE_TAG, message = null, tag = "y", remote = "origin"), coordinator.done)

            // The tag stays when publishing fails, and the failure's remote says that the push was the step that failed.
            repository.tagWrites.clear()
            repository.pushTagResult = VcsWriteResult.Failed(rejected, "git push origin refs/tags/z")
            coordinator.createTag("z", oid, message = null, remote = "origin")?.join()
            assertEquals(listOf("create z $oid", "push origin z"), repository.tagWrites.toList())
            assertEquals(GitWriteFailure.Git(GitWriteAction.CREATE_TAG, rejected, "git push origin refs/tags/z", tag = "z", remote = "origin"), coordinator.failure)
            assertTrue(repository.tagList.any { it.fullName == "refs/tags/z" })

            // A tag that cannot be created is not published, and the failure has no remote.
            repository.tagWrites.clear()
            repository.createTagResult = VcsWriteResult.Failed(exists, "git tag x $oid")
            coordinator.createTag("x", oid, message = null, remote = "origin")?.join()
            assertEquals(listOf("create x $oid"), repository.tagWrites.toList())
            assertEquals(GitWriteFailure.Git(GitWriteAction.CREATE_TAG, exists, "git tag x $oid", tag = "x"), coordinator.failure)
            // No file changes, so nothing is saved first and no tab is checked for a missing file.
            assertTrue(documents.saved.isEmpty())
            assertTrue(changed.isEmpty())
        }
    }

    @Test
    fun `output keeps the last lines after an ellipsis, and ignores lines once closed`() {
        var shown = emptyList<String>()
        val output = GitWriteOutput(GitWriteAction.COMMIT.name) { shown = it }
        val count = GitWriteOutput.MAX_LINES + 2

        (1..count).forEach { output.accept(VcsOutputLine("line $it")) }
        assertEquals(listOf("…") + (3..count).map { "line $it" }, shown)

        output.close()
        output.accept(VcsOutputLine("late"))
        assertEquals("line $count", shown.last())
    }

    /** A coordinator whose summary is the fake repository's, as the dialog reloads it after each write. */
    private fun CoroutineScope.coordinator(
        vcs: FakeRepoVcs,
        root: Path,
        documents: FakeDocuments,
        onWorkingTreeChanged: (Path) -> Unit = {},
    ): GitWriteCoordinator {
        val repository = vcs.repository
        val loaded = runBlocking { (repository.summary(root, savedBase = null) as VcsRepoResult.Ok).value }
        return GitWriteCoordinator(
            vcs,
            root,
            scope = this,
            reload = { Job().apply { complete() } },
            documents = documents,
            onWorkingTreeChanged = onWorkingTreeChanged,
            summary = {
                loaded.copy(
                    branch = repository.branch,
                    headOid = repository.head,
                    operation = repository.operation,
                    rebase = repository.rebaseProgress,
                    stashCount = repository.stashCount,
                )
            },
        )
    }

    /** Leaves `feature`'s rebase stopped at a conflict in [step] of 2. */
    private fun stopAt(repository: FakeRepository, step: Int) {
        repository.operation = VcsRepoOperation.REBASE
        repository.rebaseProgress = VcsRebaseProgress(step, 2, "feature", step.toString().repeat(40), "subject $step", hasAutostash = true)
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
