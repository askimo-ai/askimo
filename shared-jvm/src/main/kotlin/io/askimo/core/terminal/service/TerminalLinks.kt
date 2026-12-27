/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.terminal.service

import java.io.File

private val terminalUrlRegex = Regex("""\bhttps?://[^\s<>"'`]+""")
private val terminalPathRegex = Regex(
    """(?<![\w~])(?:[A-Za-z]:)?(?:~[/\\]|\.\.?[/\\]|[/\\])?(?:[\w.@+-]+[/\\])*[\w@+-]+\.[A-Za-z0-9]{1,12}(?::\d+(?::\d+)?)?""",
)
private const val TRAILING_URL_PUNCTUATION = ".,;:!?'\")]}>"
private val lineAndColumnSuffix = Regex(""":\d+(?::\d+)?$""")

sealed interface TerminalLinkTarget {
    data class Url(val value: String) : TerminalLinkTarget
    data class FilePath(val file: File) : TerminalLinkTarget
}

data class TerminalLinkMatch(
    val start: Int,
    val end: Int,
    val target: TerminalLinkTarget,
)

/** Whether [line] has text shaped like a file path, so finding its links needs base directories. */
fun hasTerminalPathCandidate(line: String): Boolean = terminalPathRegex.containsMatchIn(line)

fun findTerminalLinks(line: String, baseDirectories: List<File>): List<TerminalLinkMatch> {
    val links = mutableListOf<TerminalLinkMatch>()
    val urlRanges = mutableListOf<IntRange>()

    terminalUrlRegex.findAll(line).forEach { match ->
        val url = match.value.trimEnd { it in TRAILING_URL_PUNCTUATION }
        if (url.isNotEmpty()) {
            links += TerminalLinkMatch(
                start = match.range.first,
                end = match.range.first + url.length,
                target = TerminalLinkTarget.Url(url),
            )
        }
        urlRanges += match.range
    }

    for (match in terminalPathRegex.findAll(line)) {
        if (urlRanges.any { it.first <= match.range.last && match.range.first <= it.last }) continue
        val path = match.value.replace(lineAndColumnSuffix, "")
        val file = resolveTerminalFile(path, baseDirectories) ?: continue
        links += TerminalLinkMatch(
            start = match.range.first,
            end = match.range.last + 1,
            target = TerminalLinkTarget.FilePath(file),
        )
    }

    return links.sortedBy(TerminalLinkMatch::start)
}

private fun resolveTerminalFile(path: String, baseDirectories: List<File>): File? {
    val expandedPath = when {
        path == "~" -> System.getProperty("user.home")

        path.startsWith("~/") || path.startsWith("~\\") ->
            System.getProperty("user.home") + path.substring(1)

        path.startsWith("~") -> return null

        else -> path
    }
    val file = File(expandedPath)
    if (file.isAbsolute) return file.takeIf(File::isFile)?.canonicalFile
    return baseDirectories.asSequence()
        .map { File(it, expandedPath) }
        .firstOrNull(File::isFile)
        ?.canonicalFile
}
