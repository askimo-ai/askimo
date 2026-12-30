/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.util

import io.askimo.core.logging.logger
import java.nio.file.Files
import java.nio.file.Path

/**
 * One `.gitignore`-style rule. [regex] matches a `/`-separated path relative to [baseDir],
 * the directory of the ignore file the rule came from.
 */
data class IgnorePattern(
    val pattern: String,
    val isNegation: Boolean,
    val isDirectoryOnly: Boolean,
    val regex: Regex,
    val baseDir: Path,
)

/** Parses `.gitignore`-style files and lines into [IgnorePattern]s. */
internal object IgnorePatterns {
    private val log = logger<IgnorePatterns>()

    /**
     * Reads [file] and parses its rules for [baseDir]; blank lines and comments are skipped.
     * See [parse] for [literalNamesAtAnyDepth].
     */
    fun parseFile(
        file: Path,
        baseDir: Path = file.parent,
        literalNamesAtAnyDepth: Boolean = false,
    ): List<IgnorePattern> = Files.readAllLines(file)
        .map(::trimTrailingUnescapedSpaces)
        .filterNot { it.isEmpty() || it.startsWith("#") }
        .map { parse(it, baseDir, literalNamesAtAnyDepth) }

    /**
     * Strip trailing spaces from a raw .gitignore line, unless they are
     * escaped with a backslash (per gitignore spec). Leading whitespace is
     * preserved since it is treated as significant/literal by git.
     */
    fun trimTrailingUnescapedSpaces(rawLine: String): String {
        // Drop any stray \r left over from CRLF line endings.
        val line = rawLine.removeSuffix("\r")
        var end = line.length
        while (end > 0 && line[end - 1] == ' ') {
            var backslashCount = 0
            var j = end - 2
            while (j >= 0 && line[j] == '\\') {
                backslashCount++
                j--
            }
            // An odd number of preceding backslashes means this space is escaped.
            if (backslashCount % 2 == 1) break
            end--
        }
        return line.substring(0, end)
    }

    /**
     * Find the index of the closing ']' for a character class starting at
     * [openIdx] (the index of '['). A ']' immediately after '[' or '[!'/'[^'
     * is treated as a literal member of the class rather than the closer,
     * matching standard glob/fnmatch semantics. A backslash-escaped ']'
     * (e.g. the class `[\]]`, matching a literal ']') is also skipped over
     * rather than mistaken for the closing bracket.
     */
    private fun findClosingBracket(pattern: String, openIdx: Int): Int {
        var j = openIdx + 1
        if (j < pattern.length && (pattern[j] == '!' || pattern[j] == '^')) j++
        if (j < pattern.length && pattern[j] == ']') j++
        while (j < pattern.length && pattern[j] != ']') {
            if (pattern[j] == '\\' && j + 1 < pattern.length) {
                j += 2 // Skip the escaped character; it can't close the class
            } else {
                j++
            }
        }
        return if (j < pattern.length) j else -1
    }

    /**
     * Parses one rule. A rule without `/` or wildcards (for example `build`) matches only at
     * [baseDir] unless [literalNamesAtAnyDepth] is true, which gives git's behavior of matching
     * that name at any depth. RAG indexing keeps the former; workspace search uses the latter.
     *
     * With [matchDescendants] (the default), a rule also matches every path below what it names,
     * so `build` matches `build/a.txt`. Ripgrep's `-g` globs do not, so they pass false.
     */
    fun parse(
        line: String,
        baseDir: Path,
        literalNamesAtAnyDepth: Boolean = false,
        matchDescendants: Boolean = true,
    ): IgnorePattern {
        var pattern = line
        val isNegation = pattern.startsWith("!")
        if (isNegation) pattern = pattern.substring(1)

        val isDirectoryOnly = pattern.endsWith("/")
        if (isDirectoryOnly) pattern = pattern.removeSuffix("/")

        // Check for ** at the beginning
        val hasLeadingDoubleAsterisk = pattern.startsWith("**/")
        if (hasLeadingDoubleAsterisk) {
            pattern = pattern.substring(3) // Remove **/ prefix
        }

        // Convert .gitignore pattern to regex
        val regexPattern = buildString {
            var i = 0
            while (i < pattern.length) {
                when (val c = pattern[i]) {
                    '*' -> {
                        if (i + 1 < pattern.length && pattern[i + 1] == '*') {
                            val isPrecededBySlash = isNotEmpty() && last() == '/'
                            val isFollowedBySlash = i + 2 < pattern.length && pattern[i + 2] == '/'
                            if (isPrecededBySlash && isFollowedBySlash) {
                                // "/**/" matches zero or more path segments
                                append("(?:.*/)?")
                                i += 2 // Skip the second '*' and the following '/'
                            } else {
                                // ** at the start/end (no slash on both sides) - matches any number of directories
                                append(".*")
                                i++ // Skip next *
                            }
                        } else {
                            // * matches anything except /
                            append("[^/]*")
                        }
                    }

                    '?' -> append("[^/]")

                    '.' -> append("\\.")

                    '/' -> append("/")

                    '[' -> {
                        val closeIdx = findClosingBracket(pattern, i)
                        if (closeIdx != -1) {
                            var content = pattern.substring(i + 1, closeIdx)
                            // git's wildmatch treats both '!' and '^' right after '[' as class
                            // negation (see NEGATE_CLASS / NEGATE_CLASS2 in wildmatch.c) - there is
                            // no way to escape a literal leading '^' in a non-negated class.
                            content = if (content.startsWith("!") || content.startsWith("^")) {
                                "^" + content.substring(1)
                            } else {
                                content
                            }
                            append("[").append(content).append("]")
                            i = closeIdx // Advance to the closing ']' (loop will i++ past it)
                        } else {
                            // No closing ']' - treat '[' as a literal character
                            append(Regex.escape("["))
                        }
                    }

                    '\\' -> {
                        // Backslash escapes the next character so it is matched literally
                        if (i + 1 < pattern.length) {
                            append(Regex.escape(pattern[i + 1].toString()))
                            i++ // Skip the escaped character
                        } else {
                            append(Regex.escape("\\"))
                        }
                    }

                    else -> append(Regex.escape(c.toString()))
                }
                i++
            }
        }

        val tail = if (matchDescendants) "(/.*|\$)" else "\$"

        // Anchor pattern appropriately
        val finalPattern = when {
            // Pattern started with **/ - match at any level
            hasLeadingDoubleAsterisk -> "(^|.*/)$regexPattern$tail"

            // Pattern starts with / - anchored to root (relative to .gitignore location)
            pattern.startsWith("/") -> "^${regexPattern.substring(1)}$tail"

            // Pattern contains / - match from current directory down
            pattern.contains("/") -> "^$regexPattern$tail"

            // Pattern contains wildcards (* or ?) - match at any level
            pattern.contains("*") || pattern.contains("?") -> "(^|.*/)$regexPattern$tail"

            // Simple literal pattern without / or wildcards
            literalNamesAtAnyDepth -> "(^|.*/)$regexPattern$tail"

            // ... matched only at the .gitignore directory level
            else -> "^$regexPattern$tail"
        }

        log.trace("Parsed pattern: '$line' -> regex: '$finalPattern' (negation=$isNegation, dirOnly=$isDirectoryOnly)")

        return IgnorePattern(
            pattern = line,
            isNegation = isNegation,
            isDirectoryOnly = isDirectoryOnly,
            regex = Regex(finalPattern),
            baseDir = baseDir,
        )
    }
}
