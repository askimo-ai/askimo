/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

private const val ENV_SEPARATOR = ';'
private const val ENV_ASSIGNMENT = '='
private const val ENV_ESCAPE = '\\'
private val ENV_ESCAPABLE = setOf(ENV_SEPARATOR, ENV_ASSIGNMENT, ENV_ESCAPE)

/**
 * Formats variables as `NAME=value;NAME2=value2`, the format IntelliJ uses. `;` in values and `=` in names
 * are written as `\;` and `\=`; any other `\` stays literal unless it would read as an escape, so Windows
 * paths such as `C:\tools` remain unchanged.
 */
internal fun formatQuickRunEnv(env: List<EnvVar>): String = env.joinToString(ENV_SEPARATOR.toString()) { variable ->
    escapeEnvPart(variable.name, setOf(ENV_SEPARATOR, ENV_ASSIGNMENT)) +
        ENV_ASSIGNMENT +
        escapeEnvPart(variable.value, setOf(ENV_SEPARATOR))
}

/**
 * Parses text written by [formatQuickRunEnv]. Newlines also separate variables, so pasted `NAME=value` lines
 * work. Names are trimmed, values are kept as written, and empty entries are skipped.
 */
internal fun parseQuickRunEnv(text: String): List<EnvVar> {
    val result = mutableListOf<EnvVar>()
    val name = StringBuilder()
    val value = StringBuilder()
    var isInValue = false

    fun finishEntry() {
        if (isInValue || name.isNotBlank()) result += EnvVar(name.toString().trim(), value.toString())
        name.clear()
        value.clear()
        isInValue = false
    }

    var index = 0
    while (index < text.length) {
        val char = text[index]
        val current = if (isInValue) value else name
        when {
            char == ENV_ESCAPE && index + 1 < text.length && text[index + 1] in ENV_ESCAPABLE -> {
                current.append(text[index + 1])
                index++
            }

            char == ENV_SEPARATOR || char == '\n' || char == '\r' -> finishEntry()

            char == ENV_ASSIGNMENT && !isInValue -> isInValue = true

            else -> current.append(char)
        }
        index++
    }
    finishEntry()
    return result
}

private fun escapeEnvPart(part: String, special: Set<Char>): String = buildString {
    part.forEachIndexed { index, char ->
        when {
            char in special -> append(ENV_ESCAPE).append(char)

            // A trailing backslash would otherwise escape the separator that follows it.
            char == ENV_ESCAPE && (index == part.lastIndex || part[index + 1] in ENV_ESCAPABLE) ->
                append(ENV_ESCAPE).append(char)

            else -> append(char)
        }
    }
}
