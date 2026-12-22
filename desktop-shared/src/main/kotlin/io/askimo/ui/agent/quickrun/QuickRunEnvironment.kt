/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.quickrun

import io.askimo.core.util.ProcessBuilderExt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal const val QUICK_RUN_SHELL_ENV_TIMEOUT_MILLIS = 5_000L
private const val MAX_SHELL_ENV_OUTPUT_BYTES = 4 * 1024 * 1024
private const val ENV_START_MARKER_PREFIX = "ASKIMO_QUICK_RUN_ENV_BEGIN_"
private const val ENV_END_MARKER_PREFIX = "ASKIMO_QUICK_RUN_ENV_END_"

internal data class QuickRunResolvedEnvironment(
    val values: Map<String, String>,
    val fallbackNotice: String? = null,
)

internal sealed interface ShellEnvironmentLoadResult {
    data class Loaded(val environment: Map<String, String>) : ShellEnvironmentLoadResult

    data class Failed(val reason: String) : ShellEnvironmentLoadResult
}

internal fun interface ShellEnvironmentProvider {
    suspend fun load(): ShellEnvironmentLoadResult
}

internal class ProcessLoginShellEnvironmentProvider(
    private val shell: String = defaultLoginShell(),
    private val timeoutMillis: Long = QUICK_RUN_SHELL_ENV_TIMEOUT_MILLIS,
) : ShellEnvironmentProvider {
    override suspend fun load(): ShellEnvironmentLoadResult = runInterruptible(Dispatchers.IO) {
        loadBlocking()
    }

    private fun loadBlocking(): ShellEnvironmentLoadResult {
        val token = UUID.randomUUID().toString().replace("-", "")
        val startMarker = "$ENV_START_MARKER_PREFIX$token"
        val endMarker = "$ENV_END_MARKER_PREFIX$token"
        val dumpCommand = "printf '\\000%s\\000' '$startMarker'; env -0; printf '\\000%s\\000' '$endMarker'"
        val process = try {
            ProcessBuilder(shell, "-l", "-i", "-c", dumpCommand)
                .redirectErrorStream(true)
                .start()
        } catch (error: IOException) {
            return ShellEnvironmentLoadResult.Failed("Could not start login shell: ${error.message.orEmpty()}")
        }

        val output = CompletableFuture.supplyAsync {
            process.inputStream.use { input -> readBounded(input) }
        }
        try {
            process.outputStream.close()
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                return ShellEnvironmentLoadResult.Failed("Login shell timed out after $timeoutMillis ms.")
            }

            val bytes = try {
                output.get(1, TimeUnit.SECONDS)
            } catch (error: ExecutionException) {
                return ShellEnvironmentLoadResult.Failed(
                    "Could not read login shell output: ${error.cause?.message ?: error.message.orEmpty()}",
                )
            } catch (_: TimeoutException) {
                return ShellEnvironmentLoadResult.Failed("Could not read login shell output before the timeout.")
            }
            if (process.exitValue() != 0) {
                return ShellEnvironmentLoadResult.Failed("Login shell exited with code ${process.exitValue()}.")
            }

            val environment = parseShellEnvironmentDump(bytes, startMarker, endMarker)
                ?: return ShellEnvironmentLoadResult.Failed("Login shell returned an invalid environment dump.")
            return ShellEnvironmentLoadResult.Loaded(environment)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException("Login shell environment resolution was cancelled.", error)
        } catch (error: IOException) {
            return ShellEnvironmentLoadResult.Failed("Could not read login shell output: ${error.message.orEmpty()}")
        } finally {
            if (process.isAlive) {
                process.descendants().forEach { child ->
                    if (child.isAlive) child.destroyForcibly()
                }
                process.destroyForcibly()
                try {
                    process.waitFor(1, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            output.cancel(true)
        }
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return output.toByteArray()
            total += count
            if (total > MAX_SHELL_ENV_OUTPUT_BYTES) {
                throw IOException("Login shell output exceeded $MAX_SHELL_ENV_OUTPUT_BYTES bytes.")
            }
            output.write(buffer, 0, count)
        }
    }

    private companion object {
        fun defaultLoginShell(): String {
            System.getenv("SHELL")?.takeIf(String::isNotBlank)?.let { return it }
            return if (System.getProperty("os.name", "").contains("mac", ignoreCase = true)) "/bin/zsh" else "/bin/bash"
        }
    }
}

internal fun parseShellEnvironmentDump(
    output: ByteArray,
    startMarker: String,
    endMarker: String,
): Map<String, String>? {
    val tokens = output.toString(StandardCharsets.UTF_8).split('\u0000')
    val startIndex = tokens.indexOf(startMarker)
    if (startIndex < 0) return null
    val endRelativeIndex = tokens.subList(startIndex + 1, tokens.size).indexOf(endMarker)
    if (endRelativeIndex < 0) return null
    val endIndex = startIndex + 1 + endRelativeIndex

    val environment = linkedMapOf<String, String>()
    for (entry in tokens.subList(startIndex + 1, endIndex)) {
        val separator = entry.indexOf('=')
        if (separator <= 0) continue
        val name = entry.substring(0, separator)
        if (name.any { it == '\n' || it == '\r' }) continue
        environment[name] = entry.substring(separator + 1)
    }
    return environment.takeIf { it.isNotEmpty() }
}

internal fun applyQuickRunEnvironmentAdditions(
    baseEnvironment: Map<String, String>,
    osName: String = System.getProperty("os.name", ""),
    developerDirectoryCandidates: List<String> = DEFAULT_DEVELOPER_DIRECTORY_CANDIDATES,
): Map<String, String> = baseEnvironment.toMutableMap().apply {
    this["TERM"] = "xterm-256color"
    if (!osName.contains("mac", ignoreCase = true)) return@apply

    val developerDirectory = this["DEVELOPER_DIR"]
    if (developerDirectory == null || !File(developerDirectory).isDirectory) {
        val validDirectory = developerDirectoryCandidates.firstOrNull { File(it).isDirectory }
        if (validDirectory == null) {
            remove("DEVELOPER_DIR")
        } else {
            this["DEVELOPER_DIR"] = validDirectory
        }
    }
}

private val DEFAULT_DEVELOPER_DIRECTORY_CANDIDATES = listOf(
    "/Library/Developer/CommandLineTools",
    "/Applications/Xcode.app/Contents/Developer",
    "/Applications/Xcode-beta.app/Contents/Developer",
)

internal class QuickRunEnvironmentResolver(
    private val shellEnvironmentProvider: ShellEnvironmentProvider,
    private val appEnvironment: () -> Map<String, String> = { System.getenv() },
    private val enrichedPath: (String) -> String = ProcessBuilderExt::enrichedPath,
    private val isWindows: () -> Boolean = ProcessBuilderExt::isWindows,
    private val osName: () -> String = { System.getProperty("os.name", "") },
    private val developerDirectoryCandidates: List<String> = DEFAULT_DEVELOPER_DIRECTORY_CANDIDATES,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    warmUpOnCreate: Boolean = true,
) {
    private val shellEnvironment = CompletableDeferred<ShellEnvironmentLoadResult>()
    private var shellEnvironmentStarted = false

    init {
        if (warmUpOnCreate && !isWindows()) warmUp()
    }

    /** Starts resolving the login shell environment in the background if it has not started yet. */
    fun warmUp() {
        if (isWindows()) return
        synchronized(shellEnvironment) {
            if (shellEnvironmentStarted) return
            shellEnvironmentStarted = true
            scope.launch {
                val result = try {
                    shellEnvironmentProvider.load()
                } catch (cancelled: CancellationException) {
                    shellEnvironment.completeExceptionally(cancelled)
                    throw cancelled
                } catch (error: Exception) {
                    ShellEnvironmentLoadResult.Failed(
                        error.message?.lineSequence()?.firstOrNull()?.takeIf(String::isNotBlank) ?: "unknown error",
                    )
                }
                shellEnvironment.complete(result)
            }.invokeOnCompletion { error ->
                if (error != null) shellEnvironment.completeExceptionally(error)
            }
        }
    }

    suspend fun resolve(
        useShellEnvironment: Boolean,
        overrides: List<EnvVar> = emptyList(),
    ): QuickRunResolvedEnvironment = withContext(Dispatchers.IO) {
        val windows = isWindows()
        val app = appEnvironment()
        var base: Map<String, String>
        var fallbackNotice: String? = null

        if (windows) {
            val (environment, notice) = enrichAppEnvironment(app, "Windows registry PATH")
            base = environment
            fallbackNotice = notice
        } else if (useShellEnvironment) {
            warmUp()
            when (val loaded = shellEnvironment.await()) {
                is ShellEnvironmentLoadResult.Loaded -> base = loaded.environment

                is ShellEnvironmentLoadResult.Failed -> {
                    val (environment, pathNotice) = enrichAppEnvironment(app, "an enriched PATH")
                    base = environment
                    fallbackNotice = buildString {
                        append("Could not load the login shell environment (${loaded.reason.oneLine()}); ")
                        append("using the app environment with an enriched PATH.")
                        if (pathNotice != null) append(" $pathNotice")
                    }
                }
            }
        } else {
            base = app
        }

        val resolved = applyQuickRunEnvironmentAdditions(base, osName(), developerDirectoryCandidates).toMutableMap()
        overrides.forEach { variable -> resolved[variable.name] = variable.value }
        QuickRunResolvedEnvironment(resolved, fallbackNotice)
    }

    private fun enrichAppEnvironment(
        environment: Map<String, String>,
        pathSource: String,
    ): Pair<Map<String, String>, String?> {
        val enrichedEnvironment = environment.toMutableMap()
        return try {
            enrichedEnvironment["PATH"] = enrichedPath(environment["PATH"].orEmpty())
            enrichedEnvironment to null
        } catch (error: Exception) {
            enrichedEnvironment to "Could not resolve $pathSource: ${error.message.oneLine()}."
        }
    }

    private fun String?.oneLine(): String = this?.lineSequence()?.firstOrNull()?.ifBlank { null } ?: "unknown error"

    companion object {
        private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val shared: QuickRunEnvironmentResolver by lazy {
            QuickRunEnvironmentResolver(
                shellEnvironmentProvider = ProcessLoginShellEnvironmentProvider(),
                scope = applicationScope,
            )
        }
    }
}
