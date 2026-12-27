/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsChangedFile

/**
 * Parses `diff -z --raw --numstat` output (also `diff-tree`): every raw record first, then every numstat record.
 *
 * ```
 * :100644 100644 <old id> <new id> M \0 path \0
 * :100644 100644 <old id> <new id> R087 \0 old \0 new \0
 * 3 \t 1 \t path \0
 * 2 \t 0 \t \0 old \0 new \0      (a rename or copy: the paths follow)
 * - \t - \t path \0               (binary)
 * ```
 *
 * A token's first character tells the two apart: raw records start with `:`, numstat records with a digit or `-`.
 * Paths are read by position only, so a path that starts with `:` is never taken for a record.
 */
internal object GitRawNumstatParser {
    private const val NUMSTAT_FIELDS = 3

    fun parse(output: String): List<VcsChangedFile> {
        val tokens = output.split('\u0000')
        val raws = mutableListOf<Raw>()
        val counts = HashMap<String, Pair<Int?, Int?>>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            i += when {
                token.isEmpty() -> 1
                token.startsWith(':') -> readRaw(tokens, i, raws) ?: break
                else -> readNumstat(tokens, i, counts) ?: break
            }
        }
        return raws.map { raw ->
            val (added, removed) = counts[raw.path] ?: (null to null)
            VcsChangedFile(raw.path, raw.previousPath, raw.change, added, removed)
        }
    }

    /** Adds the raw record at [start] to [raws]; returns the tokens it used, or null when the output ends inside it. */
    private fun readRaw(tokens: List<String>, start: Int, raws: MutableList<Raw>): Int? {
        val change = tokens[start].substringAfterLast(' ').firstOrNull() ?: return 1
        val hasTwoPaths = change == 'R' || change == 'C'
        val used = if (hasTwoPaths) 3 else 2
        if (start + used > tokens.size) return null
        raws += if (hasTwoPaths) Raw(tokens[start + 2], tokens[start + 1], change) else Raw(tokens[start + 1], null, change)
        return used
    }

    /** Adds the counts at [start] under the new path; returns the tokens it used, or null when the output ends inside it. */
    private fun readNumstat(tokens: List<String>, start: Int, counts: MutableMap<String, Pair<Int?, Int?>>): Int? {
        val fields = tokens[start].split('\t', limit = NUMSTAT_FIELDS)
        if (fields.size < NUMSTAT_FIELDS) return 1
        // A binary file has `-` counts, which become null.
        val added = fields[0].toIntOrNull()
        val removed = fields[1].toIntOrNull()
        if (fields[2].isNotEmpty()) {
            counts[fields[2]] = added to removed
            return 1
        }
        if (start + 3 > tokens.size) return null
        counts[tokens[start + 2]] = added to removed
        return 3
    }

    private data class Raw(val path: String, val previousPath: String?, val change: Char)
}
