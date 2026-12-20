/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsFileStatus

/** One changed path, relative to the repository root, using `/` separators. */
internal data class GitStatusEntry(
    val path: String,
    val status: VcsFileStatus,
    val isDirectory: Boolean = false,
)

internal data class GitStatusParseResult(
    val headOid: String? = null,
    val branch: String? = null,
    val ahead: Int = 0,
    val behind: Int = 0,
    val entries: List<GitStatusEntry> = emptyList(),
)

/**
 * Parses `git status --porcelain=v2 -z --branch` output.
 *
 * Records are NUL-terminated. A rename record (`2 …`) is followed by an extra record holding
 * the original path, which is skipped. Ignored entries (`!`) are not requested and are dropped.
 */
internal object GitPorcelainV2Parser {
    private const val ORDINARY_FIELDS = 9
    private const val RENAME_FIELDS = 10
    private const val UNMERGED_FIELDS = 11

    fun parse(output: String): GitStatusParseResult {
        var headOid: String? = null
        var branch: String? = null
        var ahead = 0
        var behind = 0
        val entries = mutableListOf<GitStatusEntry>()
        val records = output.split('\u0000')
        var index = 0
        while (index < records.size) {
            val record = records[index++]
            if (record.isEmpty()) continue
            when (record[0]) {
                '#' -> when {
                    record.startsWith("# branch.oid ") -> {
                        headOid = record.removePrefix("# branch.oid ").takeUnless { it == "(initial)" }
                    }

                    record.startsWith("# branch.head ") -> {
                        branch = record.removePrefix("# branch.head ").takeUnless { it == "(detached)" }
                    }

                    record.startsWith("# branch.ab ") -> {
                        record.removePrefix("# branch.ab ").split(' ').forEach { part ->
                            when {
                                part.startsWith('+') -> ahead = part.drop(1).toIntOrNull() ?: 0
                                part.startsWith('-') -> behind = part.drop(1).toIntOrNull() ?: 0
                            }
                        }
                    }
                }

                '1' -> record.split(' ', limit = ORDINARY_FIELDS).takeIf { it.size == ORDINARY_FIELDS }?.let {
                    entries += GitStatusEntry(it.last(), statusFromXy(it[1]))
                }

                '2' -> {
                    record.split(' ', limit = RENAME_FIELDS).takeIf { it.size == RENAME_FIELDS }?.let {
                        entries += GitStatusEntry(it.last(), VcsFileStatus.RENAMED)
                    }
                    index++ // original path record
                }

                'u' -> record.split(' ', limit = UNMERGED_FIELDS).takeIf { it.size == UNMERGED_FIELDS }?.let {
                    entries += GitStatusEntry(it.last(), VcsFileStatus.CONFLICTED)
                }

                '?' -> {
                    val path = record.removePrefix("? ")
                    entries += GitStatusEntry(path.removeSuffix("/"), VcsFileStatus.UNTRACKED, isDirectory = path.endsWith('/'))
                }
            }
        }
        return GitStatusParseResult(headOid, branch, ahead, behind, entries)
    }

    /** Maps the two-letter index/worktree code to a single tree status. */
    internal fun statusFromXy(xy: String): VcsFileStatus {
        val x = xy.getOrElse(0) { '.' }
        val y = xy.getOrElse(1) { '.' }
        return when {
            x == 'D' || y == 'D' -> VcsFileStatus.DELETED
            x == 'A' -> VcsFileStatus.ADDED
            x == 'R' || x == 'C' -> VcsFileStatus.RENAMED
            else -> VcsFileStatus.MODIFIED
        }
    }
}
