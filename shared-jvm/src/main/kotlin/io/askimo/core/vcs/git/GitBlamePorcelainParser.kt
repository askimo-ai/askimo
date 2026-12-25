/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsBlameLine
import java.io.ByteArrayOutputStream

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
            val metadata = LineMetadata()
            var foundContent = false
            while (source.hasNext()) {
                val line = source.next()
                if (line.startsWith('\t')) {
                    foundContent = true
                    break
                }
                metadata.read(line)
            }
            if (!foundContent) throw IllegalArgumentException("Missing git blame porcelain content")

            val uncommitted = rawCommitId.all { it == '0' }
            lines += VcsBlameLine(
                lineNumber = lineNumber,
                commitId = rawCommitId.takeUnless { uncommitted },
                author = if (uncommitted) "Not Committed Yet" else metadata.author,
                authorTime = metadata.authorTime,
                summary = metadata.summary,
                uncommitted = uncommitted,
                path = metadata.path,
                previousCommitId = metadata.previousCommitId,
                previousPath = metadata.previousPath,
            )
        }
        return lines
    }

    /** The `key value` lines between a header and its content line. */
    private class LineMetadata {
        var author = ""
        var authorTime = 0L
        var summary = ""
        var path: String? = null
        var previousCommitId: String? = null
        var previousPath: String? = null

        fun read(line: String) {
            val separator = line.indexOf(' ')
            if (separator <= 0) return
            val value = line.substring(separator + 1)
            when (line.substring(0, separator)) {
                "author" -> author = value

                "author-time" -> authorTime = value.toLongOrNull() ?: 0L

                "summary" -> summary = value

                "filename" -> path = unquoteGitPath(value)

                "previous" -> {
                    // "<commit> <path>": the path may contain spaces, or be quoted.
                    val pathStart = value.indexOf(' ')
                    if (pathStart > 0) {
                        previousCommitId = value.substring(0, pathStart)
                        previousPath = unquoteGitPath(value.substring(pathStart + 1))
                    }
                }
            }
        }
    }
}

/**
 * Reverses Git's C-style path quoting (`core.quotePath`): a path with special or non-ASCII characters
 * is printed in double quotes, with backslash escapes and octal UTF-8 bytes. Other paths are returned as is.
 */
internal fun unquoteGitPath(value: String): String {
    if (value.length < 2 || !value.startsWith('"') || !value.endsWith('"')) return value
    val bytes = ByteArrayOutputStream(value.length)
    var i = 1
    val end = value.length - 1
    while (i < end) {
        if (value[i] != '\\' || i + 1 >= end) {
            // Raw characters appear when core.quotePath is false.
            val codePoint = value.codePointAt(i)
            bytes.write(String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8))
            i += Character.charCount(codePoint)
            continue
        }
        val next = value[i + 1]
        val octal = value.substring(i + 1, minOf(i + 4, end))
        if (octal.length == 3 && octal.all { it in '0'..'7' }) {
            bytes.write(octal.toInt(8))
            i += 4
        } else {
            bytes.write(GIT_PATH_ESCAPES[next]?.code ?: next.code)
            i += 2
        }
    }
    return bytes.toString(Charsets.UTF_8)
}

private val GIT_PATH_ESCAPES = mapOf(
    'a' to '\u0007',
    'b' to '\b',
    't' to '\t',
    'n' to '\n',
    'v' to '\u000B',
    'f' to '\u000C',
    'r' to '\r',
)
