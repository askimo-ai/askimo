/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsTag

/** What the Repository dialog's History column shows, picked in its Branches column. */
internal sealed interface GitRepoBranchSelection {
    /** The checked-out branch, or the detached `HEAD`: its uncommitted changes, its changes since the base, and its commits. */
    data object Head : GitRepoBranchSelection

    /** Another branch, local or remote: its commits. It is only viewed; double-clicking it switches to it. */
    data class Branch(val branch: VcsBranch) : GitRepoBranchSelection

    /** A tag: its target commit and its history. */
    data class Tag(val tag: VcsTag) : GitRepoBranchSelection

    /** A stash: its changes, like a commit's, with Apply, Pop and Drop. */
    data class Stash(val stash: VcsStash) : GitRepoBranchSelection
}

/** The item of the checked-out branch that the Files and Diff columns show. */
internal enum class GitRepoHistoryItem {
    /** The uncommitted changes, grouped like `git status`. */
    UNCOMMITTED,

    /** The changes since the merge base with the base branch, like `git diff <merge base> HEAD`. */
    SINCE_BASE,

    /** The commit selected in the list. */
    COMMIT,

    /** A commit of the upstream's that the branch does not have, selected in the "Only on <upstream>" group. */
    UPSTREAM_ONLY,
}

/**
 * Which outer column of the Repository dialog is open: the diff, with the branches collapsed to a strip, or the
 * branches, with the diff collapsed. One of them is always collapsed, so the middle columns keep their room.
 */
internal enum class GitRepoColumnFocus {
    DIFF,
    BRANCHES,
}

/**
 * The Repository dialog's browser: what the Branches column selected, which item of the checked-out branch is shown,
 * the History column's filters, whether its "Only on <upstream>" group is open, and which outer column is open.
 * [hasFolder] says whether the dialog was opened for a folder, which "Only <folder>" filters the commits to. Opened
 * from a `Git ▸` menu item, it starts on that item: [AgentGitRepoView.COMMITS] the commits that are not on the base,
 * [AgentGitRepoView.COMPARE] the changes since the base, [AgentGitRepoView.CHANGES] the uncommitted changes, and
 * [AgentGitRepoView.HISTORY] the commits; without a view, it picks the uncommitted changes when there are some and the
 * commits otherwise. It opens with the branches open and the diff collapsed until a file is chosen; Compare and
 * Changes, opened to look at changes, open on the diff.
 */
@Stable
internal class GitRepoBrowserState(view: AgentGitRepoView?, hasFolder: Boolean) {
    var selection by mutableStateOf<GitRepoBranchSelection>(GitRepoBranchSelection.Head)

    /** The item chosen in the History column; null until one is, so [shownItem] picks one. */
    var item by mutableStateOf(
        when (view) {
            null -> null
            AgentGitRepoView.COMMITS, AgentGitRepoView.HISTORY -> GitRepoHistoryItem.COMMIT
            AgentGitRepoView.COMPARE -> GitRepoHistoryItem.SINCE_BASE
            AgentGitRepoView.CHANGES -> GitRepoHistoryItem.UNCOMMITTED
        },
    )

    /** "Not on <base>" as chosen: on for Commits, off for History, and null until toggled otherwise, so [isNotOnBase] picks. */
    private var isNotOnBaseChosen by mutableStateOf(
        when (view) {
            AgentGitRepoView.COMMITS -> true
            AgentGitRepoView.HISTORY -> false
            null, AgentGitRepoView.COMPARE, AgentGitRepoView.CHANGES -> null
        },
    )

    /** Whether the "Only on <upstream>" group above the checked-out branch's commits is open; closed when the dialog opens. */
    var isUpstreamOnlyOpen by mutableStateOf(false)
        private set

    /** Whether the commits are only those that changed the dialog's folder; only while it has one. */
    var isFolderOnly by mutableStateOf(hasFolder)

    var focus by mutableStateOf(
        if (view == AgentGitRepoView.COMPARE || view == AgentGitRepoView.CHANGES) GitRepoColumnFocus.DIFF else GitRepoColumnFocus.BRANCHES,
    )

    /**
     * Whether the checked-out branch's commits of [summary] leave out those on the base, like `git log <base>..HEAD`.
     * Until it is chosen, it is on unless the base is the branch's own upstream, where it would leave out the same
     * commits the ↑ marks show.
     */
    fun isNotOnBase(summary: VcsRepoSummary): Boolean = isNotOnBaseChosen ?: !summary.isOnBase

    fun toggleNotOnBase(summary: VcsRepoSummary) {
        isNotOnBaseChosen = !isNotOnBase(summary)
    }

    /** Opens or closes the "Only on <upstream>" group; closing it while one of its commits is shown shows the branch's commits. */
    fun toggleUpstreamOnly() {
        isUpstreamOnlyOpen = !isUpstreamOnlyOpen
        if (!isUpstreamOnlyOpen && item == GitRepoHistoryItem.UPSTREAM_ONLY) item = GitRepoHistoryItem.COMMIT
    }

    /** Shows the checked-out branch's commits with the "Only on <upstream>" group open, from the upstream's diverged note. */
    fun showUpstreamOnly() {
        selection = GitRepoBranchSelection.Head
        item = GitRepoHistoryItem.COMMIT
        isUpstreamOnlyOpen = true
    }

    /**
     * The item the Files and Diff columns show for the checked-out branch, whose `HEAD` is [head] and whose uncommitted
     * path count is [uncommitted]. Before the first commit there are only uncommitted changes. Without a choice, it is
     * the uncommitted changes, or the commits once the count says there are none. An upstream's commit shows only while
     * [hasUpstreamOnly] says the group is there and it is open; otherwise the branch's commits show.
     */
    fun shownItem(head: String?, uncommitted: VcsRepoResult<Int>?, hasUpstreamOnly: Boolean): GitRepoHistoryItem = when {
        head == null -> GitRepoHistoryItem.UNCOMMITTED
        item == GitRepoHistoryItem.UPSTREAM_ONLY && !(hasUpstreamOnly && isUpstreamOnlyOpen) -> GitRepoHistoryItem.COMMIT
        else -> item ?: if ((uncommitted as? VcsRepoResult.Ok)?.value == 0) GitRepoHistoryItem.COMMIT else GitRepoHistoryItem.UNCOMMITTED
    }

    /**
     * Shows the checked-out branch's uncommitted changes with the diff open, after a write left conflicts in the working
     * tree, so the Conflicts group shows.
     */
    fun showUncommitted() {
        selection = GitRepoBranchSelection.Head
        item = GitRepoHistoryItem.UNCOMMITTED
        focus = GitRepoColumnFocus.DIFF
    }

    /**
     * Keeps the selection in step with the loaded [branches], [tags] and [stashes]: a selection takes its reloaded
     * entry, and the checked-out branch is shown again when the selected branch is gone or has become current, or the
     * selected tag or stash is gone. A list that is not loaded changes nothing.
     */
    fun settle(
        branches: VcsRepoResult<List<VcsBranch>>?,
        tags: VcsRepoResult<List<VcsTag>>?,
        stashes: VcsRepoResult<List<VcsStash>>?,
    ) {
        when (val current = selection) {
            GitRepoBranchSelection.Head -> Unit

            is GitRepoBranchSelection.Branch -> {
                val list = (branches as? VcsRepoResult.Ok)?.value ?: return
                val fresh = list.firstOrNull { it.ref.fullName == current.branch.ref.fullName && !it.isCurrent }
                selection = fresh?.let(GitRepoBranchSelection::Branch) ?: GitRepoBranchSelection.Head
            }

            is GitRepoBranchSelection.Tag -> {
                val list = (tags as? VcsRepoResult.Ok)?.value ?: return
                selection = list.firstOrNull { it.fullName == current.tag.fullName }
                    ?.let(GitRepoBranchSelection::Tag) ?: GitRepoBranchSelection.Head
            }

            is GitRepoBranchSelection.Stash -> {
                val list = (stashes as? VcsRepoResult.Ok)?.value ?: return
                selection = list.firstOrNull { it.oid == current.stash.oid }?.let(GitRepoBranchSelection::Stash) ?: GitRepoBranchSelection.Head
            }
        }
    }
}

/**
 * How many commits the checked-out branch's upstream has that the branch does not, as of the last fetch: the count of
 * the "Only on <upstream>" group in History. 0 without an upstream, before the first commit, or while it is unknown.
 */
internal fun VcsRepoSummary.upstreamOnlyCount(): Int = if (headOid != null && upstream != null) behindUpstream ?: 0 else 0

/**
 * [this] stash as a commit for a [GitRepoLogState]: its changes are those of its tracked files against the commit it
 * was saved on. Untracked files are in a third parent, which this leaves out.
 */
internal fun VcsStash.asCommit(): VcsCommit = VcsCommit(
    id = oid,
    parentIds = listOfNotNull(parentOid),
    author = "",
    authorEmail = "",
    authorTime = time,
    subject = message,
    body = "",
    path = "",
)
