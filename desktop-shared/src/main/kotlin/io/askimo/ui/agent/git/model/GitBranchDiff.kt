/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.vcs.VcsChangedFile
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import java.nio.file.Path

/** The commits the branch diff overview lists. */
internal const val GIT_BRANCH_DIFF_MAX_COMMITS = 50

/** The changed files the branch diff overview lists. */
internal const val GIT_BRANCH_DIFF_MAX_FILES = 200

/** The length of a short commit id in the Repository dialog and the branch diff. */
internal const val GIT_SHORT_ID_LENGTH = 7

/** Characters a shell word can hold without quotes. */
private val PLAIN_SHELL_WORD = Regex("[A-Za-z0-9._/@+-]+")

/** What Add Branch Diff to Agent takes from the dialog and the summary. */
internal data class GitBranchDiffContext(
    val workspaceRoot: Path,
    val repoRoot: Path,
    /** Short branch name; null when `HEAD` is detached. */
    val branch: String?,
    /** The compare target's short name, e.g. `origin/main`. */
    val targetName: String,
    /** The compare target's commit id. */
    val targetOid: String,
    /** Commits on `HEAD` that are not on the target; null when unknown. */
    val ahead: Int?,
)

/**
 * The attachment Add Branch Diff to Agent adds (R8, §5.5): an overview, then [patch]. The overview comes first, so the
 * agent keeps it when the prompt cuts the patch at 20,000 characters, and it starts with the command that shows the
 * whole diff. [commits] are newest first; when the summary did not count them, a commit past
 * [GIT_BRANCH_DIFF_MAX_COMMITS] tells that more exist. [files] are the files of the range, in git's order.
 */
internal fun gitBranchDiffAttachment(
    context: GitBranchDiffContext,
    range: GitRepoCompareRange,
    isIncludingUncommitted: Boolean,
    commits: List<VcsCommit>,
    files: List<VcsChangedFile>,
    patch: VcsCommitPatch.Text,
): AgentAttachment {
    val directory = gitRepoDirectory(context.workspaceRoot, context.repoRoot)
    val content = buildString {
        if (directory != ".") appendLine("Paths below are relative to $directory.")
        append("Full diff: git ")
        if (directory != ".") append("-C ").append(shellWord(directory)).append(' ')
        append("diff ").append(range.mergeBase)
        if (!isIncludingUncommitted) append(' ').append(range.head)
        appendLine()
        appendCommits(commits, context.ahead)
        appendFiles(files)
        appendLine()
        append(patch.patch)
    }
    val label = gitBranchDiffLabel(context, range, isIncludingUncommitted)
    return AgentAttachment.patch(directory, content, label).copy(isTruncated = patch.isTruncated)
}

/** For example `branch feature/x with uncommitted changes compared with origin/main, merge base e2ca617`. */
internal fun gitBranchDiffLabel(context: GitBranchDiffContext, range: GitRepoCompareRange, isIncludingUncommitted: Boolean): String = buildString {
    append(context.branch?.let { "branch $it" } ?: "detached HEAD ${range.head.take(GIT_SHORT_ID_LENGTH)}")
    if (isIncludingUncommitted) append(" with uncommitted changes")
    append(" compared with ").append(context.targetName)
    append(", merge base ").append(range.mergeBase.take(GIT_SHORT_ID_LENGTH))
}

/** [repoRoot] relative to [workspaceRoot] with `/` separators: `.` when they are the same, `..` when the repository is above. */
internal fun gitRepoDirectory(workspaceRoot: Path, repoRoot: Path): String {
    val workspace = workspaceRoot.toAbsolutePath().normalize()
    val repo = repoRoot.toAbsolutePath().normalize()
    // Paths on different Windows drives have no relative form.
    val relative = runCatching { workspace.relativize(repo) }.getOrNull() ?: return repo.toString().replace('\\', '/')
    return relative.joinToString("/").ifEmpty { "." }
}

private fun StringBuilder.appendCommits(commits: List<VcsCommit>, total: Int?) {
    if (commits.isEmpty()) {
        appendLine("Commits: none")
        return
    }
    appendLine(if (total != null) "Commits ($total, newest first):" else "Commits (newest first):")
    val shown = commits.take(GIT_BRANCH_DIFF_MAX_COMMITS)
    shown.forEach { appendLine("${it.id.take(GIT_SHORT_ID_LENGTH)} ${it.subject}") }
    appendMore(shown.size, total, hasMore = commits.size > shown.size)
}

private fun StringBuilder.appendFiles(files: List<VcsChangedFile>) {
    appendLine("Changed files (${files.size}, +${files.sumOf { it.added ?: 0 }} -${files.sumOf { it.removed ?: 0 }}):")
    val shown = files.take(GIT_BRANCH_DIFF_MAX_FILES)
    shown.forEach { file ->
        append(file.change).append(' ')
        file.previousPath?.let { append(it).append(" -> ") }
        append(file.path).append(' ')
        val added = file.added
        val removed = file.removed
        appendLine(if (added != null && removed != null) "+$added -$removed" else "binary")
    }
    appendMore(shown.size, files.size, hasMore = false)
}

/** `… and 12 more` when [total] is known, `… and more` when only [hasMore] is. */
private fun StringBuilder.appendMore(shown: Int, total: Int?, hasMore: Boolean) {
    when {
        total != null && total > shown -> appendLine("… and ${total - shown} more")
        total == null && hasMore -> appendLine("… and more")
    }
}

/** [text] as one POSIX shell word, in single quotes when it needs them. */
private fun shellWord(text: String): String = if (PLAIN_SHELL_WORD.matches(text)) text else "'" + text.replace("'", "'\\''") + "'"
