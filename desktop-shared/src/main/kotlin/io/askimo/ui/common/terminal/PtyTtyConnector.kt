/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.terminal

import com.jediterm.terminal.TtyConnector
import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import io.askimo.core.terminal.service.getShellCommand
import io.askimo.core.terminal.service.terminalBaseEnvironment
import java.awt.Dimension
import java.nio.charset.StandardCharsets

/**
 * Creates a PTY connector for the terminal.
 * Automatically detects the shell based on the operating system.
 */
internal fun createTtyConnector(workDir: String): PtyTtyConnector = startTerminalProcess(
    command = listOf(getShellCommand()),
    directory = workDir,
    environment = terminalBaseEnvironment(),
)

/** Starts [command] in a pseudo-terminal in [directory] with [environment]. */
internal fun startTerminalProcess(command: List<String>, directory: String, environment: Map<String, String>): PtyTtyConnector {
    val process = PtyProcessBuilder()
        .setCommand(command.toTypedArray())
        .setDirectory(directory)
        .setEnvironment(environment)
        .start()

    return PtyTtyConnector(process)
}

/**
 * Wrapper for PtyProcess to implement TtyConnector interface.
 */
internal class PtyTtyConnector(val process: PtyProcess) : TtyConnector {
    val pid: Long? get() = runCatching { process.pid() }.getOrNull()

    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        val bytes = ByteArray(length)
        val bytesRead = process.inputStream.read(bytes, 0, length)
        if (bytesRead <= 0) return bytesRead

        val str = String(bytes, 0, bytesRead, StandardCharsets.UTF_8)
        str.toCharArray(buf, offset, 0, minOf(str.length, length))
        return minOf(str.length, length)
    }

    override fun write(bytes: ByteArray) {
        process.outputStream.write(bytes)
        process.outputStream.flush()
    }

    override fun write(string: String) {
        write(string.toByteArray(StandardCharsets.UTF_8))
    }

    override fun isConnected(): Boolean = process.isAlive

    override fun waitFor(): Int = process.waitFor()

    override fun close() {
        process.destroy()
    }

    override fun getName(): String = "Local Terminal"

    override fun ready(): Boolean = true

    @Suppress("OVERRIDE_DEPRECATION")
    override fun resize(termWinSize: Dimension) {
        if (process.isAlive) {
            try {
                process.winSize = WinSize(termWinSize.width, termWinSize.height)
            } catch (_: Exception) {
                // Ignore resize errors
            }
        }
    }
}
