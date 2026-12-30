/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run

/** The quoting rules of the shell that runs a Quick Run's command. */
enum class ShellSyntax {
    POSIX,
    FISH,
    POWERSHELL,
    CMD,
    ;

    companion object {
        /** The syntax of [shell], a program name or path such as `/bin/zsh` or `powershell.exe`. */
        fun of(shell: String, isWindows: Boolean): ShellSyntax {
            val name = shell.trim().substringAfterLast('/').substringAfterLast('\\').lowercase().removeSuffix(".exe")
            return when {
                name == "pwsh" || name == "powershell" -> POWERSHELL
                isWindows -> CMD
                name == "fish" -> FISH
                else -> POSIX
            }
        }
    }
}

/** Turns a [RunPlan]'s steps into one command line for a shell, quoting each argument for it. */
object RunCommandRenderer {
    private val posixSafe = Regex("[A-Za-z0-9_@%+=:,./-]+")
    private val powerShellSafeWord = Regex("[A-Za-z0-9_][A-Za-z0-9_./\\\\-]*")
    private val powerShellSafeOption = Regex("--?[A-Za-z0-9][A-Za-z0-9-]*")
    private const val CMD_SPECIAL = " \t&|<>^()\"%!"

    fun render(steps: List<List<String>>, syntax: ShellSyntax): String {
        val lines = steps.filter { it.isNotEmpty() }.map { step -> renderStep(step, syntax) }
        return when (syntax) {
            ShellSyntax.POWERSHELL -> lines.reduceOrNull { acc, line -> "$acc; if (\$LASTEXITCODE -eq 0) { $line }" }
            ShellSyntax.POSIX, ShellSyntax.FISH, ShellSyntax.CMD -> lines.reduceOrNull { acc, line -> "$acc && $line" }
        }.orEmpty()
    }

    private fun renderStep(step: List<String>, syntax: ShellSyntax): String {
        val quoted = step.map { quote(it, syntax) }
        val line = quoted.joinToString(" ")
        return if (syntax == ShellSyntax.POWERSHELL) "& $line" else line
    }

    fun quote(argument: String, syntax: ShellSyntax): String = when (syntax) {
        ShellSyntax.POSIX ->
            if (posixSafe.matches(argument)) argument else "'" + argument.replace("'", "'\\''") + "'"

        ShellSyntax.FISH ->
            if (posixSafe.matches(argument)) {
                argument
            } else {
                "'" + argument.replace("\\", "\\\\").replace("'", "\\'") + "'"
            }

        ShellSyntax.POWERSHELL ->
            if (powerShellSafeWord.matches(argument) || powerShellSafeOption.matches(argument)) {
                argument
            } else {
                "'" + argument.replace("'", "''") + "'"
            }

        ShellSyntax.CMD ->
            if (argument.isNotEmpty() && argument.none { it in CMD_SPECIAL }) {
                argument
            } else {
                "\"" + argument.replace("\"", "\\\"") + "\""
            }
    }
}
