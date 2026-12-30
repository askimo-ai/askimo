/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.util.Platform
import java.nio.file.Path

internal val GIT_COMMIT_ID = Regex("(?:[0-9a-f]{40}|[0-9a-f]{64})")

internal fun gitShowCommand(commitId: String): String {
    require(GIT_COMMIT_ID.matches(commitId)) { "Not a commit id: $commitId" }
    return "git show --format=fuller $commitId"
}

internal fun gitFileHistoryCommand(
    fileName: String,
    isWindows: Boolean = Platform.isWindows,
): String {
    val quotedFileName = if (isWindows) {
        "'${fileName.replace("'", "''")}'"
    } else {
        "'${fileName.replace("'", "'\\''")}'"
    }
    return "git log --follow --stat --format=fuller -- $quotedFileName"
}

/**
 * [folder] relative to [repoRoot] with `/` separators, as git takes it, or null for the whole repository: no folder,
 * the root itself, or a folder outside it.
 */
internal fun gitRepoFolder(repoRoot: Path, folder: Path?): String? {
    val root = repoRoot.toAbsolutePath().normalize()
    val path = (folder ?: return null).toAbsolutePath().normalize()
    if (path == root || !path.startsWith(root)) return null
    return root.relativize(path).joinToString("/")
}

/**
 * `git log` of the commits on the current branch since its merge base with the compare target, or
 * null unless `HEAD` and the merge base are both known, well-formed commit ids.
 */
internal fun gitBranchLogCommand(summary: VcsRepoSummary): String? {
    val head = summary.headOid ?: return null
    val mergeBase = summary.target?.mergeBase ?: return null
    if (!GIT_COMMIT_ID.matches(head) || !GIT_COMMIT_ID.matches(mergeBase)) return null
    return "git log --oneline --decorate $mergeBase..HEAD"
}

/**
 * `git rebase -i` of the checked-out branch onto the commit [id], putting uncommitted changes aside until it
 * ends; null unless [id] is a well-formed commit id, so the command has no name in it to quote.
 */
internal fun gitInteractiveRebaseCommand(id: String): String? = if (GIT_COMMIT_ID.matches(id)) "git rebase -i --autostash $id" else null

/** The title of the terminal that shows the branch log of [summary]: its branch, or its short `HEAD` id when detached. */
internal fun gitBranchLogLabel(summary: VcsRepoSummary): String = summary.branch ?: summary.headOid.orEmpty().take(GIT_SHORT_ID_LENGTH)

internal const val GIT_REMOTE_REF_PREFIX = "refs/remotes/"

/** Characters that no Git ref name may contain, besides control characters (`git check-ref-format`). */
private const val GIT_REF_FORBIDDEN_CHARS = " ~^:?*[\\"

/**
 * The branches Switch Branch lists: the local ones, and the remote ones that no local branch tracks and whose local
 * name is free, so `switch --track` can create it. Keeps the order of [branches].
 */
internal fun gitSwitchBranches(branches: List<VcsBranch>): List<VcsBranch> {
    val locals = branches.filterNot { it.isRemote }
    val localNames = locals.mapTo(HashSet()) { it.ref.shortName }
    val upstreams = locals.mapNotNullTo(HashSet()) { it.upstream }
    return branches.filter { branch ->
        !branch.isRemote || (gitTrackingBranchName(branch.ref.fullName) !in localNames && branch.ref.shortName !in upstreams)
    }
}

/** The local branch `switch --track` creates for the remote branch [fullName]: `refs/remotes/origin/a/b` → `a/b`. */
internal fun gitTrackingBranchName(fullName: String): String = fullName.removePrefix(GIT_REMOTE_REF_PREFIX).substringAfter('/')

/**
 * What Delete Branch offers from one branch's menu: the [local] branch and the [remote] branch it tracks, each
 * null when there is none to delete. [isFromRemote] when the menu was the remote branch's. [localUpstream] is [local]'s
 * upstream while the branch list has it.
 */
internal data class GitBranchDeletion(
    val local: VcsBranch?,
    val remote: VcsBranch?,
    val isFromRemote: Boolean,
    val localUpstream: String?,
) {
    /** The name of the branch whose menu opened it. */
    val name: String get() = (if (isFromRemote) remote else local)?.run { ref.shortName }.orEmpty()

    /**
     * What `git branch -d` checks [local] against: its upstream, unless it is gone or [isRemoteDeleted] deletes it
     * first, else [head], the checked-out branch or commit.
     */
    fun mergeTarget(isRemoteDeleted: Boolean, head: String): String = localUpstream?.takeUnless { upstream -> isRemoteDeleted && upstream == remote?.run { ref.shortName } } ?: head
}

/**
 * Delete Branch's branches from [branch]'s menu, out of [branches]: a local branch and its upstream when the list
 * has it, or a remote branch and the first local branch that tracks it and is not checked out.
 */
internal fun gitBranchDeletion(branch: VcsBranch, branches: List<VcsBranch>): GitBranchDeletion {
    val local = if (branch.isRemote) branches.firstOrNull { !it.isRemote && !it.isCurrent && it.upstream == branch.ref.shortName } else branch
    val remote = if (branch.isRemote) branch else branch.upstream?.let { upstream -> branches.firstOrNull { it.isRemote && it.ref.shortName == upstream } }
    val localUpstream = local?.upstream?.takeIf { upstream -> branches.any { it.ref.shortName == upstream } }
    return GitBranchDeletion(local, remote, isFromRemote = branch.isRemote, localUpstream)
}

/** "↑2 ↓1": the counts against the upstream that are not zero; null when both are zero or unknown. */
internal fun gitSwitchBranchDetail(branch: VcsBranch): String? = listOfNotNull(
    branch.ahead?.takeIf { it > 0 }?.let { "↑$it" },
    branch.behind?.takeIf { it > 0 }?.let { "↓$it" },
).joinToString(" ").ifEmpty { null }

/**
 * Whether [name] is a valid new branch name, by the rules of `git check-ref-format --branch`, and not `@`, which git
 * accepts but which also names `HEAD`. Git checks the name again before it creates the branch.
 */
internal fun isValidGitBranchName(name: String): Boolean = when {
    name.isEmpty() || name.startsWith('-') || name == "HEAD" || name == "@" -> false
    ".." in name || "@{" in name || "//" in name -> false
    name.startsWith('/') || name.endsWith('/') || name.endsWith('.') -> false
    name.any { it < ' ' || it == '\u007F' || it in GIT_REF_FORBIDDEN_CHARS } -> false
    else -> name.split('/').none { it.startsWith('.') || it.endsWith(".lock") }
}
