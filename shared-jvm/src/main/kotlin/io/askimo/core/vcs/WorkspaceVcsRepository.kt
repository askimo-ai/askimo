/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs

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

sealed interface VcsRepoResult<out T> {
    data class Ok<T>(val value: T) : VcsRepoResult<T>

    /** Git ran and failed; [message] is git's error with a hint. */
    data class Failed(val message: String) : VcsRepoResult<Nothing>

    /** Git integration is off, git is missing, or the provider closed. */
    data object Unavailable : VcsRepoResult<Nothing>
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
}

/** Used when Git integration is off. */
object NoOpWorkspaceVcsRepository : WorkspaceVcsRepository {
    override suspend fun repoRootFor(path: Path): Path? = null

    override suspend fun summary(repoRoot: Path, savedBase: String?): VcsRepoResult<VcsRepoSummary> = VcsRepoResult.Unavailable

    override suspend fun branches(repoRoot: Path): VcsRepoResult<List<VcsBranch>> = VcsRepoResult.Unavailable
}
