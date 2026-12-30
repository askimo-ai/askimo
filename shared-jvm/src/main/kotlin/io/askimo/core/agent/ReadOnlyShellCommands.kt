/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

/**
 * Recognizes shell command lines that only read: every segment runs an allow-listed program by its
 * bare name, with no redirection (other than to `/dev/null` or between stdout and stderr), command
 * substitution, variable assignment or option that writes a file or runs another program. Agents
 * whose only way to read a file is their shell tool (Goose) use it so Ask and Plan can treat these
 * commands as reads.
 */
internal object ReadOnlyShellCommands {

    /** Programs that only read files or print; `git` is limited to [GIT_SUBCOMMANDS]. */
    val PROGRAMS: Set<String> = linkedSetOf(
        "cat", "head", "tail", "ls", "tree", "find", "grep", "egrep", "fgrep", "rg", "wc", "nl", "cut", "sort",
        "diff", "file", "stat", "du", "pwd", "cd", "echo", "basename", "dirname", "realpath", "readlink", "git",
    )

    val GIT_SUBCOMMANDS: Set<String> = linkedSetOf(
        "status", "log", "diff", "show", "blame", "ls-files", "ls-tree", "grep", "rev-parse", "rev-list",
        "describe", "shortlog", "cat-file",
    )

    /**
     * Options that write a file or run another program. `--long` options also match `--long=value`;
     * one-letter options also match inside a cluster (`-ro`); other words must match exactly.
     */
    private val FORBIDDEN_OPTIONS: Map<String, Set<String>> = mapOf(
        "find" to setOf("-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fprint0", "-fprintf", "-fls"),
        "rg" to setOf("--pre", "--pre-glob", "--hostname-bin"),
        "sort" to setOf("-o", "--output", "--compress-program"),
        "tree" to setOf("-o"),
        "file" to setOf("-C", "--compile"),
        "git" to setOf("--output", "--ext-diff", "--textconv", "-O", "--open-files-in-pager"),
    )

    /** `2>/dev/null`, `>/dev/null`, `&>/dev/null`, `2>&1` and `1>&2` as whole words. */
    private val ALLOWED_REDIRECTION = Regex("""(?<!\S)(?:[12&]?>\s*/dev/null|[12]?>&[12])(?!\S)""")

    fun isReadOnly(command: String?): Boolean {
        if (command.isNullOrBlank() || CommandRuleKeys.UNSAFE_MARKERS.any { it in command }) return false
        val segments = CommandRuleKeys.splitSegments(command)?.filter { it.isNotBlank() } ?: return false
        return segments.isNotEmpty() && segments.all(::isReadOnlySegment)
    }

    private fun isReadOnlySegment(segment: String): Boolean {
        val masked = maskQuoted(segment) ?: return false
        val allowed = ALLOWED_REDIRECTION.findAll(masked).map { it.range }.toList()
        val unquotedRest = allowed.foldRight(masked) { range, text -> text.replaceRange(range, " ") }
        if ('>' in unquotedRest || '<' in unquotedRest) return false

        val command = allowed.foldRight(segment) { range, text -> text.replaceRange(range, " ") }
        val tokens = CommandRuleKeys.tokenize(command) ?: return false
        val program = tokens.firstOrNull() ?: return false
        if (program !in PROGRAMS) return false
        val args = tokens.drop(1)
        return if (program == "git") isReadOnlyGit(args) else args.none { isForbidden(program, it) }
    }

    /** Allows only `--no-pager`, `-P` and `-C <dir>` before the subcommand; `-c` could set a pager or diff program. */
    private fun isReadOnlyGit(args: List<String>): Boolean {
        var index = 0
        while (index < args.size && args[index].startsWith("-")) {
            index += when (args[index]) {
                "--no-pager", "-P" -> 1
                "-C" -> 2
                else -> return false
            }
        }
        val subcommand = args.getOrNull(index) ?: return false
        return subcommand in GIT_SUBCOMMANDS && args.drop(index + 1).none { isForbidden("git", it) }
    }

    private fun isForbidden(program: String, arg: String): Boolean = FORBIDDEN_OPTIONS[program].orEmpty().any { option ->
        when {
            option.startsWith("--") -> arg == option || arg.startsWith("$option=")
            option.length == 2 -> arg.startsWith("-") && !arg.startsWith("--") && option[1] in arg.drop(1)
            else -> arg == option
        }
    }

    /**
     * [segment] with every quoted or escaped character replaced by `_` (same length), so only
     * characters the shell interprets are left; `null` when a quote is unbalanced.
     */
    private fun maskQuoted(segment: String): String? {
        val masked = StringBuilder(segment.length)
        var quote: Char? = null
        var index = 0
        while (index < segment.length) {
            val char = segment[index]
            when {
                quote == '"' && char == '\\' && index + 1 < segment.length -> {
                    masked.append("__")
                    index++
                }

                quote != null -> masked.append(if (char == quote) char else '_').also { if (char == quote) quote = null }

                char == '\'' || char == '"' -> {
                    quote = char
                    masked.append(char)
                }

                char == '\\' && index + 1 < segment.length -> {
                    masked.append("__")
                    index++
                }

                else -> masked.append(char)
            }
            index++
        }
        return if (quote == null) masked.toString() else null
    }
}
