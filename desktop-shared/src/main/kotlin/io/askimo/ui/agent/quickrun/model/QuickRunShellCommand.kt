/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun.model

internal fun quickRunShellCommand(shell: String, command: String, windows: Boolean): List<String> = when {
    !windows -> listOf(shell, "-c", command)
    shell.contains("powershell", ignoreCase = true) -> listOf(shell, "-NoLogo", "-Command", command)
    else -> listOf(shell, "/d", "/c", command)
}
