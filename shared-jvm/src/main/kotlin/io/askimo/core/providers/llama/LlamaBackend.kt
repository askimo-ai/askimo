/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.llama

import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.providers.local.LocalAIBackend
import io.askimo.core.providers.local.LocalAIModelFile
import io.askimo.core.providers.local.LocalAIProcessManager
import io.askimo.core.providers.local.LocalAIServer
import io.askimo.core.providers.local.findFreePort
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.core.util.httpGet
import kotlinx.coroutines.delay
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

/**
 * [LocalAIBackend] running llama.cpp's `llama-server` on `.gguf` models. The binary comes from
 * [LlamaServerDownloader], the models from [LlamaModelDownloader].
 */
object LlamaBackend : LocalAIBackend {

    private val log = logger<LlamaBackend>()

    /**
     * How long [startServer] polls `/health` before giving up and killing the child process.
     * Must comfortably cover loading a multi-GB `.gguf` file into RAM on CPU-only hardware — 60s
     * proved too short for larger catalog tiers on slower disks/CPUs. Deliberately generous since
     * this only delays detecting a genuinely rare broken binary/model; a slow-but-working load is
     * the common case being protected here.
     */
    private const val HEALTH_CHECK_TIMEOUT_SECONDS = 300L
    private const val HEALTH_CHECK_POLL_INTERVAL_MS = 300L

    /** Number of recent lines of a child process's merged stdout/stderr kept for crash diagnostics — see [recentOutputTail]. */
    private const val RECENT_OUTPUT_LINES = 40

    /** Number of CPU threads passed to `llama-server` — defaults to all available cores. */
    private val DEFAULT_THREADS = Runtime.getRuntime().availableProcessors()

    private class LlamaServer(
        val process: Process,
        override val port: Int,
        override val launchVariant: String?,
    ) : LocalAIServer {
        override val isAlive: Boolean get() = process.isAlive
    }

    override val serverName = "llama-server"

    override val engineName = "llama.cpp"

    /**
     * Every `.gguf` file actually present under [AskimoHome.llamaModelsDir] — not just
     * [LlamaModelCatalog.allEntries]. Dynamically discovered downloads (Hugging Face browser
     * search results) and manually dropped-in files are intentionally absent from the curated
     * catalog, but still need to show up here: this is what the "Local LLM (built-in)"
     * provider's model picker lists from, so a catalog-only response would make those models
     * undownloadable from a user's perspective despite the file already being on disk.
     */
    override fun listDownloadedModelNames(): List<String> {
        val modelsDir = AskimoHome.llamaModelsDir()
        if (!Files.isDirectory(modelsDir)) return emptyList()
        return Files.list(modelsDir).use { paths ->
            paths
                .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".gguf", ignoreCase = true) }
                .map { it.fileName.toString() }
                .sorted()
                .toList()
        }
    }

    override fun findModel(entry: LlamaModelEntry): LocalAIModelFile? {
        val path = LlamaModelDownloader.modelPath(entry)
        if (!Files.exists(path)) return null
        return LocalAIModelFile(
            path = path,
            launchVariant = if (entry.isEmbedding) entry.poolingType else null,
            validationError = LlamaModelDownloader.validationError(entry),
        )
    }

    override fun findModel(modelName: String, embeddingMode: Boolean): LocalAIModelFile? {
        val entry = LlamaModelCatalog.fromFileName(modelName)
        val path = entry?.let { LlamaModelDownloader.modelPath(it) } ?: AskimoHomeModelsFallback.resolve(modelName)
        if (path == null || !Files.exists(path)) return null
        // Catches a corrupted/truncated file before handing it to llama-server, which would
        // otherwise fail with an opaque "exited before becoming healthy" error — see
        // LlamaModelDownloader.validationError's doc.
        val validationError = when {
            entry != null -> LlamaModelDownloader.validationError(entry)

            // Non-catalog fallback file with no known approxSizeBytes — still catch the
            // unambiguous zero-byte/interrupted case.
            Files.size(path) == 0L -> "Model \"$modelName\" is empty (0 bytes) — likely an interrupted download."

            else -> null
        }
        return LocalAIModelFile(path, poolingTypeFor(path.fileName.toString(), embeddingMode), validationError)
    }

    override fun deleteModel(entry: LlamaModelEntry): Unit = LlamaModelDownloader.delete(entry)

    private fun poolingTypeFor(fileName: String, embeddingMode: Boolean): String? = if (embeddingMode) LlamaModelCatalog.fromFileName(fileName)?.poolingType ?: "mean" else null

    override suspend fun startServer(modelPath: Path, embeddingMode: Boolean): LocalAIServer {
        val platform = LlamaServerCatalog.detectCurrentPlatform()
            ?: error("Unsupported OS/architecture for the built-in local LLM provider.")
        val exe = LlamaServerDownloader.executablePath(platform)
        if (!Files.exists(exe)) {
            error("llama-server binary is not downloaded. Download it from Settings > AI Provider first.")
        }

        val port = findFreePort()
        // Pooling type is model-specific — bi-encoders (e.g. nomic-embed-text) need "mean",
        // decoder-only/causal models (e.g. Qwen3-Embedding) need "last". See
        // LlamaModelEntry.poolingType for why getting this wrong produces NaN embeddings
        // (silently serialized as JSON null, crashing langchain4j). Computed up front so it can
        // also be returned as the server's launchVariant below, for change detection.
        val poolingType = poolingTypeFor(modelPath.fileName.toString(), embeddingMode)
        val command = buildList {
            add(exe.toAbsolutePath().toString())
            add("--model")
            add(modelPath.toAbsolutePath().toString())
            add("--port")
            add(port.toString())
            add("--host")
            add("127.0.0.1")
            add("--ctx-size")
            // See AppConfig.LocalLlmConfig.ctxSize's doc for why this must be bounded instead of
            // left at the model's native training context (can be 128K+ tokens, causing severe
            // CPU memory pressure / apparent hangs). User-configurable from Settings > Local LLM.
            add(AppConfig.localLlm.ctxSize.toString())
            add("--threads")
            add(DEFAULT_THREADS.toString())
            add("--batch-size")
            add(AppConfig.localLlm.batchSize.toString())
            add("--ubatch-size")
            add(AppConfig.localLlm.ubatchSize.toString())
            // Dormant until a GPU-enabled catalog build exists (see LocalLlmConfig.nGpuLayers's
            // doc) — only pass the flag when > 0 so CPU-only builds aren't handed an arg they'd
            // reject.
            if (AppConfig.localLlm.nGpuLayers > 0) {
                add("--n-gpu-layers")
                add(AppConfig.localLlm.nGpuLayers.toString())
            }
            add("--cache-type-k")
            add(AppConfig.localLlm.cacheTypeK)
            add("--cache-type-v")
            add(AppConfig.localLlm.cacheTypeV)
            // llama-server requires flash attention whenever either KV-cache type is quantized
            // (non-"f16") — forced on in that case regardless of the user's flashAttn setting,
            // since it's a hard correctness requirement, not a preference.
            //
            // --flash-attn takes an explicit value (on/off/auto) on current builds (older
            // releases used a bare boolean switch) — passing no value makes the CLI parser
            // swallow the *next* argument as its value instead, so a value must always be given.
            val isCacheQuantized = AppConfig.localLlm.cacheTypeK != "f16" || AppConfig.localLlm.cacheTypeV != "f16"
            add("--flash-attn")
            add(
                when {
                    isCacheQuantized -> "on"
                    AppConfig.localLlm.isFlashAttnEnabled -> "auto"
                    else -> "off"
                },
            )
            if (AppConfig.localLlm.isMmapDisabled) {
                add("--no-mmap")
            }
            if (AppConfig.localLlm.isMlockEnabled) {
                add("--mlock")
            }
            if (AppConfig.localLlm.numParallel > 1) {
                add("--parallel")
                add(AppConfig.localLlm.numParallel.toString())
                if (AppConfig.localLlm.isContBatchingEnabled) {
                    add("--cont-batching")
                }
            }
            if (AppConfig.localLlm.isWarmupDisabled) {
                add("--no-warmup")
            }
            if (AppConfig.localLlm.numaMode.isNotBlank()) {
                add("--numa")
                add(AppConfig.localLlm.numaMode)
            }
            if (AppConfig.localLlm.nPredict != -1) {
                add("--n-predict")
                add(AppConfig.localLlm.nPredict.toString())
            }
            if (AppConfig.localLlm.ropeFreqBase != 0.0) {
                add("--rope-freq-base")
                add(AppConfig.localLlm.ropeFreqBase.toString())
            }
            if (AppConfig.localLlm.ropeFreqScale != 0.0) {
                add("--rope-freq-scale")
                add(AppConfig.localLlm.ropeFreqScale.toString())
            }
            add("--jinja")
            // poolingType is non-null exactly when embeddingMode (see its declaration above).
            if (poolingType != null) {
                add("--embedding")
                add("--pooling")
                add(poolingType)
            }
        }

        log.info("Starting llama-server: {}", command.joinToString(" "))
        val process = ProcessBuilderExt(command)
            .redirectErrorStream(true)
            .start()

        // Keeps the last few lines of the child's merged stdout/stderr so a crash before/during
        // the health check below surfaces the *actual* llama-server error (unsupported flag,
        // assertion failure, GGUF compatibility issue) instead of an opaque "exited before
        // becoming healthy (exit code N)" — see waitForHealthy.
        val recentOutput = ArrayDeque<String>()
        // Drain child output on a background thread so it never blocks on a full pipe buffer.
        Thread({
            process.inputStream.bufferedReader().forEachLine { line ->
                log.trace("[llama-server] {}", line)
                synchronized(recentOutput) {
                    recentOutput.addLast(line)
                    if (recentOutput.size > RECENT_OUTPUT_LINES) recentOutput.removeFirst()
                }
            }
        }, "llama-server-output-drain").apply { isDaemon = true }.start()

        // waitForHealthy's own destroyForcibly() only fires on its normal timeout path. If
        // this coroutine is cancelled while suspended here (e.g. Settings is navigated away
        // from mid-load), the caller never receives the process and the child leaks. Clean up in
        // `finally` (not a catch) so any failure — cancellation included — kills the child while
        // the original exception keeps propagating.
        var isHealthy = false
        try {
            waitForHealthy(port, process, recentOutput)
            isHealthy = true
        } finally {
            if (!isHealthy) process.destroyForcibly()
        }

        return LlamaServer(process, port, poolingType)
    }

    override fun stopServer(server: LocalAIServer) {
        val process = (server as LlamaServer).process
        process.destroy()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly()
        }
    }

    private suspend fun waitForHealthy(port: Int, process: Process, recentOutput: ArrayDeque<String>) {
        val deadline = Instant.now().plusSeconds(HEALTH_CHECK_TIMEOUT_SECONDS)
        while (Instant.now().isBefore(deadline)) {
            if (!process.isAlive) {
                error(
                    "${friendlyStartupErrorHintPrefix(recentOutput)}llama-server exited before becoming healthy " +
                        "(exit code ${process.exitValue()}).\n" + recentOutputTail(recentOutput),
                )
            }
            try {
                val (statusCode, _) = httpGet(
                    url = "http://127.0.0.1:$port/health",
                    connectTimeoutMs = 2_000,
                    readTimeoutMs = 2_000,
                )
                if (statusCode in 200..299) return
            } catch (_: Exception) {
                // Not ready yet — keep polling.
            }
            delay(HEALTH_CHECK_POLL_INTERVAL_MS.milliseconds)
        }
        process.destroyForcibly()
        error(
            "${friendlyStartupErrorHintPrefix(recentOutput)}llama-server did not become healthy within " +
                "${HEALTH_CHECK_TIMEOUT_SECONDS}s.\n" + recentOutputTail(recentOutput),
        )
    }

    /** Formats the last captured lines of a crashed child process's output for an error message. */
    private fun recentOutputTail(recentOutput: ArrayDeque<String>): String {
        val lines = synchronized(recentOutput) { recentOutput.toList() }
        return if (lines.isEmpty()) "(no output captured)" else "Last output:\n" + lines.joinToString("\n")
    }

    /**
     * Recognizes known-but-cryptic llama.cpp failure signatures in a crashed child process's
     * captured output and returns a user-friendly explanation (with a trailing blank line) to
     * prefix the raw error message with. Returns an empty string if nothing is recognized, so
     * the raw `llama-server` output tail always stays visible either way.
     */
    private fun friendlyStartupErrorHintPrefix(recentOutput: ArrayDeque<String>): String {
        val text = synchronized(recentOutput) { recentOutput.joinToString("\n") }
        val hint = when {
            text.contains("requires ctx_other to be set") || text.contains("eagle", ignoreCase = true) ->
                "This .gguf file looks like a speculative-decoding \"draft\" model (e.g. an EAGLE/EAGLE3 " +
                    "variant), not a standalone chat model. It can't be loaded by itself — delete it and " +
                    "download the base/instruct model instead (avoid file names containing \"eagle\", " +
                    "\"draft\", or \"speculative\")."

            text.contains("unknown model architecture") ->
                "llama.cpp doesn't recognize this model's architecture. It may be a non-text model (e.g. " +
                    "vision/audio-only), a multimodal projector/adapter file, or use an architecture not " +
                    "yet supported by the bundled llama-server build."

            text.contains("missing tensor") || text.contains("tensor not found") ->
                "This .gguf file appears to be incomplete or uses an unsupported quantization layout for " +
                    "this model's architecture."

            text.contains("unsupported GGUF") || text.contains("unknown pre-tokenizer") ->
                "This .gguf file uses a format/tokenizer this llama-server build doesn't support yet — try " +
                    "a different quantization or re-download the file in case it's outdated."

            else -> null
        }
        return if (hint == null) "" else "$hint\n\n"
    }
}

/**
 * Fallback resolution for a requested model file name that isn't in [LlamaModelCatalog] (e.g. a
 * user manually dropped an extra `.gguf` file into the models directory) — looked up directly by
 * file name under [AskimoHome.llamaModelsDir] instead of being rejected.
 *
 * `fileName` is attacker-controlled (it comes straight from the unauthenticated proxy request
 * body's `"model"` field — see `LocalAIProcessManager.handleProxyRequest`), so this must not
 * resolve it as an arbitrary path: an absolute path or a `../`-laden value would let a request
 * make `llama-server` attempt to open any existing file on disk the app process can read.
 * [resolve] therefore normalizes the candidate and requires it to still be a direct child of
 * [AskimoHome.llamaModelsDir] with a `.gguf` extension, returning `null` otherwise so the caller
 * reports a normal "not downloaded" error instead of touching the path at all.
 */
private object AskimoHomeModelsFallback {
    fun resolve(fileName: String): Path? {
        val modelsDir = AskimoHome.llamaModelsDir().toAbsolutePath().normalize()
        val candidate = modelsDir.resolve(fileName).normalize()
        if (candidate.parent != modelsDir) return null
        if (!candidate.fileName.toString().endsWith(".gguf", ignoreCase = true)) return null
        return candidate
    }
}

/**
 * Former name of [LocalAIProcessManager], from when llama.cpp was the only engine it could run.
 * Kept so existing users of this module keep compiling.
 */
typealias LlamaServerProcessManager = LocalAIProcessManager
