/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

import io.askimo.core.util.ProcessBuilderExt
import io.askimo.tools.ToolResponseBuilder
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.TimeUnit

/** Runs shell commands for [LocalFsTools] and tracks the ones started in the background. */
internal object ShellCommandRunner {
    private val backgroundProcesses = mutableMapOf<Long, BackgroundProcess>()

    private data class BackgroundProcess(
        val process: Process,
        val command: String,
        val cwd: String,
        val startTime: Long = System.currentTimeMillis(),
    )

    fun run(
        command: String,
        cwd: String?,
        env: Map<String, String>?,
        background: Boolean?,
    ): String {
        return try {
            val workDir = FsPathGuard.resolveWorkingDirectory(cwd)

            // Detect platform and use appropriate shell
            val os = System.getProperty("os.name").lowercase()
            val pb =
                when {
                    os.contains("windows") -> {
                        // Windows: use cmd.exe or powershell
                        ProcessBuilderExt("cmd.exe", "/c", command)
                    }

                    else -> {
                        // Unix-like systems: try to find available shell
                        val shell = findAvailableShell()
                        ProcessBuilderExt(shell, "-c", command)
                    }
                }

            pb.directory(workDir.toFile())

            // Inherit current environment and add custom env vars if provided
            if (env != null) {
                pb.environment().putAll(env)
            }

            pb.redirectErrorStream(false)
            val process = pb.start()

            if (background == true) {
                val pid = process.pid()
                backgroundProcesses[pid] = BackgroundProcess(process, command, workDir.toString())
                return ToolResponseBuilder.successWithData(
                    output = "Started background process with PID $pid",
                    data =
                    mapOf(
                        "background" to true,
                        "pid" to pid,
                        "cwd" to workDir.toString(),
                        "command" to command,
                    ),
                )
            }

            // Read streams using 'use' to ensure they are closed properly (important for Windows)
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val error = process.errorStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()

            // Explicitly close output stream to prevent Windows file handle leaks
            try {
                process.outputStream.close()
            } catch (_: Exception) { /* ignore */ }

            val isSuccess = exitCode == 0
            if (isSuccess) {
                ToolResponseBuilder.successWithData(
                    output = "Command executed successfully" + if (output.isNotBlank()) ": $output" else "",
                    data =
                    mapOf(
                        "output" to output,
                        "error" to error,
                        "exitCode" to exitCode,
                        "cwd" to workDir.toString(),
                        "command" to command,
                    ),
                )
            } else {
                ToolResponseBuilder.failure(
                    error = "Command failed with exit code $exitCode" + if (error.isNotBlank()) ": $error" else "",
                    metadata =
                    mapOf(
                        "output" to output,
                        "error" to error,
                        "exitCode" to exitCode,
                        "cwd" to workDir.toString(),
                        "command" to command,
                    ),
                )
            }
        } catch (e: Exception) {
            ToolResponseBuilder.failure(
                error = "Failed to run command: ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                metadata =
                ToolResponseBuilder.metadata(
                    "command" to command,
                    "cwd" to cwd.orEmpty(),
                    "exception" to (e::class.simpleName ?: "Exception"),
                ),
            )
        }
    }

    fun output(pid: Long): String {
        return try {
            val processInfo = backgroundProcesses[pid] ?: return ToolResponseBuilder.failure(
                error = "not_found",
                metadata = ToolResponseBuilder.metadata("pid" to pid, "message" to "No background process with PID $pid"),
            )
            val process = processInfo.process

            // Check if the process is still running
            val isAlive = process.isAlive

            if (isAlive) {
                // Process is still running, return empty output
                ToolResponseBuilder.successWithData(
                    output = "Process is still running",
                    data = ToolResponseBuilder.metadata(
                        "output" to "",
                        "error" to "",
                        "exitCode" to null,
                        "running" to true,
                    ),
                )
            } else {
                // Process has finished, read output and clean up
                backgroundProcesses.remove(pid)

                val output = try {
                    process.inputStream.bufferedReader().use { it.readText() }
                } catch (_: Exception) {
                    ""
                }

                val error = try {
                    process.errorStream.bufferedReader().use { it.readText() }
                } catch (_: Exception) {
                    ""
                }

                val exitCode = try {
                    process.waitFor()
                } catch (_: Exception) {
                    -1 // Default exit code if we can't get the real one
                }

                // Explicitly close output stream to release file handles
                try {
                    process.outputStream.close()
                } catch (_: Exception) { /* ignore */ }

                ToolResponseBuilder.successWithData(
                    output = "Process finished with exit code $exitCode",
                    data = ToolResponseBuilder.metadata(
                        "output" to output,
                        "error" to error,
                        "exitCode" to exitCode,
                        "running" to false,
                    ),
                )
            }
        } catch (e: Exception) {
            ToolResponseBuilder.failure(
                error = "Failed to get output: ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                metadata = ToolResponseBuilder.metadata("pid" to pid, "exception" to (e::class.simpleName ?: "Exception")),
            )
        }
    }

    fun list(): String = try {
        val processes =
            backgroundProcesses.map { (pid, processInfo) ->
                val isAlive = processInfo.process.isAlive
                val runningTime = System.currentTimeMillis() - processInfo.startTime
                mapOf(
                    "pid" to pid,
                    "command" to processInfo.command,
                    "cwd" to processInfo.cwd,
                    "status" to if (isAlive) "running" else "finished",
                    "startTime" to processInfo.startTime,
                    "runningTimeMs" to runningTime,
                )
            }

        // Clean up finished processes
        backgroundProcesses.entries.removeIf { !it.value.process.isAlive }

        ToolResponseBuilder.successWithData(
            output = "Found ${processes.size} background processes",
            data = ToolResponseBuilder.metadata(
                "processes" to processes,
                "count" to processes.size,
            ),
        )
    } catch (e: Exception) {
        ToolResponseBuilder.failure(
            error = "Failed to list processes: ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
            metadata = ToolResponseBuilder.metadata("exception" to (e::class.simpleName ?: "Exception")),
        )
    }

    /** Stops every tracked process and releases its streams (important on Windows). */
    fun cleanup() {
        backgroundProcesses.values.forEach { processInfo ->
            try {
                val process = processInfo.process
                if (process.isAlive) {
                    // First try graceful termination
                    process.destroy()
                    // Wait longer for graceful shutdown (increased timeout for Windows)
                    val wasTerminated = process.waitFor(3, TimeUnit.SECONDS)
                    if (!wasTerminated) {
                        // Force kill if it doesn't terminate gracefully
                        process.destroyForcibly()
                        // Wait for force kill to complete
                        process.waitFor(2, TimeUnit.SECONDS)
                    }
                }

                // Drain any remaining data from streams before closing (important for Windows)
                // This prevents buffered data from keeping file handles open
                drainAndClose(process.inputStream)
                drainAndClose(process.errorStream)

                try {
                    process.outputStream.close()
                } catch (_: Exception) { /* ignore */ }

                // Give Windows a moment to release file handles
                if (System.getProperty("os.name").lowercase().contains("windows")) {
                    Thread.sleep(100)
                }
            } catch (_: Exception) {
                // Ignore cleanup errors
            }
        }
        backgroundProcesses.clear()
    }

    private fun findAvailableShell(): String {
        // Check for available shells in order of preference
        val shells = listOf("/bin/zsh", "/bin/bash", "/bin/sh")
        for (shell in shells) {
            if (Files.exists(Paths.get(shell))) {
                return shell
            }
        }
        // Fallback to system default
        return "/bin/sh"
    }

    private fun drainAndClose(stream: InputStream) {
        try {
            stream.use { input ->
                val buffer = ByteArray(8192)
                while (input.available() > 0) {
                    input.read(buffer)
                }
            }
        } catch (_: Exception) { /* ignore */ }
    }
}
