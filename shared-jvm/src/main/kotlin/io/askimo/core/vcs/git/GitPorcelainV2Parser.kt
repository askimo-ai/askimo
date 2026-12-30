/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsWorktreeEntry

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
 * Parses `git status --porcelain=v2 -z` output, with or without `--branch` headers.
 *
 * Records are NUL-terminated. A rename record (`2 …`) is followed by an extra record holding
 * the original path. Ignored entries (`!`) are not requested and are dropped.
 */
internal object GitPorcelainV2Parser {
    private const val ORDINARY_FIELDS = 9
    private const val RENAME_FIELDS = 10
    private const val UNMERGED_FIELDS = 11
    private const val UNCHANGED = '.'
    private const val UNTRACKED = '?'

    fun parse(output: String): GitStatusParseResult {
        var headOid: String? = null
        var branch: String? = null
        var ahead = 0
        var behind = 0
        val entries = mutableListOf<GitStatusEntry>()
        forEachRecord(
            output,
            onHeader = { record ->
                when {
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
            },
            onEntry = { entries += GitStatusEntry(it.path, it.status, it.isDirectory) },
        )
        return GitStatusParseResult(headOid, branch, ahead, behind, entries)
    }

    /** Every entry with both status letters and the original path of a rename or copy, in git's order. */
    fun parseDetailed(output: String): List<VcsWorktreeEntry> {
        val entries = mutableListOf<VcsWorktreeEntry>()
        forEachRecord(output, onHeader = {}, onEntry = { entries += it })
        return entries
    }

    private inline fun forEachRecord(output: String, onHeader: (String) -> Unit, onEntry: (VcsWorktreeEntry) -> Unit) {
        val records = output.split('\u0000')
        var index = 0
        while (index < records.size) {
            val record = records[index++]
            if (record.isEmpty()) continue
            when (record[0]) {
                '#' -> onHeader(record)

                '1' -> record.split(' ', limit = ORDINARY_FIELDS).takeIf { it.size == ORDINARY_FIELDS }?.let {
                    onEntry(entry(it.last(), previousPath = null, xy = it[1], status = statusFromXy(it[1])))
                }

                '2' -> {
                    val previousPath = records.getOrNull(index++)?.takeIf { it.isNotEmpty() }
                    record.split(' ', limit = RENAME_FIELDS).takeIf { it.size == RENAME_FIELDS }?.let {
                        onEntry(entry(it.last(), previousPath, xy = it[1], status = VcsFileStatus.RENAMED))
                    }
                }

                'u' -> record.split(' ', limit = UNMERGED_FIELDS).takeIf { it.size == UNMERGED_FIELDS }?.let {
                    onEntry(entry(it.last(), previousPath = null, xy = it[1], status = VcsFileStatus.CONFLICTED))
                }

                '?' -> {
                    val path = record.removePrefix("? ")
                    onEntry(VcsWorktreeEntry(path.removeSuffix("/"), null, UNTRACKED, UNTRACKED, VcsFileStatus.UNTRACKED, isDirectory = path.endsWith('/')))
                }
            }
        }
    }

    private fun entry(path: String, previousPath: String?, xy: String, status: VcsFileStatus) = VcsWorktreeEntry(
        path = path,
        previousPath = previousPath,
        index = xy.getOrElse(0) { UNCHANGED },
        worktree = xy.getOrElse(1) { UNCHANGED },
        status = status,
    )

    /** Maps the two-letter index/worktree code to a single tree status. */
    internal fun statusFromXy(xy: String): VcsFileStatus {
        val x = xy.getOrElse(0) { UNCHANGED }
        val y = xy.getOrElse(1) { UNCHANGED }
        return when {
            x == 'D' || y == 'D' -> VcsFileStatus.DELETED
            x == 'A' -> VcsFileStatus.ADDED
            x == 'R' || x == 'C' -> VcsFileStatus.RENAMED
            else -> VcsFileStatus.MODIFIED
        }
    }
}
