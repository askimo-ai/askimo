/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs

import io.askimo.core.config.GitDiffConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.nio.file.Path

/** A Git reference resolved to a commit, e.g. `origin/main` for `refs/remotes/origin/main`. */
data class VcsRef(val shortName: String, val fullName: String, val oid: String)

/** A multi-step Git operation waiting for the user. Write actions stay disabled while one is in progress. */
enum class VcsRepoOperation { MERGE, REBASE, CHERRY_PICK, REVERT, BISECT }

/**
 * Where a rebase in progress stands, read from the files git keeps in the git dir. A field is null when its file is
 * missing or cannot be read.
 */
data class VcsRebaseProgress(
    /** The step git stopped at, from 1. */
    val step: Int?,
    val total: Int?,
    /** Short name of the branch being rebased; null when the rebase started on a detached `HEAD`. */
    val branch: String?,
    /** The commit git was replaying when it stopped. */
    val stoppedOid: String?,
    /** The first line of that commit's message. */
    val subject: String?,
    /** Git put the uncommitted changes aside (`--autostash`) and restores them when the rebase ends. */
    val hasAutostash: Boolean,
    /** `git am` is applying patches, which uses the same folder; its steps are not a rebase's. */
    val isApplyingPatches: Boolean = false,
)

/** A step that finishes or leaves a rebase, a merge or a cherry-pick in progress. */
enum class VcsOperationStep {
    /** Commits the resolved changes and goes on; no editor opens, so each commit keeps its message. */
    CONTINUE,

    /** Leaves the commit that stopped the rebase or the cherry-pick out. A merge has no such step. */
    SKIP,

    /** Puts the branch back where it was before the operation started. */
    ABORT,
}

/** Something the summary could not do as asked; shown next to it. */
enum class VcsSummaryNote {
    /** The saved base branch no longer exists, so the detected one is used. */
    SAVED_BASE_MISSING,

    /** The branch has an upstream in its config, but the remote branch is gone. */
    UPSTREAM_GONE,

    /** `HEAD` and the target share no commit: unrelated history, or a shallow clone. */
    NO_MERGE_BASE,

    /** Counting commits took longer than the command timeout. */
    COUNT_TIMED_OUT,

    /** Git failed while counting commits; the counts are unknown. */
    COUNT_FAILED,
}

/** What the branch is compared with: the base branch, or its upstream when the branch is the base. */
data class VcsCompareTarget(
    val ref: VcsRef,
    val source: Source,
    /** The newest commit shared by `HEAD` and [ref]; null when there is none or `HEAD` has no commits. */
    val mergeBase: String?,
    /** Commits on `HEAD` that are not on [ref]; null when unknown. */
    val ahead: Int?,
    /** Commits on [ref] that are not on `HEAD`; null when unknown. */
    val behind: Int?,
) {
    enum class Source {
        /** Chosen by the user and saved for this repository. */
        SAVED,

        /** The remote's default branch (`refs/remotes/<remote>/HEAD`). */
        REMOTE_HEAD,

        /** The first of `<remote>/main`, `<remote>/master`, `main`, `master` that exists. */
        GUESSED,

        /** The branch is the base branch, so it is compared with its upstream. */
        UPSTREAM,
    }
}

/** One repository at a glance, for the Repository dialog's header. */
data class VcsRepoSummary(
    /** In file-tree form, like [VcsRepoInfo.root]. */
    val repoRoot: Path,
    /** Short branch name; null when `HEAD` is detached. */
    val branch: String?,
    /** Null before the first commit. */
    val headOid: String?,
    val upstream: VcsRef?,
    /** Null when there is no [upstream]. */
    val aheadOfUpstream: Int?,
    val behindUpstream: Int?,
    /** Null when no base branch was found, or the branch is the base and has no upstream. */
    val target: VcsCompareTarget?,
    val operation: VcsRepoOperation?,
    /** When `FETCH_HEAD` was last written; null when the repository was never fetched. */
    val lastFetchMillis: Long?,
    val stashCount: Int,
    val notes: Set<VcsSummaryNote> = emptySet(),
    /** The base branch detection finds when no base is saved; null when none of the candidates exists. */
    val detectedBase: VcsRef? = null,
    /** Where the rebase stands when [operation] is [VcsRepoOperation.REBASE] and git's files could be found. */
    val rebase: VcsRebaseProgress? = null,
) {
    val isOnBase: Boolean get() = target?.source == VcsCompareTarget.Source.UPSTREAM
}

/** A local or remote-tracking branch, for the base picker and Switch Branch. */
data class VcsBranch(
    val ref: VcsRef,
    val isRemote: Boolean,
    /** Short upstream name of a local branch, e.g. `origin/main`. */
    val upstream: String?,
    /** Against [upstream]; null without one or when it is gone. */
    val ahead: Int?,
    val behind: Int?,
    /** Seconds since the epoch. */
    val committerTime: Long,
    val subject: String,
    val isCurrent: Boolean,
)

/** A tag that resolves to a commit, with annotated tags peeled to their commit. */
data class VcsTag(
    val name: String,
    val fullName: String,
    val oid: String,
)

/** One entry of `git stash list`. */
data class VcsStash(
    /** The `n` of `stash@{n}`: 0 is the newest. It changes when a stash is saved or dropped. */
    val index: Int,
    /** The stash commit's full object id; it tells whether `stash@{n}` is still this stash. */
    val oid: String,
    /** Git's description, e.g. `On main: message`, or `WIP on main: 1a2b3c4 subject` without a message. */
    val message: String,
    /** When it was saved, in seconds since the epoch. */
    val time: Long,
    /**
     * The commit the stash was saved on, its first parent; the stash's tracked changes are its diff against it. Null when
     * git did not report a well-formed id.
     */
    val parentOid: String? = null,
)

/**
 * Commits reachable from [include] but not from [exclude], like `git log <include> ^<exclude>`. Both are commit ids
 * the summary resolved, so a branch that moves while the list loads cannot change it.
 */
data class VcsLogQuery(
    val repoRoot: Path,
    val include: String,
    /** Null lists the whole history of [include]. */
    val exclude: String?,
    /** Repository-relative, with `/` separators: only commits that changed something in it. Null for the whole repository. */
    val folder: String?,
)

sealed interface VcsLogEvent {
    /** A batch of commits, newest first; their [VcsCommit.path] is the query's folder, or empty. [nextSkip] continues after the last one. */
    data class Commits(val commits: List<VcsCommit>, val nextSkip: Int) : VcsLogEvent

    /** The last event of a stream. [nextSkip] is where Load more or Retry continues; null when [reason] is final. */
    data class End(val reason: VcsHistoryEnd, val nextSkip: Int?) : VcsLogEvent
}

/** One file a commit changed. Paths are repository-relative with `/` separators. */
data class VcsChangedFile(
    val path: String,
    /** The path before a rename or copy. */
    val previousPath: String?,
    /** Git's status letter: `A`, `M`, `D`, `R`, `C` or `T`. */
    val change: Char,
    /** Lines added; null for a binary file. */
    val added: Int?,
    /** Lines removed; null for a binary file. */
    val removed: Int?,
)

/** One side of a range diff. */
sealed interface VcsDiffSide {
    /** The files of commit [id], a full object id. */
    data class Commit(val id: String) : VcsDiffSide

    /** The staged files: what the next commit would contain. */
    data object Index : VcsDiffSide

    /** The tracked files on disk. Untracked files are left out. */
    data object WorkingTree : VcsDiffSide

    /** No files: the old side of [Index] and [WorkingTree] on a branch without commits. */
    data object Empty : VcsDiffSide
}

/**
 * One path with uncommitted changes, as `git status` lists it. The path is repository-relative with `/` separators.
 * [index] and [worktree] are git's two status letters, `.` when unchanged: the staged file compared with `HEAD`, and
 * the file on disk compared with the staged one. For a conflict they are the two sides (`U`, `A` or `D`); for an
 * untracked path both are `?`.
 */
data class VcsWorktreeEntry(
    val path: String,
    /** The path before a rename or copy. */
    val previousPath: String?,
    val index: Char,
    val worktree: Char,
    /** The single status the file tree shows for [path]. */
    val status: VcsFileStatus,
    /** An untracked folder, listed once instead of its files. */
    val isDirectory: Boolean = false,
)

sealed interface VcsRepoResult<out T> {
    data class Ok<T>(val value: T) : VcsRepoResult<T>

    /** Git ran and failed; [message] is git's error with a hint. */
    data class Failed(val message: String) : VcsRepoResult<Nothing>

    /** Git integration is off, git is missing, or the provider closed. */
    data object Unavailable : VcsRepoResult<Nothing>
}

/** The result of a Git command that changes the repository. */
sealed interface VcsWriteResult {
    /** Git finished. [message] is its report without progress lines, when it printed one. */
    data class Done(val message: String? = null) : VcsWriteResult

    /**
     * Git ran and failed, or was stopped. [message] is the end of git's error output without progress lines, then
     * [stopReason]. [terminalCommand] runs the same command in a terminal opened at the repository root. It is made of
     * fixed arguments, object ids and checked names, quoted for POSIX shells, fish and PowerShell; null when a name has
     * a character that one of the terminal's shells, `cmd.exe` included, could read as syntax. [stopReason] says why
     * git was stopped or could not run, such as a timeout; null when git exited by itself with an error.
     */
    data class Failed(val message: String, val terminalCommand: String?, val stopReason: String? = null) : VcsWriteResult

    /** Nothing changed, for [reason]. */
    data class Blocked(val reason: VcsWriteBlock) : VcsWriteResult
}

/**
 * A line that git printed while a write ran, on stdout or stderr, as it arrived. [isRedrawn] when git ended it with a
 * `\r` alone to draw it again, as its progress lines do (`Receiving objects:  45% (9/20)`): the next line replaces it.
 */
data class VcsOutputLine(val text: String, val isRedrawn: Boolean = false)

/** Why a write changed nothing. */
enum class VcsWriteBlock {
    /** Git integration is off, git is missing, or the provider closed. */
    UNAVAILABLE,

    /** `git check-ref-format` rejects a branch name, so git did not run. */
    INVALID_NAME,

    /** Git is older than 2.23, which added `git switch`. */
    GIT_TOO_OLD,

    /** Git is older than 2.23, which added `git restore`, so Discard Changes cannot run. */
    GIT_TOO_OLD_FOR_RESTORE,

    /** There were no local changes to stash; git ran and saved nothing. */
    NOTHING_TO_STASH,

    /** `stash@{n}` is no longer the stash that was listed: another stash was saved or dropped since. Git did not run. */
    STASH_MOVED,

    /**
     * No rebase, merge or cherry-pick that has this step is in progress: it was finished in a terminal meanwhile, or a
     * merge was asked to skip. Git did not run.
     */
    NO_OPERATION,
}

/** How [WorkspaceVcsRepository.pull] brings in the upstream's commits. */
enum class VcsPullMode {
    /** Only when the branch has no commits of its own; never makes a commit or a conflict. */
    FAST_FORWARD_ONLY,

    /** A merge commit, with git's message, when both sides have new commits; a fast-forward otherwise. */
    MERGE,

    /** The branch's own commits move on top of the upstream's. */
    REBASE,
}

/** How [WorkspaceVcsRepository.reset] treats the index and the working tree when it moves the branch. */
enum class VcsResetMode {
    /** Only the branch moves; the changes of the commits it leaves stay staged (`--soft`). */
    SOFT,

    /** The branch and the index move, so the changes of the commits it leaves stay in the working tree, unstaged (`--mixed`). */
    MIXED,

    /** The branch, the index and the tracked files all go to the commit; uncommitted changes to tracked files are lost (`--hard`). */
    HARD,
}

/** Where `git switch` goes: a branch, a new branch, or a commit with a detached `HEAD`. */
sealed interface VcsSwitchTarget {
    /** An existing local branch, by its short name. */
    data class Local(val name: String) : VcsSwitchTarget

    /**
     * A remote-tracking branch, by its full name (`refs/remotes/origin/feature`): git creates the local branch
     * `feature` that tracks it, and switches to it. The full name cannot be mistaken for a local branch or a tag.
     */
    data class Remote(val fullName: String) : VcsSwitchTarget

    /** A new local branch [name] at commit [startOid], a full object id. */
    data class New(val name: String, val startOid: String) : VcsSwitchTarget

    /** The commit [oid], a full object id, with `HEAD` detached at it: `git switch --detach`. */
    data class Detached(val oid: String) : VcsSwitchTarget
}

/**
 * A stash write. [Apply], [Pop] and [Drop] name a [VcsStash] from [WorkspaceVcsRepository.stashes]; when `stash@{n}`
 * is no longer that stash, git does not run and the result is [VcsWriteBlock.STASH_MOVED].
 */
sealed interface VcsStashCommand {
    /** Saves the uncommitted changes, with the untracked files when [shouldIncludeUntracked], in a new stash. */
    data class Push(val message: String? = null, val shouldIncludeUntracked: Boolean = true) : VcsStashCommand

    /** Restores [stash]'s changes, untracked files included, and keeps the stash. */
    data class Apply(val stash: VcsStash) : VcsStashCommand

    /** Restores [stash]'s changes and drops it; git keeps it when the changes conflict. */
    data class Pop(val stash: VcsStash) : VcsStashCommand

    /** Deletes [stash] without restoring it. */
    data class Drop(val stash: VcsStash) : VcsStashCommand
}

/**
 * Repository-level Git reads for the Repository dialog. Each call runs git on a low-priority background
 * thread and can be cancelled. Repository roots are in file-tree form (see [repoRootFor]).
 */
interface WorkspaceVcsRepository {
    /** The deepest repository containing [path], or null when it is outside every repository or the workspace. */
    suspend fun repoRootFor(path: Path): Path?

    /**
     * The workspace's repositories, sorted by path, in file-tree form: the one the workspace is or sits inside, else
     * those up to three folders below it. Repositories inside another one, ignored folders such as `node_modules` and
     * symbolic links are left out.
     */
    suspend fun repoRoots(): List<Path>

    /**
     * Branch, upstream, base branch and counts for [repoRoot]. [savedBase] is a full ref name
     * (`refs/heads/…` or `refs/remotes/…`) chosen by the user; when it no longer exists the base is detected again
     * and [VcsSummaryNote.SAVED_BASE_MISSING] is set.
     */
    suspend fun summary(repoRoot: Path, savedBase: String? = null): VcsRepoResult<VcsRepoSummary>

    /** Local and remote-tracking branches, most recently committed first. Remote `HEAD` aliases are left out. */
    suspend fun branches(repoRoot: Path): VcsRepoResult<List<VcsBranch>>

    /** Tags that resolve to commits, sorted by ref name. */
    suspend fun tags(repoRoot: Path): VcsRepoResult<List<VcsTag>>

    /**
     * Paths with uncommitted changes in the whole of [repoRoot], counted the way `git status --untracked-files=all`
     * lists them: a path that is both staged and changed again counts once, and each untracked file counts once.
     */
    suspend fun uncommittedCount(repoRoot: Path): VcsRepoResult<Int>

    /**
     * The paths with uncommitted changes in the whole of [repoRoot], one entry per path in
     * `git status --untracked-files=all`'s order: the paths [uncommittedCount] counts.
     */
    suspend fun worktreeStatus(repoRoot: Path): VcsRepoResult<List<VcsWorktreeEntry>>

    /**
     * The commits of [query], newest first and in `git log`'s order, merges included. Cold flow: commits arrive in
     * batches while git runs, and cancelling the collector stops git. Leaves out the first [skip] commits and ends
     * with [VcsLogEvent.End] after [limit] commits at most.
     */
    fun log(query: VcsLogQuery, skip: Int = 0, limit: Int = WorkspaceVcsStatusProvider.DEFAULT_HISTORY_LIMIT): Flow<VcsLogEvent>

    /**
     * The files [commitId] changed compared with [parentId], or with nothing for a root commit, in git's order and
     * with renames detected. [folder] (repository-relative) limits the list to that folder.
     */
    suspend fun commitFiles(repoRoot: Path, commitId: String, parentId: String?, folder: String? = null): VcsRepoResult<List<VcsChangedFile>>

    /**
     * The files that differ between [from] and [to], in git's order and with renames detected, each with its added and
     * removed lines. The pairs git compares are [rangePatch]'s; any other pair is [VcsRepoResult.Unavailable].
     * Untracked files are left out.
     */
    suspend fun rangeFiles(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide): VcsRepoResult<List<VcsChangedFile>>

    /**
     * The unified patch from [from] to [to] for [paths] (repository-relative; give both paths of a rename), or for
     * every file when [paths] is empty. Git compares a commit with a commit, the [VcsDiffSide.Index] or the
     * [VcsDiffSide.WorkingTree]; the index with the working tree; and [VcsDiffSide.Empty] with the index or the working
     * tree. Any other pair is [VcsCommitPatch.Unavailable]. The patch is cut at [limits], as for
     * [WorkspaceVcsStatusProvider.commitPatch].
     */
    suspend fun rangePatch(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide, paths: List<String>, limits: GitDiffConfig): VcsCommitPatch

    /**
     * `git fetch --prune` from the remote the current branch tracks (`origin` when it tracks none), without
     * submodules. It changes only remote-tracking branches and `FETCH_HEAD`, never the working tree. Nothing prompts:
     * SSH runs in batch mode unless the user set their own SSH command. Writes run one at a time; cancelling the
     * caller stops git. [onOutput] gets each line that git prints, its progress included, as it arrives, on git's
     * reading threads.
     */
    suspend fun fetch(repoRoot: Path, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * `git switch` to [target]. Uncommitted changes go along; when one would be overwritten, git refuses and changes
     * nothing. Branch names are checked with `git check-ref-format` first ([VcsWriteBlock.INVALID_NAME]), a start point
     * or commit that is not a full object id does not run ([VcsWriteBlock.UNAVAILABLE]), and git before 2.23 has no
     * `switch` ([VcsWriteBlock.GIT_TOO_OLD]).
     */
    suspend fun switchBranch(repoRoot: Path, target: VcsSwitchTarget): VcsWriteResult

    /** The stashes of [repoRoot], newest first: `git stash list`. */
    suspend fun stashes(repoRoot: Path): VcsRepoResult<List<VcsStash>>

    /**
     * Runs a stash [command]. [VcsStashCommand.Push] saves the uncommitted changes in a new stash and leaves the
     * working tree clean; with no changes to save it returns [VcsWriteBlock.NOTHING_TO_STASH]. Apply and Pop merge the
     * stash into the working tree: when its changes conflict, git leaves conflict markers, keeps the stash and fails.
     */
    suspend fun stash(repoRoot: Path, command: VcsStashCommand): VcsWriteResult

    /**
     * Commits [paths] (repository-relative; give both paths of a rename) as they are in the working tree, and nothing
     * else: `git commit --only`, so other staged changes stay staged. [addFirst], the untracked paths among [paths],
     * are added first, and stay staged when the commit then fails. [message] is used as written, `#` lines included.
     * No editor opens, and the commit hooks run; cancelling the caller stops them, and git then removes its lock
     * files and commits nothing. More paths than fit one command line need git 2.25. [onOutput] gets each line that
     * `git add` and `git commit` print, the hooks' output included, as it arrives, on git's reading threads.
     */
    suspend fun commit(repoRoot: Path, message: String, paths: List<String>, addFirst: List<String>, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * Pushes the current branch: `git push` when it has an upstream, which follows the user's push settings; else
     * `git push --set-upstream origin HEAD`, which publishes it on `origin` under the same name and tracks it. On a
     * detached `HEAD`, git refuses. Nothing prompts, as for [fetch], and the `pre-push` hook runs; cancelling the
     * caller stops git. [onOutput] gets each line that git prints, its progress included, as it arrives, on git's
     * reading threads.
     *
     * With [force] and an upstream, `--force-with-lease`, plus `--force-if-includes` on git 2.30 and later: the
     * remote branch is replaced, unless it has commits the remote-tracking branch does not know, or that were fetched
     * but are not in the local branch. Never a plain `--force`. [force] without an upstream is ignored.
     */
    suspend fun push(repoRoot: Path, force: Boolean = false, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * What a plain `git pull` would do on the current branch, from the user's Git settings: `pull.ff=only` is
     * [VcsPullMode.FAST_FORWARD_ONLY] whatever the rebase settings say; then `branch.<name>.rebase`, else `pull.rebase`,
     * where `true`, `merges` or `interactive` is [VcsPullMode.REBASE] and `false` is [VcsPullMode.MERGE]; then any other
     * `pull.ff` is [VcsPullMode.MERGE]. Null when none of them is set.
     */
    suspend fun pullMode(repoRoot: Path): VcsRepoResult<VcsPullMode?>

    /**
     * `git pull` from the current branch's upstream in [mode], without submodules. The mode is always given, so the
     * user's own pull settings cannot change it. Uncommitted changes stay in place, and git refuses and changes nothing
     * when one would be overwritten; a rebase refuses with any, unless [autostash] (Rebase only) puts them aside first
     * and restores them when the rebase ends, even after it stopped and was continued. Merge and Rebase may stop on a
     * conflict, which leaves the operation in progress. No editor opens and nothing prompts, as for [fetch]; cancelling
     * the caller stops git. [onOutput] gets each line that git prints, its progress included, as it arrives, on git's
     * reading threads.
     */
    suspend fun pull(repoRoot: Path, mode: VcsPullMode, autostash: Boolean = false, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * Rebases [branch], or the current branch when it is null, onto the commit [ontoOid]: `git rebase --autostash`.
     * With [branch], git checks it out first. The uncommitted changes are put aside and restored when the rebase ends;
     * when they do not restore cleanly, git keeps them in the stash list and leaves the conflicts. No editor opens, so
     * commits keep their messages. A conflict stops the rebase, which stays in progress, and the result is a failure.
     * [branch] must be a local branch that `git check-ref-format --branch` accepts ([VcsWriteBlock.INVALID_NAME]).
     * [onOutput] gets each line that git prints as it arrives, on git's reading threads.
     */
    suspend fun rebase(repoRoot: Path, ontoOid: String, branch: String? = null, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * Applies the changes of the commit [commitOid] on top of `HEAD`: `git cherry-pick`. By default they become a new
     * commit with the commit's author and message. [recordOrigin] adds a "(cherry picked from commit …)" line to that
     * message (`-x`). [noCommit] leaves the changes in the index and the working tree instead, without a commit
     * (`-n`); [recordOrigin] is then ignored. No editor opens and nothing prompts, so the message stays as it was.
     * Git changes nothing when an uncommitted change is in the way, and refuses a merge commit, which needs a mainline
     * parent. A conflict stops a pick that commits, which stays in progress, and the result is a failure; with
     * [noCommit] the conflicts are left in the working tree and nothing stays in progress. A commit whose changes
     * `HEAD` already has stops the same way, to be skipped. [commitOid] must be a full object id, else git does not run
     * ([VcsWriteBlock.UNAVAILABLE]). [onOutput] gets each line that git prints as it arrives, on git's reading threads.
     */
    suspend fun cherryPick(
        repoRoot: Path,
        commitOid: String,
        recordOrigin: Boolean = false,
        noCommit: Boolean = false,
        onOutput: (VcsOutputLine) -> Unit = {},
    ): VcsWriteResult

    /**
     * Undoes the changes of the commit [commitOid] on top of `HEAD`: `git revert`. By default they become a new commit
     * whose message is `Revert "<subject>"` with the commit's ID. [noCommit] leaves the undone changes in the index and
     * the working tree instead, without a commit (`--no-commit`). No editor opens and nothing prompts. Git changes
     * nothing when an uncommitted change is in the way, and refuses a merge commit, which needs a mainline parent, and
     * a commit whose changes are undone already. A conflict stops a revert that commits, which stays in progress, and
     * the result is a failure; with [noCommit] the conflicts are left in the working tree and nothing stays in
     * progress, and neither does it after a clean one. [commitOid] must be a full object id, else git does not run
     * ([VcsWriteBlock.UNAVAILABLE]). [onOutput] gets each line that git prints as it arrives, on git's reading threads.
     */
    suspend fun revert(
        repoRoot: Path,
        commitOid: String,
        noCommit: Boolean = false,
        onOutput: (VcsOutputLine) -> Unit = {},
    ): VcsWriteResult

    /**
     * Moves the checked-out branch to the commit [commitOid], which may be before `HEAD`, after it or on another
     * branch: `git reset` with [mode]. The commits the branch leaves stay in the reflog, and `ORIG_HEAD` keeps the old
     * tip. [VcsResetMode.HARD] makes the index and the tracked files match the commit too, so uncommitted changes to
     * them are lost; untracked files stay. Git refuses a soft reset in the middle of a merge. On a detached `HEAD` git
     * moves `HEAD` itself, which callers should not offer. [commitOid] must be a full object id, else git does not run
     * ([VcsWriteBlock.UNAVAILABLE]). [onOutput] gets each line that git prints as it arrives, on git's reading threads.
     */
    suspend fun reset(repoRoot: Path, commitOid: String, mode: VcsResetMode, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * Runs [step] on the rebase, merge, cherry-pick or revert in progress: `git rebase --continue`, `--skip` or
     * `--abort`, `git merge --continue` or `--abort`, or `git cherry-pick` or `git revert` with `--continue`, `--skip`
     * or `--abort`. Continue opens no editor, so the commit keeps its message. Without one of them in progress, or for
     * a merge's skip, git does not run ([VcsWriteBlock.NO_OPERATION]).
     */
    suspend fun operationStep(repoRoot: Path, step: VcsOperationStep, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * Marks conflicted [paths] (repository-relative) resolved: `git add`, which records the file as it is in the working
     * tree, or its deletion when it is gone.
     */
    suspend fun markResolved(repoRoot: Path, paths: List<String>): VcsWriteResult

    /**
     * Puts the file at [paths] (repository-relative; give both paths of a rename) back as it is in `HEAD`, in the index
     * and in the working tree: `git restore --source=HEAD --staged --worktree`, so its staged and unstaged changes are
     * both lost. A path that `HEAD` does not have, such as the new name of a rename, is removed from both. Needs
     * git 2.23 ([VcsWriteBlock.GIT_TOO_OLD_FOR_RESTORE]).
     */
    suspend fun discardChanges(repoRoot: Path, paths: List<String>): VcsWriteResult

    /**
     * Deletes [path] (repository-relative) from the disk, a folder with everything in it, without following symbolic
     * links. When the index has the file but `HEAD` does not, as for a staged new file or the new name of a
     * rename, `git add` then drops it from the index, so that the next commit does not add it back. A file that `HEAD`
     * has stays in the index, and its deletion shows as an unstaged change.
     */
    suspend fun removePath(repoRoot: Path, path: String): VcsWriteResult

    /**
     * Deletes the local branch [name] with `git branch -D`, even when its commits are on no other branch. Git refuses,
     * changing nothing, while the branch is checked out here or in another worktree. [name] must be a name that
     * `git check-ref-format --branch` accepts ([VcsWriteBlock.INVALID_NAME]).
     */
    suspend fun deleteBranch(repoRoot: Path, name: String): VcsWriteResult

    /**
     * Renames the local branch [oldName] to [newName] with `git branch -m`. The checked-out branch can be renamed, and
     * an upstream stays set. Git refuses, changing nothing, when [newName] is a branch already or [oldName] is not one.
     * Nothing changes on a remote. Both names must be names that `git check-ref-format --branch` accepts
     * ([VcsWriteBlock.INVALID_NAME]).
     */
    suspend fun renameBranch(repoRoot: Path, oldName: String, newName: String): VcsWriteResult

    /**
     * Deletes, on its remote, the branch that the remote-tracking branch [ref] (`refs/remotes/<remote>/<name>`) follows:
     * `git push --delete --force-with-lease=<name>:<ref's id> <remote> <name>`. Git refuses when the remote
     * branch is no longer at [ref]'s commit, because someone pushed to it since the last fetch, and when it is already
     * gone; on success it removes [ref] too. Nothing prompts, as for [fetch], and the `pre-push` hook runs. A [ref] that
     * is not under `refs/remotes/<remote>/` of a configured remote is [VcsWriteBlock.INVALID_NAME]. [onOutput] gets each
     * line that git prints as it arrives, on git's reading threads.
     */
    suspend fun deleteRemoteBranch(repoRoot: Path, ref: VcsRef, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * The remote that tag actions use: the checked-out branch's remote (`branch.<name>.remote`), else `origin`, else
     * the first remote by name; null when the repository has none.
     */
    suspend fun tagRemote(repoRoot: Path): VcsRepoResult<String?>

    /**
     * Pushes the tag [name] to [remote]: `git push <remote> refs/tags/<name>`, never forced, so git refuses when the
     * remote has the tag at another commit. Nothing prompts, as for [fetch], and the `pre-push` hook runs. A [name]
     * that is not a valid tag name, or a [remote] that is not configured, is [VcsWriteBlock.INVALID_NAME]. [onOutput]
     * gets each line that git prints as it arrives, on git's reading threads.
     */
    suspend fun pushTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult

    /**
     * Creates the tag [name] at the commit [commitOid]: a lightweight tag, `git tag <name> <commitOid>`, or an annotated
     * one, `git tag -a <name> -m <message> <commitOid>`, when [message] is not blank. The tag stays local; [pushTag]
     * publishes it. A [name] that is not a valid tag name is [VcsWriteBlock.INVALID_NAME], and a [commitOid] that is not
     * a full object id [VcsWriteBlock.UNAVAILABLE]; a name already taken is git's to refuse.
     */
    suspend fun createTag(repoRoot: Path, name: String, commitOid: String, message: String? = null): VcsWriteResult

    /** Deletes the local tag [name]: `git tag -d <name>`. An invalid [name] is [VcsWriteBlock.INVALID_NAME]. */
    suspend fun deleteTag(repoRoot: Path, name: String): VcsWriteResult

    /**
     * Deletes the tag [name] on [remote]: `git push --delete <remote> refs/tags/<name>`. A tag that is already
     * gone there only gets a warning, since the ref is given in full. Validated, prompted and reported like [pushTag].
     */
    suspend fun deleteRemoteTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult
}

/** Used when Git integration is off. */
object NoOpWorkspaceVcsRepository : WorkspaceVcsRepository {
    override suspend fun repoRootFor(path: Path): Path? = null

    override suspend fun repoRoots(): List<Path> = emptyList()

    override suspend fun summary(repoRoot: Path, savedBase: String?): VcsRepoResult<VcsRepoSummary> = VcsRepoResult.Unavailable

    override suspend fun branches(repoRoot: Path): VcsRepoResult<List<VcsBranch>> = VcsRepoResult.Unavailable

    override suspend fun tags(repoRoot: Path): VcsRepoResult<List<VcsTag>> = VcsRepoResult.Unavailable

    override suspend fun uncommittedCount(repoRoot: Path): VcsRepoResult<Int> = VcsRepoResult.Unavailable

    override suspend fun worktreeStatus(repoRoot: Path): VcsRepoResult<List<VcsWorktreeEntry>> = VcsRepoResult.Unavailable

    override fun log(query: VcsLogQuery, skip: Int, limit: Int): Flow<VcsLogEvent> = flowOf(VcsLogEvent.End(VcsHistoryEnd.UNAVAILABLE, null))

    override suspend fun commitFiles(repoRoot: Path, commitId: String, parentId: String?, folder: String?): VcsRepoResult<List<VcsChangedFile>> = VcsRepoResult.Unavailable

    override suspend fun rangeFiles(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide): VcsRepoResult<List<VcsChangedFile>> = VcsRepoResult.Unavailable

    override suspend fun rangePatch(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide, paths: List<String>, limits: GitDiffConfig): VcsCommitPatch = VcsCommitPatch.Unavailable

    override suspend fun fetch(repoRoot: Path, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun switchBranch(repoRoot: Path, target: VcsSwitchTarget): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun stashes(repoRoot: Path): VcsRepoResult<List<VcsStash>> = VcsRepoResult.Unavailable

    override suspend fun stash(repoRoot: Path, command: VcsStashCommand): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun commit(repoRoot: Path, message: String, paths: List<String>, addFirst: List<String>, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun push(repoRoot: Path, force: Boolean, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun pullMode(repoRoot: Path): VcsRepoResult<VcsPullMode?> = VcsRepoResult.Unavailable

    override suspend fun pull(repoRoot: Path, mode: VcsPullMode, autostash: Boolean, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun rebase(repoRoot: Path, ontoOid: String, branch: String?, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun cherryPick(repoRoot: Path, commitOid: String, recordOrigin: Boolean, noCommit: Boolean, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun revert(repoRoot: Path, commitOid: String, noCommit: Boolean, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun reset(repoRoot: Path, commitOid: String, mode: VcsResetMode, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun operationStep(repoRoot: Path, step: VcsOperationStep, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun markResolved(repoRoot: Path, paths: List<String>): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun discardChanges(repoRoot: Path, paths: List<String>): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun removePath(repoRoot: Path, path: String): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun deleteBranch(repoRoot: Path, name: String): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun renameBranch(repoRoot: Path, oldName: String, newName: String): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun deleteRemoteBranch(repoRoot: Path, ref: VcsRef, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun tagRemote(repoRoot: Path): VcsRepoResult<String?> = VcsRepoResult.Unavailable

    override suspend fun pushTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun createTag(repoRoot: Path, name: String, commitOid: String, message: String?): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun deleteTag(repoRoot: Path, name: String): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun deleteRemoteTag(repoRoot: Path, remote: String, name: String, onOutput: (VcsOutputLine) -> Unit): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)
}
