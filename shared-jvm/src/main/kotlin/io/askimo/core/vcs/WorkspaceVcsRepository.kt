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
     * Git ran and failed, or was stopped. [message] is the end of git's error output without progress lines.
     * [terminalCommand] runs the same command in a terminal opened at the repository root. It is made of fixed
     * arguments, object ids and checked names, quoted for POSIX shells, fish and PowerShell; null when a name has a
     * character that one of the terminal's shells, `cmd.exe` included, could read as syntax.
     */
    data class Failed(val message: String, val terminalCommand: String?) : VcsWriteResult

    /** Nothing changed, for [reason]. */
    data class Blocked(val reason: VcsWriteBlock) : VcsWriteResult
}

/** Why a write changed nothing. */
enum class VcsWriteBlock {
    /** Git integration is off, git is missing, or the provider closed. */
    UNAVAILABLE,

    /** `git check-ref-format` rejects a branch name, so git did not run. */
    INVALID_NAME,

    /** Git is older than 2.23, which added `git switch`. */
    GIT_TOO_OLD,

    /** There were no local changes to stash; git ran and saved nothing. */
    NOTHING_TO_STASH,

    /** `stash@{n}` is no longer the stash that was listed: another stash was saved or dropped since. Git did not run. */
    STASH_MOVED,
}

/** Where Switch Branch goes. */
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
     * Branch, upstream, base branch and counts for [repoRoot]. [savedBase] is a full ref name
     * (`refs/heads/…` or `refs/remotes/…`) chosen by the user; when it no longer exists the base is detected again
     * and [VcsSummaryNote.SAVED_BASE_MISSING] is set.
     */
    suspend fun summary(repoRoot: Path, savedBase: String? = null): VcsRepoResult<VcsRepoSummary>

    /** Local and remote-tracking branches, most recently committed first. Remote `HEAD` aliases are left out. */
    suspend fun branches(repoRoot: Path): VcsRepoResult<List<VcsBranch>>

    /**
     * Paths with uncommitted changes in the whole of [repoRoot], counted the way `git status` lists them: a path that
     * is both staged and changed again counts once, and an untracked folder counts once.
     */
    suspend fun uncommittedCount(repoRoot: Path): VcsRepoResult<Int>

    /**
     * The paths with uncommitted changes in the whole of [repoRoot], one entry per path in `git status`'s order: the
     * paths [uncommittedCount] counts.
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
     * The files that differ between commit [fromId] and commit [toId], or the working tree when [toId] is null, in
     * git's order and with renames detected. Untracked files are left out.
     */
    suspend fun rangeFiles(repoRoot: Path, fromId: String, toId: String?): VcsRepoResult<List<VcsChangedFile>>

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
     * caller stops git.
     */
    suspend fun fetch(repoRoot: Path): VcsWriteResult

    /**
     * `git switch` to [target]. Uncommitted changes go along; when one would be overwritten, git refuses and changes
     * nothing. Branch names are checked with `git check-ref-format` first ([VcsWriteBlock.INVALID_NAME]), and git
     * before 2.23 has no `switch` ([VcsWriteBlock.GIT_TOO_OLD]).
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
     * files and commits nothing. More paths than fit one command line need git 2.25.
     */
    suspend fun commit(repoRoot: Path, message: String, paths: List<String>, addFirst: List<String>): VcsWriteResult
}

/** Used when Git integration is off. */
object NoOpWorkspaceVcsRepository : WorkspaceVcsRepository {
    override suspend fun repoRootFor(path: Path): Path? = null

    override suspend fun summary(repoRoot: Path, savedBase: String?): VcsRepoResult<VcsRepoSummary> = VcsRepoResult.Unavailable

    override suspend fun branches(repoRoot: Path): VcsRepoResult<List<VcsBranch>> = VcsRepoResult.Unavailable

    override suspend fun uncommittedCount(repoRoot: Path): VcsRepoResult<Int> = VcsRepoResult.Unavailable

    override suspend fun worktreeStatus(repoRoot: Path): VcsRepoResult<List<VcsWorktreeEntry>> = VcsRepoResult.Unavailable

    override fun log(query: VcsLogQuery, skip: Int, limit: Int): Flow<VcsLogEvent> = flowOf(VcsLogEvent.End(VcsHistoryEnd.UNAVAILABLE, null))

    override suspend fun commitFiles(repoRoot: Path, commitId: String, parentId: String?, folder: String?): VcsRepoResult<List<VcsChangedFile>> = VcsRepoResult.Unavailable

    override suspend fun rangeFiles(repoRoot: Path, fromId: String, toId: String?): VcsRepoResult<List<VcsChangedFile>> = VcsRepoResult.Unavailable

    override suspend fun rangePatch(repoRoot: Path, from: VcsDiffSide, to: VcsDiffSide, paths: List<String>, limits: GitDiffConfig): VcsCommitPatch = VcsCommitPatch.Unavailable

    override suspend fun fetch(repoRoot: Path): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun switchBranch(repoRoot: Path, target: VcsSwitchTarget): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun stashes(repoRoot: Path): VcsRepoResult<List<VcsStash>> = VcsRepoResult.Unavailable

    override suspend fun stash(repoRoot: Path, command: VcsStashCommand): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

    override suspend fun commit(repoRoot: Path, message: String, paths: List<String>, addFirst: List<String>): VcsWriteResult = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)
}
