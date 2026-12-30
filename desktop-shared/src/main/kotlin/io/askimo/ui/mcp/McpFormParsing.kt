/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

private val QUOTE_CHARS = charArrayOf('"', '\'')

/**
 * Parses `KEY=value` lines (environment variables or HTTP headers) into a map.
 *
 * Blank lines, `#` comments and lines without an `=` are skipped; keys and values are trimmed
 * and only the first `=` separates them. A repeated key keeps its last value.
 */
internal fun parseEnvironmentVariables(text: String): Map<String, String> = text
    .split("\n")
    .asSequence()
    .map { it.trim() }
    .filterNot { it.isEmpty() || it.startsWith("#") }
    .map { it.split("=", limit = 2) }
    .filter { it.size == 2 }
    .associate { (key, value) -> key.trim() to value.trim() }

/**
 * Splits a command line into arguments on whitespace.
 *
 * Text inside matching `"` or `'` quotes is kept together and the quotes themselves are dropped;
 * the other quote character is literal inside a quoted section.
 */
internal fun parseCommandLine(commandLine: String): List<String> {
    val arguments = mutableListOf<String>()
    val current = StringBuilder()
    var openQuote: Char? = null

    for (char in commandLine) {
        when {
            openQuote == null && char in QUOTE_CHARS -> openQuote = char
            char == openQuote -> openQuote = null
            openQuote == null && char.isWhitespace() -> current.moveTo(arguments)
            else -> current.append(char)
        }
    }
    current.moveTo(arguments)
    return arguments
}

private fun StringBuilder.moveTo(arguments: MutableList<String>) {
    if (isNotEmpty()) {
        arguments.add(toString())
        clear()
    }
}
