/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.mlx

import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.util.ProcessBuilderExt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * The `mlx-lm` Python package that [MlxBackend] runs, in the user's own Python environment:
 * [python] is `local_llm.mlx_python` from `askimo.yml` (`python3` on the login shell's `PATH` by
 * default). Askimo doesn't create a Python environment; [install] runs `pip` in that one, the way
 * the Mermaid CLI is installed with `npm`.
 */
object MlxRuntime {

    private val log = logger<MlxRuntime>()

    /** The pip package [install] installs; `mlx_lm` once imported. */
    const val PACKAGE = "mlx-lm"

    private const val VERSION_CHECK_TIMEOUT_SECONDS = 30L
    private const val INSTALL_TIMEOUT_MINUTES = 15L
    private const val READER_DRAIN_TIMEOUT_MS = 10_000L

    /** Python interpreter to run `mlx_lm` with — see [io.askimo.core.config.LocalLlmConfig.mlxPython]. */
    fun python(): String = AppConfig.localLlm.mlxPython.ifBlank { "python3" }

    /** [python] and the version found for it, so a changed `askimo.yml` is checked again. */
    @Volatile private var cached: Pair<String, String?>? = null

    /**
     * Version of `mlx-lm` importable by [python], or `null` if Python or the package is missing.
     * Starts Python the first time (a second or two), so call it off the UI thread.
     */
    fun installedVersion(): String? {
        val python = python()
        cached?.let { (checkedPython, version) -> if (checkedPython == python) return version }
        val lines = mutableListOf<String>()
        val exitCode = run(listOf(python, "-c", "import mlx_lm; print(mlx_lm.__version__)"), VERSION_CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS) { lines += it }
        val version = lines.lastOrNull()?.run { trim().takeIf { exitCode == 0 && it.isNotEmpty() } }
        if (version == null) log.info("mlx-lm not found for {}: {}", python, lines.takeLast(3).joinToString(" | "))
        cached = python to version
        return version
    }

    /**
     * Runs `python -m pip install --upgrade mlx-lm`, passing each output line to [onOutput] (from a
     * background thread). Returns whether it succeeded.
     */
    suspend fun install(onOutput: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val python = python()
        log.info("Installing {} with {} -m pip", PACKAGE, python)
        var isExternallyManaged = false
        val exitCode = run(listOf(python, "-m", "pip", "install", "--upgrade", PACKAGE), INSTALL_TIMEOUT_MINUTES, TimeUnit.MINUTES) { line ->
            if (line.contains("externally-managed-environment")) isExternallyManaged = true
            onOutput(line)
        }
        cached = null
        when {
            exitCode == null -> onOutput("Installation timed out after $INSTALL_TIMEOUT_MINUTES minutes.")

            // PEP 668: Homebrew's and other system Pythons refuse pip installs.
            isExternallyManaged -> onOutput(
                "$python is managed by the system. Create a virtual environment (python3 -m venv <dir>), " +
                    "then set local_llm.mlx_python in askimo.yml to <dir>/bin/python and install again.",
            )
        }
        exitCode == 0
    }

    /** Runs [command], streaming merged output to [onLine]. Returns the exit code, or `null` on timeout or failure to start. */
    private fun run(command: List<String>, timeout: Long, unit: TimeUnit, onLine: (String) -> Unit): Int? = try {
        val process = ProcessBuilderExt(command).redirectErrorStream(true).start()
        val reader = Thread {
            val _ = runCatching { process.inputStream.bufferedReader().forEachLine(onLine) }
        }.apply { isDaemon = true }
        reader.start()
        if (process.waitFor(timeout, unit)) {
            // The pipe closes when the process exits; give the reader time to drain it even on a busy machine.
            reader.join(READER_DRAIN_TIMEOUT_MS)
            process.exitValue()
        } else {
            process.destroyForcibly()
            null
        }
    } catch (e: Exception) {
        onLine(e.message ?: e.javaClass.simpleName)
        null
    }
}
