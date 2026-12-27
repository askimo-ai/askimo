/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.terminal.service

import io.askimo.core.agent.service.applyQuickRunEnvironmentAdditions
import java.io.File

/** The environment for a terminal shell: the system environment plus the Quick Run additions. */
fun terminalBaseEnvironment(): MutableMap<String, String> = applyQuickRunEnvironmentAdditions(System.getenv()).toMutableMap()

/**
 * Determines the appropriate shell command based on the operating system.
 */
fun getShellCommand(): String {
    val os = System.getProperty("os.name").lowercase()

    return when {
        os.contains("win") -> {
            // Try PowerShell first, fall back to cmd
            val pwsh = System.getenv("SystemRoot")?.let { "$it\\System32\\WindowsPowerShell\\v1.0\\powershell.exe" }
            if (pwsh != null && File(pwsh).exists()) {
                pwsh
            } else {
                "cmd.exe"
            }
        }

        os.contains("mac") -> {
            // macOS: prefer zsh (default since Catalina)
            System.getenv("SHELL") ?: "/bin/zsh"
        }

        else -> {
            // Linux/Unix: use user's default shell
            System.getenv("SHELL") ?: "/bin/bash"
        }
    }
}

/** The current directory of process [pid] on Linux and macOS, or null when it can't be read. */
fun processWorkingDirectory(pid: Long): File? = runCatching {
    val osName = System.getProperty("os.name").orEmpty()
    when {
        osName.contains("Linux", ignoreCase = true) -> File("/proc/$pid/cwd").canonicalFile

        osName.contains("Mac", ignoreCase = true) -> {
            val process = ProcessBuilder("/usr/sbin/lsof", "-a", "-d", "cwd", "-p", pid.toString(), "-Fn")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            output.lineSequence()
                .firstOrNull { it.startsWith("n") }
                ?.let { File(it.substring(1)).canonicalFile }
        }

        else -> null
    }
}.getOrNull()?.takeIf(File::isDirectory)
