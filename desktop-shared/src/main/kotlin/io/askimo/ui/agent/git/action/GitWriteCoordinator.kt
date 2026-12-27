/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * The write actions of the Repository dialog (§4.7). [labelKey] names the action: it is the title of its terminal, and
 * the label of the Fetch and Switch Branch buttons. After an action that [canChangeWorkingTree], the editor closes the
 * tabs whose files are gone: a stash saves and removes untracked files, and applying one writes files. A commit changes
 * no file.
 */
internal enum class GitWriteAction(val labelKey: String, val canChangeWorkingTree: Boolean) {
    FETCH("agents.workspace.git.menu.fetch", canChangeWorkingTree = false),
    SWITCH("agents.workspace.gitRepo.switch.action", canChangeWorkingTree = true),
    STASH("agents.workspace.gitRepo.stash.title", canChangeWorkingTree = true),
    APPLY_STASH("agents.workspace.gitRepo.stash.apply.title", canChangeWorkingTree = true),
    POP_STASH("agents.workspace.gitRepo.stash.pop.title", canChangeWorkingTree = true),
    DROP_STASH("agents.workspace.gitRepo.stash.drop.title", canChangeWorkingTree = false),
    COMMIT("agents.workspace.gitRepo.commit.commit", canChangeWorkingTree = false),
}

/** Why the write actions are disabled (R11). An operation in progress is not one: its banner replaces the actions. */
internal enum class GitWriteBlock(val messageKey: String) {
    AGENT_RUNNING("agents.workspace.gitRepo.write.agentRunning"),
    BUSY("agents.workspace.gitRepo.write.busy"),
}

/**
 * A write action that succeeded, with git's [message] (bounded) when it printed one. [hasStashedChanges] when it
 * stashed the uncommitted changes first.
 */
internal data class GitWriteSuccess(val action: GitWriteAction, val message: String?, val hasStashedChanges: Boolean = false)

/** Why the last write action failed, or did not run. */
internal sealed interface GitWriteFailure {
    /** The action stashed the uncommitted changes before it failed, so they are in the stash now. */
    val hasStashedChanges: Boolean get() = false

    /** The commit added untracked files before it failed or was canceled, and they stay staged. */
    val hasAddedFiles: Boolean get() = false

    /**
     * Git failed with [message]; [terminalCommand] runs the same command in a terminal (R13). It is null when a name in
     * the command cannot be written safely for every shell the terminal may use, and then there is no Run in Terminal.
     */
    data class Git(
        val action: GitWriteAction,
        val message: String,
        val terminalCommand: String?,
        override val hasStashedChanges: Boolean = false,
        override val hasAddedFiles: Boolean = false,
    ) : GitWriteFailure

    /** These open files, relative to the repository root, could not be saved, so git did not run (R12). */
    data class Unsaved(val paths: List<String>) : GitWriteFailure

    /** Git did not run, or changed nothing, for [reason]. */
    data class Blocked(val reason: VcsWriteBlock, override val hasStashedChanges: Boolean = false) : GitWriteFailure

    /** [GitWriteCoordinator.cancel] stopped the action, which only Commit offers (§4.7). */
    data class Cancelled(override val hasAddedFiles: Boolean = false) : GitWriteFailure
}

/** The open documents that a write action saves first and checks again after (R12). */
internal interface GitWriteDocuments {
    /** Saves the documents at or below [root] that have unsaved edits; returns those that could not be saved. */
    suspend fun saveDirty(root: Path): List<Path>

    /** Checks the documents at or below [root] against the disk now, instead of at their next poll. */
    suspend fun checkForExternalChanges(root: Path)

    /** Whether a document at or below [root] has edits that are not saved yet. */
    fun hasUnsaved(root: Path): Boolean
}

/** What a running write reports besides its result. */
internal class GitWriteRun {
    /** Set once the write stashed the uncommitted changes, so its result can say where they are. */
    var hasStashedChanges = false

    /**
     * Set when the write adds untracked files before it commits, so a failure can say that they stay staged. It is set
     * before git runs, so it is also set when the add itself fails; then the files added are none, or those of the
     * parts added before it.
     */
    var hasAddedFiles = false
}

/**
 * Runs the write actions of the Repository dialog for [repoRoot], one at a time (R11). Before an action that needs it,
 * the open documents in the repository are saved; after git runs, the repository is marked stale in [vcs], the open
 * documents are checked against the disk, [onWorkingTreeChanged] gets the root after an action that can change the
 * files, and [reload] reloads the summary (R12). Plain class with Compose state, like `AgentGitRepoState`. Closing the
 * dialog cancels [scope] but not a write that started: git and the steps after it finish, and only the dialog's
 * reload is skipped. Only [cancel] stops a write.
 */
@Stable
internal class GitWriteCoordinator(
    private val vcs: WorkspaceVcsStatusProvider,
    val repoRoot: Path,
    private val scope: CoroutineScope,
    private val reload: () -> Job,
    private val documents: GitWriteDocuments,
    private val onWorkingTreeChanged: (Path) -> Unit = {},
) {
    /** The action that is running; null when none is. */
    var running by mutableStateOf<GitWriteAction?>(null)
        private set

    /** The last action, once it succeeded and the summary reloaded; cleared when another action starts. */
    var done by mutableStateOf<GitWriteSuccess?>(null)
        private set

    /** Why the last action failed; cleared when another action starts, and by [dismissFailure]. */
    var failure by mutableStateOf<GitWriteFailure?>(null)
        private set

    /** Whether Switch Branch's dropdown is open; the menu's Switch Branch… opens it too. */
    var isSwitchPickerOpen by mutableStateOf(false)

    /** Whether the Stash dialog is open; the menu's Stash Changes… opens it too. */
    var isStashDialogOpen by mutableStateOf(false)

    /** Whether the Commit dialog is open; the menu's Commit… opens it too, and a commit that succeeds closes it. */
    var isCommitDialogOpen by mutableStateOf(false)

    /** The job of the running write, which [cancel] cancels; null when none is running. */
    private var writing: Job? = null

    /** Why the write actions are disabled now (R11); null when they are enabled. */
    fun blockFor(isAgentRunning: Boolean): GitWriteBlock? = when {
        isAgentRunning -> GitWriteBlock.AGENT_RUNNING
        running != null -> GitWriteBlock.BUSY
        else -> null
    }

    fun fetch(): Job? = start(GitWriteAction.FETCH, saveFirst = false) { vcs.repository.fetch(repoRoot) }

    /**
     * Switches to [target]. With [stashFirst], the uncommitted changes go to a new stash first, and the switch runs when
     * that worked or there was nothing to stash; a failed stash is the result. A failure after a stash says that the
     * changes are in the stash.
     */
    fun switchBranch(target: VcsSwitchTarget, stashFirst: Boolean): Job? = start(GitWriteAction.SWITCH, saveFirst = true) {
        val stash = if (stashFirst) vcs.repository.stash(repoRoot, VcsStashCommand.Push()) else null
        hasStashedChanges = stash is VcsWriteResult.Done
        if (stash == null || stash is VcsWriteResult.Done || stash == VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH)) {
            vcs.repository.switchBranch(repoRoot, target)
        } else {
            stash
        }
    }

    /**
     * Runs a stash [command]. Saving, applying and popping a stash save the open documents first; dropping one changes
     * no file. When the stash list moved since it was read, git does not run ([VcsWriteBlock.STASH_MOVED]).
     */
    fun stash(command: VcsStashCommand): Job? {
        val action = when (command) {
            is VcsStashCommand.Push -> GitWriteAction.STASH
            is VcsStashCommand.Apply -> GitWriteAction.APPLY_STASH
            is VcsStashCommand.Pop -> GitWriteAction.POP_STASH
            is VcsStashCommand.Drop -> GitWriteAction.DROP_STASH
        }
        return start(action, saveFirst = command !is VcsStashCommand.Drop) { vcs.repository.stash(repoRoot, command) }
    }

    /**
     * Commits the working-tree content of [paths] with [message] (R14), after adding the untracked [addFirst] paths;
     * other staged changes stay staged. A failure or a cancel after the add says that the added files stay staged.
     */
    fun commit(message: String, paths: List<String>, addFirst: List<String>): Job? = start(GitWriteAction.COMMIT, saveFirst = true) {
        hasAddedFiles = addFirst.isNotEmpty()
        vcs.repository.commit(repoRoot, message, paths, addFirst)
    }

    /**
     * Cancels the running write, which only Commit offers (§4.7): the runner stops git's hooks, so git exits by itself
     * and removes its locks; a cancel while the open documents are saved stops the write before git runs. The steps
     * after git still run, and the result is [GitWriteFailure.Cancelled]. A cancel after git made the commit, while a
     * `post-commit` hook runs, still says canceled; the reloaded summary shows the commit.
     */
    fun cancel() {
        writing?.cancel()
    }

    /**
     * Whether switching branches asks first (§4.7): the working tree has uncommitted changes, the count is not known
     * yet ([uncommitted] is not `Ok`), or an open document has edits that the switch would save first.
     */
    fun needsSwitchConfirmation(uncommitted: VcsRepoResult<Int>?): Boolean = uncommitted != VcsRepoResult.Ok(0) || documents.hasUnsaved(repoRoot)

    fun dismissFailure() {
        failure = null
    }

    /**
     * Starts [action], which runs [write], unless another action is running; then it returns null. With [saveFirst],
     * the open documents in the repository are saved first, and a save that fails stops the action before git runs.
     * The result shows once the summary has reloaded, so a count in it is the new one.
     */
    fun start(action: GitWriteAction, saveFirst: Boolean, write: suspend GitWriteRun.() -> VcsWriteResult): Job? {
        if (running != null) return null
        running = action
        done = null
        failure = null
        val job = SupervisorJob().also { writing = it }
        return scope.launch {
            try {
                val unsaved = if (saveFirst) withContext(NonCancellable) { documents.saveDirty(repoRoot) } else emptyList()
                if (unsaved.isNotEmpty()) {
                    failure = GitWriteFailure.Unsaved(unsaved.map { repoRoot.relativize(it).joinToString("/") })
                } else {
                    val run = GitWriteRun()
                    val result = withContext(NonCancellable) { writeAndRefresh(action) { cancellable(job) { run.write() } } }
                    reload().join()
                    show(action, result, run)
                }
            } finally {
                writing = null
                job.complete()
                running = null
            }
        }
    }

    /**
     * Runs [write] in [job], which [cancel] cancels apart from the dialog's scope; null when it was canceled. Cancelling
     * interrupts the write's thread, and the runner stops git (§5.4). A write that failed counts as cancelled too, and
     * [job] supervises it so that it stays active then: a write that throws rethrows here, as it did without [job].
     */
    private suspend fun cancellable(job: Job, write: suspend () -> VcsWriteResult): VcsWriteResult? {
        val run = scope.async(job) { write() }
        run.join()
        return if (run.isCancelled && job.isCancelled) null else run.await()
    }

    /**
     * A failed or canceled write may still have changed files (a stash before a refused switch, files added before a
     * commit), so the steps after it always run.
     */
    private suspend fun writeAndRefresh(action: GitWriteAction, write: suspend () -> VcsWriteResult?): VcsWriteResult? {
        val result = write()
        vcs.markRepoStale(repoRoot)
        documents.checkForExternalChanges(repoRoot)
        if (action.canChangeWorkingTree) onWorkingTreeChanged(repoRoot)
        return result
    }

    /** Shows [result], or that the write was canceled when it is null. */
    private fun show(action: GitWriteAction, result: VcsWriteResult?, run: GitWriteRun) {
        when (result) {
            null -> failure = GitWriteFailure.Cancelled(run.hasAddedFiles)

            is VcsWriteResult.Done -> {
                done = GitWriteSuccess(action, result.message, run.hasStashedChanges)
                if (action == GitWriteAction.COMMIT) isCommitDialogOpen = false
            }

            is VcsWriteResult.Failed -> failure = GitWriteFailure.Git(
                action = action,
                message = result.message,
                terminalCommand = result.terminalCommand,
                hasStashedChanges = run.hasStashedChanges,
                hasAddedFiles = run.hasAddedFiles,
            )

            is VcsWriteResult.Blocked -> failure = GitWriteFailure.Blocked(result.reason, run.hasStashedChanges)
        }
    }
}
