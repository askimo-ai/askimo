/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.mlx

import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.providers.llama.LlamaModelEntry
import io.askimo.core.providers.local.LocalAIBackend
import io.askimo.core.providers.local.LocalAIModelFile
import io.askimo.core.providers.local.LocalAIServer
import io.askimo.core.providers.local.findFreePort
import io.askimo.core.util.ProcessBuilderExt
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

/**
 * [LocalAIBackend] running MLX models with `mlx_lm.server` on Apple Silicon. Python and the
 * `mlx-lm` package come from the user's environment (see [MlxRuntime]); the models from
 * [MlxModelDownloader]. Chat only: `mlx_lm.server` has no embeddings endpoint, so embedding
 * models stay on llama.cpp.
 *
 * The server is started in the models directory with the model's directory name as `--model`, so
 * the `"model"` field of a forwarded request — that same name — is the model it already has
 * loaded. It runs with `HF_HUB_OFFLINE=1` so that no request can make it download anything.
 */
object MlxBackend : LocalAIBackend {

    private val log = logger<MlxBackend>()

    /** How long [startServer] waits for the model to load — same allowance as llama.cpp's. */
    private const val READY_TIMEOUT_SECONDS = 300L
    private const val READY_POLL_INTERVAL_MS = 300L
    private const val RECENT_OUTPUT_LINES = 40

    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()

    private class MlxServer(val process: Process, override val port: Int) : LocalAIServer {
        override val launchVariant: String? = null
        override val isAlive: Boolean get() = process.isAlive
    }

    override val serverName = "mlx_lm.server"

    override val engineName = "mlx"

    override fun listDownloadedModelNames(): List<String> = MlxModelDownloader.listDownloadedNames()

    override fun findModel(entry: LlamaModelEntry): LocalAIModelFile? = findModel(entry.fileName, entry.isEmbedding)

    override fun findModel(modelName: String, embeddingMode: Boolean): LocalAIModelFile? {
        if (embeddingMode || !MlxModelDownloader.isDownloaded(modelName)) return null
        val dir = MlxModelDownloader.modelDir(modelName) ?: return null
        return LocalAIModelFile(path = dir, launchVariant = null, validationError = null)
    }

    override fun deleteModel(entry: LlamaModelEntry): Unit = MlxModelDownloader.delete(entry)

    /** The `mlx_lm.server` command line for the model directory [modelName], run from the models directory. */
    internal fun command(python: String, modelName: String, port: Int, maxTokens: Int): List<String> = listOf(
        python, "-m", "mlx_lm", "server",
        "--model", modelName,
        "--host", "127.0.0.1",
        "--port", port.toString(),
        // mlx_lm.server stops at 512 tokens unless the request says otherwise.
        "--max-tokens", maxTokens.toString(),
    )

    override suspend fun startServer(modelPath: Path, embeddingMode: Boolean): LocalAIServer {
        require(!embeddingMode) { "MLX models can't be used for embeddings." }
        val python = MlxRuntime.python()
        val port = findFreePort()
        val maxTokens = AppConfig.localLlm.nPredict.takeIf { it > 0 } ?: AppConfig.localLlm.ctxSize
        val command = command(python, modelPath.fileName.toString(), port, maxTokens)

        log.info("Starting mlx_lm.server: {}", command.joinToString(" "))
        val builder = ProcessBuilderExt(command).directory(modelPath.parent.toFile()).redirectErrorStream(true)
        builder.environment()["HF_HUB_OFFLINE"] = "1"
        val process = try {
            builder.start()
        } catch (e: IOException) {
            throw IllegalStateException(
                "Could not start Python ($python): ${e.message ?: e.javaClass.simpleName}. Set local_llm.mlx_python in askimo.yml to a Python with ${MlxRuntime.PACKAGE}.",
                e,
            )
        }

        val recentOutput = ArrayDeque<String>()
        Thread({
            process.inputStream.bufferedReader().forEachLine { line ->
                log.trace("[mlx_lm.server] {}", line)
                // Our own readiness polls would push the real error out of the tail.
                if (!line.contains("GET /health")) {
                    synchronized(recentOutput) {
                        recentOutput.addLast(line)
                        if (recentOutput.size > RECENT_OUTPUT_LINES) recentOutput.removeFirst()
                    }
                }
            }
        }, "mlx-server-output-drain").apply { isDaemon = true }.start()

        // As in LlamaBackend: kill the child on any failure, cancellation included.
        var isReady = false
        try {
            waitUntilReady(port, process, recentOutput, python)
            isReady = true
        } finally {
            if (!isReady) process.destroyForcibly()
        }
        return MlxServer(process, port)
    }

    override fun stopServer(server: LocalAIServer) {
        val process = (server as MlxServer).process
        process.destroy()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly()
        }
    }

    /**
     * Waits for the server to listen, then for a one-token completion. `mlx_lm.server` answers
     * `/health` while it is still loading the model, so only a completion shows the model is
     * loaded, and a model it can't load fails here instead of on the user's first message.
     */
    private suspend fun waitUntilReady(port: Int, process: Process, recentOutput: ArrayDeque<String>, python: String) {
        val deadline = Instant.now().plusSeconds(READY_TIMEOUT_SECONDS)
        val base = "http://127.0.0.1:$port"
        while (Instant.now().isBefore(deadline)) {
            check(process.isAlive) { failure("exited before it was ready (exit code ${process.exitValue()})", recentOutput, python) }
            val health = send(HttpRequest.newBuilder(URI("$base/health")).timeout(Duration.ofSeconds(2)).GET())
            // 503 means its generation thread died, e.g. on a model it can't load.
            check(health != 503) { failure("could not load the model (health check: HTTP 503)", recentOutput, python) }
            if (health == 200) {
                val probe = HttpRequest.newBuilder(URI("$base/v1/completions"))
                    .timeout(Duration.between(Instant.now(), deadline).coerceAtLeast(Duration.ofSeconds(1)))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"prompt":"Hi","max_tokens":1}"""))
                val status = send(probe)
                check(status == 200) { failure("could not load the model (HTTP ${status ?: "no answer"})", recentOutput, python) }
                return
            }
            delay(READY_POLL_INTERVAL_MS.milliseconds)
        }
        error(failure("was not ready within ${READY_TIMEOUT_SECONDS}s", recentOutput, python))
    }

    /** The response status, or `null` if there was no answer. Suspends (cancellably) instead of blocking, since the probe can last the whole load. */
    private suspend fun send(request: HttpRequest.Builder): Int? = try {
        http.sendAsync(request.build(), HttpResponse.BodyHandlers.discarding()).await().statusCode()
    } catch (_: IOException) {
        null
    }

    private fun failure(what: String, recentOutput: ArrayDeque<String>, python: String): String {
        val lines = synchronized(recentOutput) { recentOutput.toList() }
        val hint = if (lines.any { it.contains("No module named") && it.contains("mlx") }) {
            "${MlxRuntime.PACKAGE} is not installed for $python. Install it from Settings > Local LLM.\n\n"
        } else {
            ""
        }
        val tail = if (lines.isEmpty()) "(no output captured)" else "Last output:\n" + lines.joinToString("\n")
        return "${hint}mlx_lm.server $what.\n$tail"
    }
}
