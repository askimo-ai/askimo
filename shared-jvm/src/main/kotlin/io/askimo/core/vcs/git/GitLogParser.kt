/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

/** One changed path from `--name-status -z`. [oldPath] is set for renames (`R###`) and copies (`C###`). */
internal data class GitNameStatus(val status: String, val path: String, val oldPath: String? = null) {
    val isAdded: Boolean get() = status.startsWith('A')
    val isRenameOrCopy: Boolean get() = status.startsWith('R') || status.startsWith('C')
}

internal data class GitLogEntry(
    val id: String,
    val parentIds: List<String>,
    val author: String,
    val authorEmail: String,
    val authorTime: Long,
    val subject: String,
    val body: String,
    val changes: List<GitNameStatus>,
)

/**
 * Parses `git log -z --name-status --format=`[FORMAT] output. Each record starts with `0x1E`; header fields are
 * separated by `0x1F`, and the field list ends with a `0x1F` followed by the `--name-status -z` block:
 *
 * ```
 * 1E <id> 1F <parents> 1F <author> 1F <email> 1F <time> 1F <subject> 1F <body> 1F \0 \n M \0 path \0 R100 \0 old \0 new \0
 * ```
 */
internal object GitLogParser {
    const val RECORD_SEPARATOR: Byte = 0x1E
    const val FIELD_SEPARATOR: Byte = 0x1F
    const val FORMAT = "--format=%x1e%H%x1f%P%x1f%aN%x1f%aE%x1f%at%x1f%s%x1f%b%x1f"

    private const val RS = RECORD_SEPARATOR.toInt().toChar()
    private const val FS = FIELD_SEPARATOR.toInt().toChar()
    private const val HEADER_FIELDS = 6
    private const val TRUNCATED_MARKER = "…"

    /** All records in [output]. Malformed records are skipped. */
    fun parse(output: String): List<GitLogEntry> = output.split(RS).mapNotNull { record -> record.takeIf { it.isNotBlank() }?.let { parseRecord(it) } }

    /**
     * One record, without its leading separator. When [truncated], the body was cut (see
     * [GitCommandRunner.streamRecords]) and ends with "…". Returns null when the header fields are incomplete.
     */
    fun parseRecord(record: String, truncated: Boolean = false): GitLogEntry? {
        val separators = ArrayList<Int>(HEADER_FIELDS + 1)
        var index = record.indexOf(FS)
        while (index >= 0 && separators.size < HEADER_FIELDS) {
            separators += index
            index = record.indexOf(FS, index + 1)
        }
        if (separators.size < HEADER_FIELDS) return null
        val field = { i: Int -> record.substring(if (i == 0) 0 else separators[i - 1] + 1, separators[i]) }
        val id = field(0).trim()
        if (id.isEmpty()) return null
        val bodyStart = separators[HEADER_FIELDS - 1] + 1
        val lastSeparator = record.lastIndexOf(FS)
        val hasTail = lastSeparator >= bodyStart
        val body = record.substring(bodyStart, if (hasTail) lastSeparator else record.length).trimEnd()
        return GitLogEntry(
            id = id,
            parentIds = field(1).split(' ').filter { it.isNotBlank() },
            author = field(2),
            authorEmail = field(3),
            authorTime = field(4).trim().toLongOrNull() ?: 0L,
            subject = field(5),
            body = if (truncated) body + TRUNCATED_MARKER else body,
            changes = if (hasTail) parseNameStatus(record.substring(lastSeparator + 1)) else emptyList(),
        )
    }

    /** Parses a `--name-status -z` block: `status \0 path \0`, or `R100 \0 old \0 new \0`. */
    fun parseNameStatus(block: String): List<GitNameStatus> {
        val tokens = block.split('\u0000').map { it.trim('\n', '\r') }.filter { it.isNotEmpty() }
        val changes = mutableListOf<GitNameStatus>()
        var i = 0
        while (i < tokens.size) {
            val status = tokens[i]
            val isRenameOrCopy = status.startsWith('R') || status.startsWith('C')
            val needed = if (isRenameOrCopy) 2 else 1
            if (i + needed >= tokens.size) break
            changes += if (isRenameOrCopy) {
                GitNameStatus(status, path = tokens[i + 2], oldPath = tokens[i + 1])
            } else {
                GitNameStatus(status, path = tokens[i + 1])
            }
            i += needed + 1
        }
        return changes
    }
}
