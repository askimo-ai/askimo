/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

private val hunkHeaderPattern = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

private const val CUT_LINE_SUFFIX = "…"

internal enum class GitDiffLineKind { HEADER, HUNK, CONTEXT, ADDED, REMOVED, NOTE }

/**
 * One patch line. For code lines [text] has its ` `, `+` or `-` marker removed; [hunk] is -1 before
 * the first hunk. [oldLine] and [newLine] are 1-based line numbers in the old and new file, set
 * only for the sides the line belongs to.
 */
internal data class GitDiffLine(
    val kind: GitDiffLineKind,
    val text: String,
    val hunk: Int,
    val oldLine: Int? = null,
    val newLine: Int? = null,
)

/** True when [patch] is git's note for a binary change, which has no lines to show. */
internal fun isBinaryGitPatch(patch: String): Boolean = patch.lineSequence().any { it == "GIT binary patch" || isBinaryFilesLine(it) }

private fun isBinaryFilesLine(line: String): Boolean = line.startsWith("Binary files ") && line.endsWith(" differ")

/**
 * Splits a unified [patch] into display lines. The line counts in each `@@` header decide where a
 * hunk ends, so a removed line such as `--- x` is not mistaken for a file header. Everything
 * outside a hunk, including `git diff-tree` headers such as `rename from` or `Binary files … differ`,
 * is a [GitDiffLineKind.HEADER]. Lines longer than [maxLineChars] are cut and end with "…".
 */
internal fun parseGitDiffLines(patch: String, maxLineChars: Int = Int.MAX_VALUE): List<GitDiffLine> {
    if (patch.isEmpty()) return emptyList()
    var hunk = -1
    var oldLeft = 0
    var newLeft = 0
    var oldNumber = 0
    var newNumber = 0
    return patch.removeSuffix("\n").split('\n').map { raw ->
        val line = raw.removeSuffix("\r")
        val isInHunk = oldLeft > 0 || newLeft > 0
        when {
            isInHunk && (line.isEmpty() || line[0] == ' ') -> {
                oldLeft = (oldLeft - 1).coerceAtLeast(0)
                newLeft = (newLeft - 1).coerceAtLeast(0)
                GitDiffLine(GitDiffLineKind.CONTEXT, line.drop(1), hunk, oldNumber++, newNumber++)
            }

            oldLeft > 0 && line[0] == '-' -> {
                oldLeft--
                GitDiffLine(GitDiffLineKind.REMOVED, line.drop(1), hunk, oldLine = oldNumber++)
            }

            newLeft > 0 && line[0] == '+' -> {
                newLeft--
                GitDiffLine(GitDiffLineKind.ADDED, line.drop(1), hunk, newLine = newNumber++)
            }

            line.startsWith("\\") -> GitDiffLine(GitDiffLineKind.NOTE, line, hunk)

            else -> {
                val header = hunkHeaderPattern.find(line)
                if (header != null) {
                    hunk++
                    oldNumber = header.groupValues[1].toInt()
                    oldLeft = header.hunkLength(2)
                    newNumber = header.groupValues[3].toInt()
                    newLeft = header.hunkLength(4)
                    GitDiffLine(GitDiffLineKind.HUNK, line, hunk)
                } else {
                    oldLeft = 0
                    newLeft = 0
                    GitDiffLine(GitDiffLineKind.HEADER, line, hunk)
                }
            }
        }.cutTo(maxLineChars)
    }
}

private fun GitDiffLine.cutTo(maxChars: Int): GitDiffLine = if (text.length > maxChars) copy(text = text.cutTo(maxChars)) else this

private fun MatchResult.hunkLength(group: Int): Int = groups[group]?.run { value.toIntOrNull() } ?: 1

private fun String.cutTo(maxChars: Int): String = if (length > maxChars) take(maxChars) + CUT_LINE_SUFFIX else this
