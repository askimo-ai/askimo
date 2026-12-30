/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsWorktreeEntry

/** What Compare shows: the changes from [mergeBase] to [head], both full commit ids. */
internal data class GitRepoCompareRange(val mergeBase: String, val head: String)

/** Why Add Branch Diff to Agent added nothing. */
internal enum class GitBranchDiffProblem { LIMIT_REACHED, FAILED }

/** The groups of the Changes view, in the order it lists them, like `git status`. */
internal enum class GitChangeGroup { CONFLICTS, STAGED, UNSTAGED, UNTRACKED }

/**
 * A row of the Changes view: [entry] as [group] sees it. A file with staged and unstaged changes has a row in each of
 * the two groups, each with its own letter and diff.
 */
internal data class GitChangeRow(val group: GitChangeGroup, val entry: VcsWorktreeEntry) {
    val path: String get() = entry.path

    /** This group's letter: the staged change for Staged, the unstaged one otherwise. */
    private val change: Char
        get() = if (group == GitChangeGroup.STAGED) entry.index else entry.worktree

    /** The path before a rename or copy in this group. A staged rename's unstaged edit has none. */
    val previousPath: String?
        get() = entry.previousPath?.takeIf { change == 'R' || change == 'C' }

    /** The paths of this row's diff: both sides of a rename. */
    val paths: List<String> get() = listOfNotNull(previousPath, path)

    /** The status of the row's badge. */
    val status: VcsFileStatus
        get() = when (group) {
            GitChangeGroup.CONFLICTS -> VcsFileStatus.CONFLICTED

            GitChangeGroup.UNTRACKED -> VcsFileStatus.UNTRACKED

            GitChangeGroup.STAGED, GitChangeGroup.UNSTAGED -> when (change) {
                'A', 'C' -> VcsFileStatus.ADDED
                'D' -> VcsFileStatus.DELETED
                'R' -> VcsFileStatus.RENAMED
                else -> VcsFileStatus.MODIFIED
            }
        }

    /**
     * Whether the file is on disk. A folder is not a file, and a file deleted in the index or the working tree is gone;
     * `git rm --cached` lists a file that is still on disk again as untracked. A conflict keeps a file unless both
     * sides deleted it.
     */
    val canOpen: Boolean
        get() = when {
            entry.isDirectory -> false
            group == GitChangeGroup.CONFLICTS -> !(entry.index == 'D' && entry.worktree == 'D')
            else -> entry.index != 'D' && entry.worktree != 'D'
        }

    /**
     * Whether some commit has the file, for Show File History: false for an untracked path and for a new file, which
     * only the index has. A rename has the history of the name before it.
     */
    val hasHistory: Boolean
        get() = previousPath != null || (group != GitChangeGroup.UNTRACKED && status != VcsFileStatus.ADDED)

    /**
     * The paths that Discard Changes puts back as they are in `HEAD`: the file, and the path before a rename,
     * from either of its rows. Null for a file `HEAD` does not have (a new file, a copy, or one added with
     * `git add -N`), for an untracked path, and for a conflict, which Mark Resolved handles.
     */
    val discardPaths: List<String>?
        get() = when {
            group == GitChangeGroup.CONFLICTS || group == GitChangeGroup.UNTRACKED -> null
            entry.index == 'A' || entry.index == 'C' || entry.worktree == 'A' -> null
            else -> listOfNotNull(entry.previousPath, entry.path).distinct()
        }

    /**
     * Whether the index has [path] and `HEAD` does not: a staged new file, or the new name of a rename or copy, from
     * either of its rows. Remove then also takes it out of the index, even when the file is already gone.
     */
    val isStagedNew: Boolean
        get() = group != GitChangeGroup.CONFLICTS && group != GitChangeGroup.UNTRACKED && entry.index in STAGED_NEW_CHANGES
}

private const val STAGED_NEW_CHANGES = "ARC"

/** The Changes view's rows for [entries]: Conflicts, Staged, Not staged, then Untracked, each in git's path order. */
internal fun gitChangeRows(entries: List<VcsWorktreeEntry>): List<GitChangeRow> = entries.flatMap { entry ->
    when {
        entry.status == VcsFileStatus.CONFLICTED -> listOf(GitChangeRow(GitChangeGroup.CONFLICTS, entry))

        entry.status == VcsFileStatus.UNTRACKED -> listOf(GitChangeRow(GitChangeGroup.UNTRACKED, entry))

        else -> listOfNotNull(
            GitChangeRow(GitChangeGroup.STAGED, entry).takeIf { entry.index != UNCHANGED },
            GitChangeRow(GitChangeGroup.UNSTAGED, entry).takeIf { entry.worktree != UNCHANGED },
        )
    }
}.sortedBy { it.group.ordinal }

/** Git's status letter for a side without changes. */
private const val UNCHANGED = '.'
