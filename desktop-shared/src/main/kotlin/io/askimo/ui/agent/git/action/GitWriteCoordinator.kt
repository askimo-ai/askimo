/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.action

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.logging.logger
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsOperationStep
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRebaseProgress
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsResetMode
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsTag
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.GitBranchDeletion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * The write actions of the Repository dialog. [labelKey] names the action: it is the title of its terminal, and
 * the label of the Fetch and Switch Branch buttons. After an action that [canChangeWorkingTree], the editor closes the
 * tabs whose files are gone: a stash saves and removes untracked files, and applying one, pulling or rebasing writes
 * files. A commit changes no file. [PUSH] is the Push button, and the push after a commit, which reports as itself
 * once the commit was made. [CONTINUE], [SKIP] and [ABORT] are the steps of a rebase, merge, cherry-pick or revert in progress.
 */
internal enum class GitWriteAction(val labelKey: String, val canChangeWorkingTree: Boolean) {
    FETCH("agents.workspace.git.menu.fetch", canChangeWorkingTree = false),
    PULL("agents.workspace.gitRepo.pull.title", canChangeWorkingTree = true),
    SWITCH("agents.workspace.gitRepo.switch.action", canChangeWorkingTree = true),
    CHECKOUT("agents.workspace.gitRepo.checkout.action", canChangeWorkingTree = true),
    STASH("agents.workspace.gitRepo.stash.title", canChangeWorkingTree = true),
    APPLY_STASH("agents.workspace.gitRepo.stash.apply.title", canChangeWorkingTree = true),
    POP_STASH("agents.workspace.gitRepo.stash.pop.title", canChangeWorkingTree = true),
    DROP_STASH("agents.workspace.gitRepo.stash.drop.title", canChangeWorkingTree = false),
    COMMIT("agents.workspace.gitRepo.commit.commit", canChangeWorkingTree = false),
    PUSH("agents.workspace.gitRepo.push.title", canChangeWorkingTree = false),
    FORCE_PUSH("agents.workspace.gitRepo.push.force.action", canChangeWorkingTree = false),
    REBASE("agents.workspace.gitRepo.rebase.action", canChangeWorkingTree = true),
    CHERRY_PICK("agents.workspace.gitRepo.cherryPick.action", canChangeWorkingTree = true),
    REVERT("agents.workspace.gitRepo.revert.action", canChangeWorkingTree = true),
    RESET("agents.workspace.gitRepo.reset.action", canChangeWorkingTree = true),
    CONTINUE("agents.workspace.gitRepo.operation.continue", canChangeWorkingTree = true),
    SKIP("agents.workspace.gitRepo.operation.skip", canChangeWorkingTree = true),
    ABORT("agents.workspace.gitRepo.operation.abort", canChangeWorkingTree = true),
    MARK_RESOLVED("agents.workspace.gitRepo.markResolved.action", canChangeWorkingTree = false),
    DISCARD("agents.workspace.gitRepo.discard.title", canChangeWorkingTree = true),
    REMOVE("agents.workspace.gitRepo.remove.title", canChangeWorkingTree = true),
    DELETE_BRANCH("agents.workspace.gitRepo.deleteBranch.title", canChangeWorkingTree = false),
    RENAME_BRANCH("agents.workspace.gitRepo.renameBranch.title", canChangeWorkingTree = false),
    PUSH_TAG("agents.workspace.gitRepo.pushTag.title", canChangeWorkingTree = false),
    DELETE_TAG("agents.workspace.gitRepo.deleteTag.title", canChangeWorkingTree = false),
    CREATE_TAG("agents.workspace.gitRepo.createTag.title", canChangeWorkingTree = false),
}

/** The actions that move the branch, so that one that leaves `HEAD` where it was is up to date. */
private val MOVING_ACTIONS = setOf(GitWriteAction.PULL, GitWriteAction.REBASE)

/** The actions whose stop at a conflict leaves an operation in progress that has no steps to count. */
private val STEPLESS_OPERATIONS = mapOf(
    GitWriteAction.CHERRY_PICK to VcsRepoOperation.CHERRY_PICK,
    GitWriteAction.REVERT to VcsRepoOperation.REVERT,
)

/**
 * A rebase that the Rebase dialog asks about: the checked-out branch onto [onto], or, with [branch], that branch
 * onto the checked-out one, which [onto] then is, after switching to it.
 */
internal data class GitRebaseRequest(val onto: VcsRef, val branch: VcsBranch? = null)

/** The commit that the Cherry-pick dialog asks about applying to the checked-out branch. */
internal data class GitCherryPickRequest(val commit: VcsCommit)

/** The commit that the Revert dialog asks about undoing on the checked-out branch. */
internal data class GitRevertRequest(val commit: VcsCommit)

/** The commit that the Reset dialog asks about moving the checked-out branch to. */
internal data class GitResetRequest(val commit: VcsCommit)

/** The local branch that the Rename Branch dialog asks about renaming. */
internal data class GitBranchRename(val branch: VcsBranch)

/** The tag that the Push Tag dialog asks about pushing to [remote]. */
internal data class GitTagPush(val tag: VcsTag, val remote: String)

/** The tag that the Delete Tag dialog offers to delete, here and, with a [remote], there too. */
internal data class GitTagDeletion(val tag: VcsTag, val remote: String?)

/** The commit that the Create Tag dialog asks about tagging. */
internal data class GitTagCreation(val commit: VcsCommit)

/** [tag]'s name under `refs/tags/`, which git's commands take; its short name may say `tags/` when a branch has the same name. */
internal val VcsTag.tagName: String get() = fullName.removePrefix("refs/tags/")

/** Why the write actions are disabled. An operation in progress is not one: its banner replaces the actions. */
internal enum class GitWriteBlock(val messageKey: String) {
    AGENT_RUNNING("agents.workspace.gitRepo.write.agentRunning"),
    BUSY("agents.workspace.gitRepo.write.busy"),
}

/**
 * A write action that succeeded, with git's [message] (bounded) when it printed one. [hasStashedChanges] when it
 * stashed the uncommitted changes first; a pull restored them after. [isUpToDate] when a pull or a rebase left `HEAD`
 * where it was, and [hasCommitted] when a push followed a commit. [hasStashConflict] when git put the uncommitted
 * changes aside (`--autostash`) and could not bring them back cleanly, so they are in the stash list and the conflicts
 * in the tree. [operation] is the rebase or merge that a step finished or aborted, [branch] the branch that a rebase
 * moved, onto [onto], or that Delete Branch deleted, with the [remoteBranch] it deleted, and [path] the file that Mark
 * Resolved marked. Push Tag and Delete Tag give the [tag] and the [remote] they pushed it to or deleted it from;
 * [hasDeletedRemote] when Delete Tag deleted it there and here. Create Tag gives the [tag] it created and, when it
 * published it, the [remote]. Cherry-pick, Revert, Checkout and Reset give the short id of the
 * [commit] they picked, undid, checked out or moved the [branch] to, and [isUncommitted] when Cherry-pick and Revert left the changes in the
 * working tree without committing them. Reset also gives the short id of the [previous] tip of the branch, which
 * `git reflog` and `ORIG_HEAD` still have. Rename Branch gives the new name as [branch] and the old one as [previous].
 */
internal data class GitWriteSuccess(
    val action: GitWriteAction,
    val message: String?,
    val hasStashedChanges: Boolean = false,
    val isUpToDate: Boolean = false,
    val hasCommitted: Boolean = false,
    val hasStashConflict: Boolean = false,
    val operation: VcsRepoOperation? = null,
    val branch: String? = null,
    val onto: String? = null,
    val path: String? = null,
    val remoteBranch: String? = null,
    val tag: String? = null,
    val remote: String? = null,
    val hasDeletedRemote: Boolean = false,
    val commit: String? = null,
    val isUncommitted: Boolean = false,
    val previous: String? = null,
)

/** Why the last write action failed, or did not run. */
internal sealed interface GitWriteFailure {
    /** The action stashed the uncommitted changes before it failed, so they are in the stash now. */
    val hasStashedChanges: Boolean get() = false

    /** The commit added untracked files before it failed or was canceled, and they stay staged. */
    val hasAddedFiles: Boolean get() = false

    /**
     * Git failed with [message]; [terminalCommand] runs the same command in a terminal. It is null when a name in
     * the command cannot be written safely for every shell the terminal may use, and then there is no Run in Terminal.
     * [output] is what the action printed while it ran, when it reports its output (Commit, Fetch, Pull and Push), and
     * [stopReason] why git was stopped or could not run, which the output does not say. A pull gives its [pullMode];
     * [hasPulled] when it pulled but the changes it stashed first did not restore cleanly. [hasCommitted] when a push
     * failed after its commit was made. Delete Branch gives the [remoteBranch] it was to delete, and the
     * [deletedLocalBranch] it deleted first when only the remote one failed; Delete Tag gives its [tag] and [remote], and
     * [hasDeletedRemote] when it deleted the remote tag and not the local one. Create Tag sets the [remote] only once the
     * tag exists, so a failure with a [remote] means the tag was created here and publishing it failed. Cherry-pick and Revert set [isUncommitted] when
     * they were to leave the changes in the working tree without committing them.
     */
    data class Git(
        val action: GitWriteAction,
        val message: String,
        val terminalCommand: String?,
        override val hasStashedChanges: Boolean = false,
        override val hasAddedFiles: Boolean = false,
        val output: List<String> = emptyList(),
        val stopReason: String? = null,
        val pullMode: VcsPullMode? = null,
        val hasPulled: Boolean = false,
        val hasCommitted: Boolean = false,
        val remoteBranch: String? = null,
        val deletedLocalBranch: String? = null,
        val hasDeletedRemote: Boolean = false,
        val tag: String? = null,
        val remote: String? = null,
        val isUncommitted: Boolean = false,
    ) : GitWriteFailure

    /**
     * A rebase, a pull that rebases, or a rebase step stopped at a conflict in [step] of [total] (either may be unknown),
     * and the rebase is in progress; so did a cherry-pick or a revert, which have no steps, and [operation] says which. Not an error:
     * the banner's steps go on from here. [message] is git's.
     */
    data class Stopped(
        val action: GitWriteAction,
        val step: Int?,
        val total: Int?,
        val message: String,
        val output: List<String> = emptyList(),
        val operation: VcsRepoOperation = VcsRepoOperation.REBASE,
    ) : GitWriteFailure

    /** These open files, relative to the repository root, could not be saved, so git did not run. */
    data class Unsaved(val paths: List<String>) : GitWriteFailure

    /** Git did not run, or changed nothing, for [reason]. */
    data class Blocked(val reason: VcsWriteBlock, override val hasStashedChanges: Boolean = false) : GitWriteFailure

    /**
     * [GitWriteCoordinator.cancel] stopped the action, which only Commit offers; [hasCommitted] when it stopped the
     * push after it.
     */
    data class Cancelled(override val hasAddedFiles: Boolean = false, val hasCommitted: Boolean = false) : GitWriteFailure
}

/** The open documents that a write action saves first and checks again after. */
internal interface GitWriteDocuments {
    /** Saves the documents at or below [root] that have unsaved edits; returns those that could not be saved. */
    suspend fun saveDirty(root: Path): List<Path>

    /** Checks the documents at or below [root] against the disk now, instead of at their next poll. */
    suspend fun checkForExternalChanges(root: Path)

    /** Whether a document at or below [root] has edits that are not saved yet. */
    fun hasUnsaved(root: Path): Boolean
}

/** What a running write reports besides its result; [onOutput] collects git's output as it arrives. */
internal class GitWriteRun(val onOutput: (VcsOutputLine) -> Unit = {}) {
    /** Set once the write stashed the uncommitted changes, so its result can say where they are. */
    var hasStashedChanges = false

    /**
     * Set when the write adds untracked files before it commits, so a failure can say that they stay staged. It is set
     * before git runs, so it is also set when the add itself fails; then the files added are none, or those of the
     * parts added before it.
     */
    var hasAddedFiles = false

    /** Set once the commit was made and the push after it starts, so the result is the push's. */
    var hasCommitted = false

    /** How the running pull pulls, so a failure can say it. */
    var pullMode: VcsPullMode? = null

    /** Set once the pull worked and restoring the changes it stashed first failed, so the failure can say both. */
    var hasPulled = false

    /**
     * `HEAD` before a pull, from the summary shown then, or the tip of the branch a rebase moves, to tell whether the
     * write moved it.
     */
    var headBefore: String? = null

    /** The stash count before a write that may leave git's autostash in the stash list; null for other writes. */
    var stashCountBefore: Int? = null

    /** The rebase or merge in progress before a step, and where the rebase stood, to tell whether it stopped again. */
    var operationBefore: VcsRepoOperation? = null
    var progressBefore: VcsRebaseProgress? = null

    /** The branch a rebase moves, onto [onto], or the file Mark Resolved marks, for the result. */
    var branch: String? = null
    var onto: String? = null
    var path: String? = null

    /**
     * The remote branch Delete Branch deletes, set once the local [branch] is gone or when there is none, and
     * [deletedLocalBranch], the local one it deleted before it.
     */
    var remoteBranch: String? = null
    var deletedLocalBranch: String? = null

    /** Set when Delete Tag deleted the tag on its remote and goes on to delete the local one. */
    var hasDeletedRemote = false

    /** The tag Push Tag or Delete Tag acts on, and the remote it pushes to or deletes from. */
    var tag: String? = null
    var remote: String? = null

    /** The short id of the commit Cherry-pick picks or Revert undoes, and whether it only leaves the changes without committing. */
    var commit: String? = null
    var isUncommitted = false

    /** The short id of the tip that Reset moves the branch from, or the name that Rename Branch renames the branch from. */
    var previous: String? = null
}

/**
 * Runs the write actions of the Repository dialog for [repoRoot], one at a time. Before an action that needs it,
 * the open documents in the repository are saved; after git runs, the repository is marked stale in [vcs], the open
 * documents are checked against the disk, [onWorkingTreeChanged] gets the root after an action that can change the
 * files, and [reload] reloads the summary. Plain class with Compose state, like `AgentGitRepoState`. Closing the
 * dialog cancels [scope] but not a write that started: git and the steps after it finish, and only the dialog's
 * reload is skipped. Only [cancel] stops a write. [summary] is the summary the dialog shows, which a pull compares
 * before and after.
 */
@Stable
internal class GitWriteCoordinator(
    private val vcs: WorkspaceVcsStatusProvider,
    val repoRoot: Path,
    private val scope: CoroutineScope,
    private val reload: () -> Job,
    private val documents: GitWriteDocuments,
    private val onWorkingTreeChanged: (Path) -> Unit = {},
    private val summary: () -> VcsRepoSummary? = { null },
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

    /**
     * What the running action printed so far, as [GitWriteOutput] keeps it; Commit and Fetch report it. Cleared when
     * another action starts; it is set on git's threads.
     */
    var output by mutableStateOf<List<String>>(emptyList())
        private set

    /** Whether the Stash dialog is open; the menu's Stash Changes… opens it too. */
    var isStashDialogOpen by mutableStateOf(false)

    /** Whether the Commit dialog is open; the menu's Commit… opens it too, and a commit that succeeds closes it. */
    var isCommitDialogOpen by mutableStateOf(false)

    /** Whether the Commit dialog pushes after it commits; it keeps the choice while the Repository dialog is open. */
    var shouldPushAfterCommit by mutableStateOf(false)

    /** Whether the running commit was made and its push runs now. */
    var isPushing by mutableStateOf(false)
        private set

    /** Whether the Pull dialog is open; the menu's Pull… opens it too. */
    var isPullDialogOpen by mutableStateOf(false)

    /** The user's Git setting for how to pull, once [loadPullSetting] read it. */
    var pullSetting by mutableStateOf<VcsRepoResult<VcsPullMode?>?>(null)
        private set

    /**
     * How the Pull dialog pulls: the Git setting, or Fast-forward only without one, until the user picks another. It
     * keeps the choice while the Repository dialog is open; null until [loadPullSetting] read the setting.
     */
    var pullMode by mutableStateOf<VcsPullMode?>(null)

    /** Whether the Pull dialog stashes first for Fast-forward only and Merge; Rebase always does. */
    var shouldStashBeforePull by mutableStateOf(false)

    /** Whether the Push dialog is open; Push… in the checked-out branch's menu opens it. */
    var isPushDialogOpen by mutableStateOf(false)

    /** The rebase that the Rebase dialog asks about; null when it is closed. */
    var rebaseRequest by mutableStateOf<GitRebaseRequest?>(null)

    /** The commit that the Cherry-pick dialog asks about; null when it is closed. */
    var cherryPickRequest by mutableStateOf<GitCherryPickRequest?>(null)

    /** The commit that the Revert dialog asks about; null when it is closed. */
    var revertRequest by mutableStateOf<GitRevertRequest?>(null)

    /** The commit that the Reset dialog asks about moving the branch to; null when it is closed. */
    var resetRequest by mutableStateOf<GitResetRequest?>(null)

    /** The branches that the Delete Branch dialog offers; null when it is closed. */
    var deleteBranchRequest by mutableStateOf<GitBranchDeletion?>(null)

    /** The branch that the Rename Branch dialog asks about; null when it is closed. */
    var renameBranchRequest by mutableStateOf<GitBranchRename?>(null)

    /** The tag that the Push Tag dialog asks about; null when it is closed. */
    var pushTagRequest by mutableStateOf<GitTagPush?>(null)

    /** The tag that the Delete Tag dialog offers; null when it is closed. */
    var deleteTagRequest by mutableStateOf<GitTagDeletion?>(null)

    /** The commit that the Create Tag dialog asks about tagging; null when it is closed. */
    var createTagRequest by mutableStateOf<GitTagCreation?>(null)

    /** The job of the running write, which [cancel] cancels; null when none is running. */
    private var writing: Job? = null

    /** Why the write actions are disabled now; null when they are enabled. */
    fun blockFor(isAgentRunning: Boolean): GitWriteBlock? = when {
        isAgentRunning -> GitWriteBlock.AGENT_RUNNING
        running != null -> GitWriteBlock.BUSY
        else -> null
    }

    fun fetch(): Job? = start(GitWriteAction.FETCH, saveFirst = false) { vcs.repository.fetch(repoRoot, onOutput) }

    /**
     * Reads the user's Git setting for how to pull, once while the Repository dialog is open, and selects it, or
     * Fast-forward only without one or when the read fails.
     */
    suspend fun loadPullSetting() {
        if (pullSetting != null) return
        val setting = vcs.repository.pullMode(repoRoot)
        if (setting is VcsRepoResult.Failed) log.error("[git-write] {} in {}: could not read the pull setting: {}", GitWriteAction.PULL, repoRoot, setting.message)
        pullSetting = setting
        if (pullMode == null) pullMode = (setting as? VcsRepoResult.Ok)?.value ?: VcsPullMode.FAST_FORWARD_ONLY
    }

    /**
     * Pulls in [mode]. With [stashFirst], the uncommitted changes go to a new stash with [stashMessage] first, as
     * for [switchBranch]; when the pull works, that stash is popped. A failed pull keeps the stash, and a pop that
     * conflicts keeps it too and leaves the pull ([GitWriteFailure.Git.hasPulled]). The stash's and the pop's messages
     * go to the output, after git's. A rebase with [stashFirst] lets git put the changes aside instead (`--autostash`),
     * so they come back when the rebase ends, also after it stopped at a conflict and was continued.
     */
    fun pull(mode: VcsPullMode, stashFirst: Boolean, stashMessage: String? = null): Job? = start(GitWriteAction.PULL, saveFirst = true) {
        pullMode = mode
        val before = summary()
        headBefore = before?.headOid
        val useAutostash = stashFirst && mode == VcsPullMode.REBASE
        if (useAutostash) stashCountBefore = before?.stashCount
        log.debug("[git-write] {} in {}: {}, stash first: {}, autostash: {}", GitWriteAction.PULL, repoRoot, mode, stashFirst, useAutostash)
        when (val stash = if (stashFirst && !useAutostash) stashBeforePull(stashMessage) else StashBeforePull.NothingSaved) {
            is StashBeforePull.Stopped -> stash.result

            StashBeforePull.NothingSaved -> vcs.repository.pull(repoRoot, mode, useAutostash, onOutput)

            is StashBeforePull.Saved -> when (val pulled = vcs.repository.pull(repoRoot, mode, onOutput = onOutput)) {
                is VcsWriteResult.Done -> restoreAfterPull(pulled, stash.stash)
                else -> pulled
            }
        }
    }

    /**
     * Pushes the current branch: to its upstream, or to `origin`, tracking it, without one. Saves nothing. With
     * [force], replaces the upstream branch with a lease ([GitWriteAction.FORCE_PUSH]).
     */
    fun push(force: Boolean = false): Job? {
        val action = if (force) GitWriteAction.FORCE_PUSH else GitWriteAction.PUSH
        return start(action, saveFirst = false) {
            log.debug("[git-write] {} in {}", action, repoRoot)
            vcs.repository.push(repoRoot, force, onOutput)
        }
    }

    /**
     * Rebases [branch] onto [onto]: `git rebase --autostash`, which checks [branch] out first; the checked-out
     * branch when [branch] is null. The open documents are saved first. A conflict stops it with the rebase in
     * progress ([GitWriteFailure.Stopped]); the banner's steps go on from there.
     */
    fun rebase(onto: VcsRef, branch: VcsBranch? = null): Job? = start(GitWriteAction.REBASE, saveFirst = true) {
        val before = summary()
        val switchTo = branch?.ref
        headBefore = switchTo?.oid ?: before?.headOid
        stashCountBefore = before?.stashCount
        this.branch = switchTo?.shortName ?: before?.branch
        this.onto = onto.shortName
        log.debug("[git-write] {} in {}: {} onto {} ({}), switching first: {}", GitWriteAction.REBASE, repoRoot, this.branch, onto.shortName, onto.oid, switchTo != null)
        vcs.repository.rebase(repoRoot, onto.oid, switchTo?.shortName, onOutput)
    }

    /** Runs [step] on the rebase, merge, cherry-pick or revert in progress, after saving the open documents. */
    fun operationStep(step: VcsOperationStep): Job? {
        val action = when (step) {
            VcsOperationStep.CONTINUE -> GitWriteAction.CONTINUE
            VcsOperationStep.SKIP -> GitWriteAction.SKIP
            VcsOperationStep.ABORT -> GitWriteAction.ABORT
        }
        return start(action, saveFirst = true) {
            val before = summary()
            operationBefore = before?.operation
            progressBefore = before?.rebase
            stashCountBefore = before?.stashCount
            branch = before?.rebase?.branch ?: before?.branch
            log.debug("[git-write] {} in {}: {} at step {} of {}", action, repoRoot, operationBefore, progressBefore?.step, progressBefore?.total)
            vcs.repository.operationStep(repoRoot, step, onOutput)
        }
    }

    /**
     * Applies [commit] to the checked-out branch: `git cherry-pick`, as a new commit, or with [noCommit] as changes
     * in the working tree and index only. [recordOrigin] adds the "(cherry picked from commit …)" line, which
     * [noCommit] ignores, as it makes no commit to put it in. The open documents are saved first. Git refuses a pick
     * that would overwrite uncommitted changes; a conflict stops it with the cherry-pick in progress
     * ([GitWriteFailure.Stopped]) and the banner's steps go on from there, or, with [noCommit], leaves the conflicts in
     * the working tree and is a failure.
     */
    fun cherryPick(commit: VcsCommit, recordOrigin: Boolean, noCommit: Boolean): Job? = start(GitWriteAction.CHERRY_PICK, saveFirst = true) {
        branch = summary()?.branch
        this.commit = commit.id.take(GIT_SHORT_ID_LENGTH)
        isUncommitted = noCommit
        log.debug("[git-write] {} in {}: {} onto {}, record origin: {}, no commit: {}", GitWriteAction.CHERRY_PICK, repoRoot, this.commit, branch, recordOrigin, noCommit)
        vcs.repository.cherryPick(repoRoot, commit.id, recordOrigin, noCommit, onOutput)
    }

    /**
     * Undoes [commit] on the checked-out branch: `git revert`, as a new commit, or with [noCommit] as changes in the
     * working tree and index only. The open documents are saved first. Git refuses a revert that would overwrite
     * uncommitted changes, and a merge commit; a conflict stops it with the revert in progress
     * ([GitWriteFailure.Stopped]) and the banner's steps go on from there, or, with [noCommit], leaves the conflicts in
     * the working tree and is a failure.
     */
    fun revert(commit: VcsCommit, noCommit: Boolean): Job? = start(GitWriteAction.REVERT, saveFirst = true) {
        branch = summary()?.branch
        this.commit = commit.id.take(GIT_SHORT_ID_LENGTH)
        isUncommitted = noCommit
        log.debug("[git-write] {} in {}: {} on {}, no commit: {}", GitWriteAction.REVERT, repoRoot, this.commit, branch, noCommit)
        vcs.repository.revert(repoRoot, commit.id, noCommit, onOutput)
    }

    /**
     * Moves the checked-out branch to [commit]: `git reset` in [mode], after saving the open documents. A soft or mixed
     * reset keeps the changes of the commits it leaves; a hard one discards the uncommitted changes to tracked files,
     * and the files change, so the editor reloads them. The success names the tip the branch was at, which `git reflog`
     * and `ORIG_HEAD` still have.
     */
    fun reset(commit: VcsCommit, mode: VcsResetMode): Job? = start(GitWriteAction.RESET, saveFirst = true) {
        val before = summary()
        branch = before?.branch
        previous = before?.headOid?.take(GIT_SHORT_ID_LENGTH)
        this.commit = commit.id.take(GIT_SHORT_ID_LENGTH)
        log.debug("[git-write] {} in {}: {} from {} to {}, mode {}", GitWriteAction.RESET, repoRoot, branch, previous, this.commit, mode)
        vcs.repository.reset(repoRoot, commit.id, mode, onOutput)
    }

    /**
     * Marks the conflicted file at [path] (repository-relative) resolved: `git add`, after saving the open
     * documents. [hasConflictMarkers] tells first whether to ask.
     */
    fun markResolved(path: String): Job? = start(GitWriteAction.MARK_RESOLVED, saveFirst = true) {
        this.path = path
        log.debug("[git-write] {} in {}: 1 path", GitWriteAction.MARK_RESOLVED, repoRoot)
        vcs.repository.markResolved(repoRoot, listOf(path))
    }

    /**
     * Puts the file at [paths] (repository-relative; both paths of a rename, the new one last) back as it is in
     * `HEAD`, after saving the open documents so that the editor reloads it without asking.
     */
    fun discardChanges(paths: List<String>): Job? = start(GitWriteAction.DISCARD, saveFirst = true) {
        path = paths.last()
        log.debug("[git-write] {} in {}: {} path(s)", GitWriteAction.DISCARD, repoRoot, paths.size)
        vcs.repository.discardChanges(repoRoot, paths)
    }

    /** Deletes the file or folder at [path] (repository-relative) from the disk; the editor then closes its tabs. */
    fun remove(path: String): Job? = start(GitWriteAction.REMOVE, saveFirst = true) {
        this.path = path
        log.debug("[git-write] {} in {}: 1 path", GitWriteAction.REMOVE, repoRoot)
        vcs.repository.removePath(repoRoot, path)
    }

    /**
     * Deletes the local branch [local], then the remote-tracking branch [remote]'s branch on its remote; either may be
     * null. A local deletion that fails stops before the remote one. A remote deletion that fails leaves the local one
     * deleted, and the failure says so ([GitWriteRun.deletedLocalBranch]). No file changes, so nothing is saved first.
     */
    fun deleteBranch(local: String?, remote: VcsRef?): Job? = start(GitWriteAction.DELETE_BRANCH, saveFirst = false) {
        log.debug("[git-write] {} in {}: local {}, remote {}", GitWriteAction.DELETE_BRANCH, repoRoot, local, remote?.shortName)
        val deletedLocal = local?.let { vcs.repository.deleteBranch(repoRoot, it) }
        when {
            deletedLocal != null && deletedLocal !is VcsWriteResult.Done -> deletedLocal

            remote != null -> {
                branch = local
                deletedLocalBranch = local
                remoteBranch = remote.shortName
                vcs.repository.deleteRemoteBranch(repoRoot, remote, onOutput)
            }

            else -> {
                branch = local
                deletedLocal ?: VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE).also {
                    log.warn("[git-write] {} in {}: no branch to delete", GitWriteAction.DELETE_BRANCH, repoRoot)
                }
            }
        }
    }

    /**
     * Renames the local branch [oldName] to [newName], the checked-out one too. Nothing changes on a remote, and no
     * file, so nothing is saved first. The success names both, for its message.
     */
    fun renameBranch(oldName: String, newName: String): Job? = start(GitWriteAction.RENAME_BRANCH, saveFirst = false) {
        branch = newName
        previous = oldName
        log.debug("[git-write] {} in {}: {} to {}", GitWriteAction.RENAME_BRANCH, repoRoot, oldName, newName)
        vcs.repository.renameBranch(repoRoot, oldName, newName)
    }

    /** Pushes the tag [name] to [remote]; no file changes, so nothing is saved first. */
    fun pushTag(name: String, remote: String): Job? = start(GitWriteAction.PUSH_TAG, saveFirst = false) {
        tag = name
        this.remote = remote
        log.debug("[git-write] {} in {}: {} to {}", GitWriteAction.PUSH_TAG, repoRoot, name, remote)
        vcs.repository.pushTag(repoRoot, remote, name, onOutput)
    }

    /**
     * Deletes the tag [name] from [remote] when there is one, then here when [isLocal]. The remote one goes first, and
     * a remote deletion that fails stops before the local one.
     */
    fun deleteTag(name: String, isLocal: Boolean, remote: String?): Job? = start(GitWriteAction.DELETE_TAG, saveFirst = false) {
        tag = name
        this.remote = remote
        log.debug("[git-write] {} in {}: {}, local {}, remote {}", GitWriteAction.DELETE_TAG, repoRoot, name, isLocal, remote)
        val deletedRemote = remote?.let { vcs.repository.deleteRemoteTag(repoRoot, it, name, onOutput) }
        when {
            deletedRemote != null && deletedRemote !is VcsWriteResult.Done -> deletedRemote

            isLocal -> {
                hasDeletedRemote = deletedRemote != null
                vcs.repository.deleteTag(repoRoot, name)
            }

            else -> deletedRemote ?: VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE).also {
                log.warn("[git-write] {} in {}: no tag to delete", GitWriteAction.DELETE_TAG, repoRoot)
            }
        }
    }

    /**
     * Creates the tag [name] at [commitOid], annotated with [message] when it is not blank, then pushes it to [remote]
     * when there is one. The publish is optional: [GitWriteRun.remote] is set only once the tag exists, so a failed
     * push leaves the local tag and fails with the remote. No file changes, so nothing is saved first.
     */
    fun createTag(name: String, commitOid: String, message: String?, remote: String?): Job? = start(GitWriteAction.CREATE_TAG, saveFirst = false) {
        tag = name
        log.debug("[git-write] {} in {}: {} at {}, publish to {}", GitWriteAction.CREATE_TAG, repoRoot, name, commitOid, remote)
        val created = vcs.repository.createTag(repoRoot, name, commitOid, message)
        if (created !is VcsWriteResult.Done || remote == null) {
            created
        } else {
            this.remote = remote
            vcs.repository.pushTag(repoRoot, remote, name, onOutput)
        }
    }

    /** Saves the open documents, then tells whether the file at [path] still has conflict markers. */
    suspend fun hasConflictMarkers(path: String): Boolean {
        withContext(NonCancellable) { documents.saveDirty(repoRoot) }
        return withContext(Dispatchers.IO) { gitConflictMarkersIn(repoRoot.resolve(path)) }
    }

    /** What stashing before a pull did: [Saved] a new stash, saved nothing, or [Stopped] the pull with its result. */
    private sealed interface StashBeforePull {
        data class Saved(val stash: VcsStash) : StashBeforePull

        data object NothingSaved : StashBeforePull

        data class Stopped(val result: VcsWriteResult) : StashBeforePull
    }

    /**
     * Stashes the uncommitted changes, with the untracked files, and reads the stash list for the new stash, which is
     * the newest. A stash that fails stops the pull; so does a list that cannot be read, since the pop needs the stash.
     */
    private suspend fun GitWriteRun.stashBeforePull(message: String?): StashBeforePull {
        val stashed = vcs.repository.stash(repoRoot, VcsStashCommand.Push(message))
        report(stashed)
        if (stashed == VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH)) return StashBeforePull.NothingSaved
        if (stashed !is VcsWriteResult.Done) return StashBeforePull.Stopped(stashed)
        hasStashedChanges = true
        return when (val stashes = vcs.repository.stashes(repoRoot)) {
            is VcsRepoResult.Ok -> stashes.value.firstOrNull()?.let { stash ->
                log.debug("[git-write] {} in {}: stashed; pulling", GitWriteAction.PULL, repoRoot)
                StashBeforePull.Saved(stash)
            } ?: StashBeforePull.Stopped(VcsWriteResult.Blocked(VcsWriteBlock.STASH_MOVED))

            is VcsRepoResult.Failed -> StashBeforePull.Stopped(VcsWriteResult.Failed(stashes.message, terminalCommand = null))

            VcsRepoResult.Unavailable -> StashBeforePull.Stopped(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE))
        }
    }

    /**
     * Pops [stash] after a pull that worked. When git cannot restore it cleanly, it keeps the stash and the result is
     * the pop's, without Run in Terminal: popping again would fail the same way.
     */
    private suspend fun GitWriteRun.restoreAfterPull(pulled: VcsWriteResult.Done, stash: VcsStash): VcsWriteResult {
        log.debug("[git-write] {} in {}: pulled; restoring the stash", GitWriteAction.PULL, repoRoot)
        val popped = vcs.repository.stash(repoRoot, VcsStashCommand.Pop(stash))
        report(popped)
        if (popped is VcsWriteResult.Done) return pulled
        hasPulled = true
        return (popped as? VcsWriteResult.Failed)?.copy(terminalCommand = null) ?: popped
    }

    /** Adds what a stash command printed to the output, as the commands that report it as they run do. */
    private fun GitWriteRun.report(result: VcsWriteResult) {
        val message = when (result) {
            is VcsWriteResult.Done -> result.message
            is VcsWriteResult.Failed -> result.message
            is VcsWriteResult.Blocked -> null
        } ?: return
        message.lines().forEach { onOutput(VcsOutputLine(it)) }
    }

    /**
     * Switches to [target]. With [stashFirst], the uncommitted changes go to a new stash first, and the switch runs when
     * that worked or there was nothing to stash; a failed stash is the result. A failure after a stash says that the
     * changes are in the stash.
     */
    fun switchBranch(target: VcsSwitchTarget, stashFirst: Boolean): Job? = switchTo(GitWriteAction.SWITCH, target, stashFirst)

    /**
     * Checks out the commit [commitOid], a full object id, with `HEAD` detached at it, as [switchBranch] does for a
     * branch: with [stashFirst] the uncommitted changes go to a new stash first. Its result gives the commit's short id.
     */
    fun checkout(commitOid: String, stashFirst: Boolean): Job? = switchTo(GitWriteAction.CHECKOUT, VcsSwitchTarget.Detached(commitOid), stashFirst)

    private fun switchTo(action: GitWriteAction, target: VcsSwitchTarget, stashFirst: Boolean): Job? = start(action, saveFirst = true) {
        if (target is VcsSwitchTarget.Detached) commit = target.oid.take(GIT_SHORT_ID_LENGTH)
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
     * Commits the working-tree content of [paths] with [message], after adding the untracked [addFirst] paths;
     * other staged changes stay staged. A failure or a cancel after the add says that the added files stay staged.
     * With [shouldPush], a commit that succeeds is pushed next, in the same action, and the result is the push's
     * ([GitWriteAction.PUSH]); the commit stays made when the push fails or is canceled.
     */
    fun commit(message: String, paths: List<String>, addFirst: List<String>, shouldPush: Boolean = false): Job? = start(GitWriteAction.COMMIT, saveFirst = true) {
        hasAddedFiles = addFirst.isNotEmpty()
        val committed = vcs.repository.commit(repoRoot, message, paths, addFirst, onOutput)
        if (shouldPush && committed is VcsWriteResult.Done) {
            log.debug("[git-write] {} in {}: committed; pushing", GitWriteAction.COMMIT, repoRoot)
            hasAddedFiles = false
            hasCommitted = true
            isPushing = true
            vcs.repository.push(repoRoot, onOutput = onOutput)
        } else {
            committed
        }
    }

    /**
     * Cancels the running write, which only Commit offers: the runner stops git's hooks, so git exits by itself
     * and removes its locks; a cancel while the open documents are saved stops the write before git runs. The steps
     * after git still run, and the result is [GitWriteFailure.Cancelled]. A cancel after git made the commit, while a
     * `post-commit` hook runs, still says canceled; the reloaded summary shows the commit. A cancel during the push after
     * a commit says that the commit was made.
     */
    fun cancel() {
        writing?.cancel()
    }

    /**
     * Whether the working tree may have changes, so switching branches asks first and the Pull dialog offers to
     * stash: it has uncommitted changes, the count is not known yet ([uncommitted] is not `Ok`), or an open document
     * has edits that the write would save first.
     */
    fun mayHaveChanges(uncommitted: VcsRepoResult<Int>?): Boolean = uncommitted != VcsRepoResult.Ok(0) || documents.hasUnsaved(repoRoot)

    fun dismissFailure() {
        failure = null
    }

    /**
     * Starts [action], which runs [write], unless another action is running; then it returns null. With [saveFirst],
     * the open documents in the repository are saved first, and a save that fails stops the action before git runs.
     * The result shows once the summary has reloaded, so a count in it is the new one. A write that throws is shown as
     * a failure with the exception's message, and logged.
     */
    fun start(action: GitWriteAction, saveFirst: Boolean, write: suspend GitWriteRun.() -> VcsWriteResult): Job? {
        if (running != null) return null
        log.debug("[git-write] {} in {}: started", action, repoRoot)
        running = action
        done = null
        failure = null
        output = emptyList()
        val job = SupervisorJob().also { writing = it }
        val collector = GitWriteOutput(action.name) { output = it }
        return scope.launch {
            try {
                val unsaved = if (saveFirst) withContext(NonCancellable) { documents.saveDirty(repoRoot) } else emptyList()
                if (unsaved.isNotEmpty()) {
                    log.error("[git-write] {} in {}: could not save {} open file(s) first, so git did not run", action, repoRoot, unsaved.size)
                    failure = GitWriteFailure.Unsaved(unsaved.map { repoRoot.relativize(it).joinToString("/") })
                } else {
                    val run = GitWriteRun(collector::accept)
                    val result = withContext(NonCancellable) {
                        writeAndRefresh(action) { cancellable(job) { run.write() }.also { collector.close() } }
                    }
                    reload().join()
                    show(action, result, run)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("[git-write] {} in {}: failed with an exception", action, repoRoot, e)
                failure = GitWriteFailure.Git(action, e.message ?: e.javaClass.simpleName, terminalCommand = null, output = output)
            } finally {
                collector.close()
                writing = null
                job.complete()
                isPushing = false
                running = null
            }
        }
    }

    /**
     * Runs [write] in [job], which [cancel] cancels apart from the dialog's scope; null when it was canceled. Cancelling
     * interrupts the write's thread, and the runner stops git. A write that failed counts as cancelled too, and
     * [job] supervises it so that it stays active then: a write that throws rethrows here, as it did without [job].
     */
    private suspend fun cancellable(job: Job, write: suspend () -> VcsWriteResult): VcsWriteResult? {
        val run = CoroutineScope(scope.coroutineContext + job).async { write() }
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

    /**
     * Shows [result], or that the write was canceled when it is null, and logs it. Once a commit was made, the result is
     * its push's, and the Commit dialog closes whatever the push did: a failure then shows beside the write actions.
     */
    private fun show(action: GitWriteAction, result: VcsWriteResult?, run: GitWriteRun) {
        val shown = if (run.hasCommitted) GitWriteAction.PUSH else action
        when (result) {
            null -> {
                log.debug("[git-write] {} in {}: canceled", shown, repoRoot)
                failure = GitWriteFailure.Cancelled(run.hasAddedFiles, run.hasCommitted)
            }

            is VcsWriteResult.Done -> {
                val after = summary()
                val isUpToDate = action in MOVING_ACTIONS && run.headBefore != null && run.headBefore == after?.headOid
                val stashCountBefore = run.stashCountBefore
                val hasStashConflict = stashCountBefore != null && after != null && after.stashCount > stashCountBefore
                log.debug("[git-write] {} in {}: done; up to date: {}, autostash kept in the stash list: {}", shown, repoRoot, isUpToDate, hasStashConflict)
                done = GitWriteSuccess(
                    action = shown,
                    message = result.message,
                    hasStashedChanges = run.hasStashedChanges,
                    isUpToDate = isUpToDate,
                    hasCommitted = run.hasCommitted,
                    hasStashConflict = hasStashConflict,
                    operation = run.operationBefore,
                    branch = run.branch,
                    onto = run.onto,
                    path = run.path,
                    remoteBranch = run.remoteBranch,
                    tag = run.tag,
                    remote = run.remote,
                    hasDeletedRemote = run.hasDeletedRemote,
                    commit = run.commit,
                    isUncommitted = run.isUncommitted,
                    previous = run.previous,
                )
            }

            is VcsWriteResult.Failed -> {
                val progress = stoppedAt(action, run)
                if (progress != null) {
                    log.debug("[git-write] {} in {}: stopped at a conflict in step {} of {}", shown, repoRoot, progress.step, progress.total)
                    failure = GitWriteFailure.Stopped(shown, progress.step, progress.total, result.message, output)
                    return
                }
                val stepless = STEPLESS_OPERATIONS[action]
                if (stepless != null && summary()?.operation == stepless) {
                    log.debug("[git-write] {} in {}: stopped at a conflict", shown, repoRoot)
                    failure = GitWriteFailure.Stopped(shown, step = null, total = null, result.message, output, stepless)
                    return
                }
                log.error("[git-write] {} in {}: failed: {}", shown, repoRoot, result.message)
                failure = GitWriteFailure.Git(
                    action = shown,
                    message = result.message,
                    terminalCommand = result.terminalCommand,
                    hasStashedChanges = run.hasStashedChanges,
                    hasAddedFiles = run.hasAddedFiles,
                    output = output,
                    stopReason = result.stopReason,
                    pullMode = run.pullMode,
                    hasPulled = run.hasPulled,
                    hasCommitted = run.hasCommitted,
                    remoteBranch = run.remoteBranch,
                    deletedLocalBranch = run.deletedLocalBranch,
                    hasDeletedRemote = run.hasDeletedRemote,
                    tag = run.tag,
                    remote = run.remote,
                    isUncommitted = run.isUncommitted,
                )
            }

            is VcsWriteResult.Blocked -> {
                if (result.reason == VcsWriteBlock.NOTHING_TO_STASH) {
                    log.debug("[git-write] {} in {}: nothing to stash", shown, repoRoot)
                } else {
                    log.error("[git-write] {} in {}: git did not run: {}", shown, repoRoot, result.reason)
                }
                failure = GitWriteFailure.Blocked(result.reason, run.hasStashedChanges)
            }
        }
        if (action == GitWriteAction.COMMIT && (result is VcsWriteResult.Done || run.hasCommitted)) isCommitDialogOpen = false
    }

    /**
     * Where the rebase stands when a failed write left one in progress that stopped at a conflict: a rebase or a pull
     * that rebases started it, or a Continue or Skip moved it to another commit. A Continue that git refused leaves it at
     * the same commit, and is a failure. Null otherwise.
     */
    private fun stoppedAt(action: GitWriteAction, run: GitWriteRun): VcsRebaseProgress? {
        val after = summary()?.takeIf { it.operation == VcsRepoOperation.REBASE } ?: return null
        val progress = after.rebase ?: VcsRebaseProgress(step = null, total = null, branch = after.branch, stoppedOid = null, subject = null, hasAutostash = false)
        val before = run.progressBefore
        val hasStopped = when (action) {
            GitWriteAction.REBASE -> true

            GitWriteAction.PULL -> run.pullMode == VcsPullMode.REBASE

            GitWriteAction.CONTINUE, GitWriteAction.SKIP -> before != null && after.rebase != null && (progress.step != before.step || progress.stoppedOid != before.stoppedOid)

            GitWriteAction.FETCH, GitWriteAction.SWITCH, GitWriteAction.CHECKOUT, GitWriteAction.STASH, GitWriteAction.APPLY_STASH, GitWriteAction.POP_STASH,
            GitWriteAction.DROP_STASH, GitWriteAction.COMMIT, GitWriteAction.PUSH, GitWriteAction.FORCE_PUSH, GitWriteAction.ABORT,
            GitWriteAction.MARK_RESOLVED, GitWriteAction.DISCARD, GitWriteAction.REMOVE, GitWriteAction.DELETE_BRANCH, GitWriteAction.RENAME_BRANCH,
            GitWriteAction.PUSH_TAG, GitWriteAction.DELETE_TAG, GitWriteAction.CREATE_TAG, GitWriteAction.CHERRY_PICK, GitWriteAction.REVERT,
            GitWriteAction.RESET,
            -> false
        }
        return progress.takeIf { hasStopped }
    }

    private companion object {
        private val log = logger<GitWriteCoordinator>()
    }
}
