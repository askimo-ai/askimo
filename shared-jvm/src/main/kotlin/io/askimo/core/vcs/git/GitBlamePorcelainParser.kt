/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsBlameLine

internal object GitBlamePorcelainParser {
    private val headerPattern = Regex("^([0-9a-f]{40}|[0-9a-f]{64}) (\\d+) (\\d+)(?: \\d+)?$")

    fun parse(output: String): List<VcsBlameLine> {
        val source = output.lineSequence().iterator()
        val lines = mutableListOf<VcsBlameLine>()
        while (source.hasNext()) {
            val header = source.next()
            if (header.isEmpty()) continue
            val match = headerPattern.matchEntire(header)
                ?: throw IllegalArgumentException("Invalid git blame porcelain header")
            val rawCommitId = match.groupValues[1]
            val lineNumber = match.groupValues[3].toInt()
            var author = ""
            var authorTime = 0L
            var summary = ""

            var foundContent = false
            while (source.hasNext()) {
                val metadata = source.next()
                if (metadata.startsWith('\t')) {
                    foundContent = true
                    break
                }
                val separator = metadata.indexOf(' ')
                if (separator <= 0) continue
                val value = metadata.substring(separator + 1)
                when (metadata.substring(0, separator)) {
                    "author" -> author = value
                    "author-time" -> authorTime = value.toLongOrNull() ?: 0L
                    "summary" -> summary = value
                }
            }
            if (!foundContent) throw IllegalArgumentException("Missing git blame porcelain content")

            val uncommitted = rawCommitId.all { it == '0' }
            lines += VcsBlameLine(
                lineNumber = lineNumber,
                commitId = rawCommitId.takeUnless { uncommitted },
                author = if (uncommitted) "Not Committed Yet" else author,
                authorTime = authorTime,
                summary = summary,
                uncommitted = uncommitted,
            )
        }
        return lines
    }
}
