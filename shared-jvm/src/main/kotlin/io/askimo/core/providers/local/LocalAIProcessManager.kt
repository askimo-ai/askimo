/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.local

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.askimo.core.config.AppConfig
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.LlamaServerStartFailedEvent
import io.askimo.core.logging.logger
import io.askimo.core.providers.llama.LlamaModelEntry
import io.askimo.core.util.appJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.milliseconds

/**
 * Stable local endpoint the "Local LLM (built-in)" provider talks to (via
 * `OpenAiCompatibleTemplate.ASKIMO_LOCAL_LLM`) — one host for all models, Ollama/LM
 * Studio-style, without requiring either to be installed.
 *
 * The engines behind it are [LocalAIBackend]s, picked by [LocalAIBackendSelector]: llama.cpp
 * everywhere, plus MLX on Apple Silicon. A request runs on the first engine that has the model it
 * names, so each slot can switch engine when it switches model. An engine knows its models and how
 * to start and stop a server for one; this class owns everything else.
 *
 * Runs up to two server child processes — one [ChildSlot] for chat, one for
 * embeddings — each with its own mutex/port/lifecycle, so a chat request and an embedding
 * request never contend for the same process (e.g. a RAG indexing job can't starve an
 * in-flight chat response). Swaps only happen *within* a slot (switching chat models);
 * embedding models stay small enough to keep resident alongside a chat model.
 *
 * Acts as a tiny reverse proxy (plain JDK [HttpServer]/[HttpClient], no langchain4j) in front
 * of the two slots:
 * 1. Request arrives on [proxyBaseUrl].
 * 2. Proxy reads the body's `"model"` field ([LlamaModelEntry.fileName]) and routes by path
 *    (`/v1/embeddings` → embedding slot).
 * 3. If the target slot is loaded with a different model, its process is stopped (draining
 *    in-flight requests — see [DRAIN_TIMEOUT_SECONDS]) and a new one is started on an ephemeral
 *    port, waiting until it is ready (see [LocalAIBackend.startServer]).
 * 4. Request is forwarded and the response streamed back verbatim (including SSE).
 *
 * Each slot auto-unloads after [IDLE_UNLOAD_TIMEOUT_MINUTES] idle to free RAM — a fixed
 * constant for now, may become user-configurable later.
 */

object LocalAIProcessManager {

    private val log = logger<LocalAIProcessManager>()

    /** Replaces [LocalAIBackendSelector]'s engines. Only set by tests, while no model is loaded. */
    @Volatile internal var backendsOverride: List<LocalAIBackend>? = null

    /** Engines to look a model up in, in order. */
    private val backends: List<LocalAIBackend> get() = backendsOverride ?: LocalAIBackendSelector.backends()

    /** A downloaded model and the engine that runs it. */
    private class ResolvedModel(val backend: LocalAIBackend, val file: LocalAIModelFile)

    private fun resolve(lookup: (LocalAIBackend) -> LocalAIModelFile?): ResolvedModel? = backends.firstNotNullOfOrNull { backend -> lookup(backend)?.let { ResolvedModel(backend, it) } }

    /** How long an idle child process is left resident before being stopped to free RAM. */
    const val IDLE_UNLOAD_TIMEOUT_MINUTES: Long = 10

    /**
     * How long [stopSlotLocked] waits for in-flight requests against a slot's *current* child
     * process to finish before killing it to start a swap. Guards against a response being
     * truncated mid-flight by a same-slot swap (e.g. user switches chat model while a response
     * is streaming). Generous since this only delays a swap, never blocks it forever (see the
     * force-stop fallback after the deadline).
     */
    private const val DRAIN_TIMEOUT_SECONDS = 60L
    private const val DRAIN_POLL_INTERVAL_MS = 100L

    /** HTTP header browsers attach to cross-origin requests; rejected in [handleProxyRequest]. */
    private const val REJECTED_ORIGIN_HEADER = "Origin"

    private val forwardClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    @Volatile private var proxyServer: HttpServer? = null

    @Volatile private var proxyExecutor: ExecutorService? = null

    @Volatile private var proxyPort: Int = -1

    /** Observable running state of a child process, for Settings UI. */
    data class LocalAIServerStatus(
        val isRunning: Boolean = false,
        val modelFileName: String? = null,
        val isEmbeddingMode: Boolean = false,
        /** Local port the running child process is bound to (not the stable [proxyBaseUrl] port). */
        val port: Int? = null,
        /**
         * True while this slot is stopping its current process and/or starting a new one for
         * [loadingModelFileName] — covers a manual Settings click, the last-used-model restore on
         * app launch, and the on-demand swap on first request (see [ensureModelLoaded]). Single
         * source of truth per slot so every consumer sees the same in-progress state instead of
         * drifting out of sync during a (sometimes multi-minute) model load.
         */
        val isLoading: Boolean = false,
        /** Which model is being loaded while [isLoading] is true; null otherwise. */
        val loadingModelFileName: String? = null,
        /** [LocalAIBackend.engineName] of the running process (e.g. `mlx`), or null if none runs. */
        val engineName: String? = null,
    )

    /**
     * All mutable state for one independently-managed child process. See the
     * class doc for why chat and embedding each get their own slot instead of sharing one.
     */
    private class ChildSlot(val isEmbeddingMode: Boolean) {
        val mutex = Mutex()

        @Volatile var server: LocalAIServer? = null

        /** Engine that started [server]. */
        @Volatile var backend: LocalAIBackend? = null

        @Volatile var modelFileName: String? = null

        @Volatile var lastUsedAt: Instant = Instant.now()

        /**
         * Number of requests currently forwarding a response from this slot's child process.
         * Incremented right before returning the port from [ensureModelLoaded] (still holding
         * [mutex]), decremented once forwarding finishes. [stopSlotLocked] waits for this to
         * drain before killing the process.
         */
        val activeRequestCount = java.util.concurrent.atomic.AtomicInteger(0)

        val status = MutableStateFlow(LocalAIServerStatus(isEmbeddingMode = isEmbeddingMode))

        /**
         * Whether the live child process already serves [fileName]. [launchVariant] is compared
         * too, so a catalog change to a model's launch setting (e.g. its pooling type) forces a
         * real restart instead of reusing a stale process started with the old one.
         */
        fun isServing(model: ResolvedModel, fileName: String): Boolean {
            val current = server ?: return false
            return current.isAlive && backend === model.backend && modelFileName == fileName && current.launchVariant == model.file.launchVariant
        }
    }

    private val chatSlot = ChildSlot(isEmbeddingMode = false)
    private val embeddingSlot = ChildSlot(isEmbeddingMode = true)

    private fun slotFor(embeddingMode: Boolean): ChildSlot = if (embeddingMode) embeddingSlot else chatSlot

    /** Collect this from Settings UI to show whether the chat engine is running and which model is loaded. */
    val status: StateFlow<LocalAIServerStatus> = chatSlot.status.asStateFlow()

    /**
     * Observable running state of the stable reverse-proxy endpoint itself, independent of
     * whether any model is currently loaded — see [startProxy]. Settings UI uses this
     * to show "server reachable on port N" even before any `.gguf` model has been downloaded.
     */
    data class ProxyStatus(
        val isRunning: Boolean = false,
        val port: Int? = null,
    )

    private val _proxyStatus = MutableStateFlow(ProxyStatus())

    /** Collect this from Settings UI to show whether the stable reverse-proxy port is listening. */
    val proxyStatus: StateFlow<ProxyStatus> = _proxyStatus.asStateFlow()

    /**
     * True once the user has explicitly stopped the engine (footer pill or Settings binary
     * switch) — gates [proxyBaseUrl] so that merely *constructing* a chat/embedding client
     * (which happens on every app launch, provider selection, and background session
     * pre-creation) never silently resurrects a proxy the user turned off. Without this, "Stop"
     * was immediately undone by the next chat message rebuilding its client. Reset to `false` by
     * [startProxy], so explicit Start always wins.
     */
    @Volatile private var wasEngineManuallyStopped = false

    /**
     * The stable local endpoint to configure as the `baseUrl` for the built-in local LLM
     * provider. Starts the reverse proxy (not the child process — that only starts lazily
     * on first real request) on first access — unless the user explicitly stopped the engine
     * (see [wasEngineManuallyStopped]), in which case this still returns the last-known (now
     * unreachable) URL rather than silently restarting it, so the next request fails with a
     * clear "connection refused"-style error instead of quietly reviving a stopped engine.
     */
    val proxyBaseUrl: String
        get() {
            if (!wasEngineManuallyStopped) {
                ensureProxyStarted()
            }
            return "http://127.0.0.1:$proxyPort/v1"
        }

    /**
     * Starts the stable reverse-proxy endpoint (if not already running), **without** requiring
     * any model to be downloaded or loaded — this is what "start/stop the server" means from a
     * user's perspective (see the class doc). Lets Settings UI mark "Local LLM" as reachable, and
     * the AI Provider wizard's "Test Connection" step succeed (empty model list via
     * [writeModelsList]), as soon as the engine binary is downloaded — the actual server
     * child process(es) are a separate concern (see [loadModel]/[unloadModel]/[unloadModels])
     * that still only start once a real request names a downloaded model, or the user picks one
     * in Settings. Clears [wasEngineManuallyStopped] — an explicit Start always undoes a prior Stop.
     */
    fun startProxy() {
        wasEngineManuallyStopped = false
        ensureProxyStarted()
    }

    /**
     * Stops the server from the user's perspective: unloads any resident chat/embedding model
     * and shuts down the reverse-proxy endpoint, so [proxyBaseUrl] binds a fresh port if accessed
     * again. Used by the Settings "Local LLM" binary switch's "off" position — contrast with
     * [unloadModel]/[unloadModels], which only free a model's process while leaving the proxy up.
     * Sets [wasEngineManuallyStopped] so it stays stopped until [startProxy] is called again.
     */
    suspend fun stopProxy() {
        wasEngineManuallyStopped = true
        unloadModels()
        proxyServer?.stop(1)
        proxyServer = null
        // HttpServer.stop() only stops accepting connections/exchanges — it never touches a
        // caller-supplied executor (see HttpServer.setExecutor's docs), so without this every
        // stop/start cycle leaked another cached thread pool, and its worker threads (non-daemon
        // by default) could delay JVM exit.
        proxyExecutor?.shutdownNow()
        proxyExecutor = null
        _proxyStatus.value = ProxyStatus()
    }

    // ── Proxy lifecycle ──────────────────────────────────────────────────────────────────────

    @Synchronized
    private fun ensureProxyStarted() {
        if (proxyServer != null) return

        // Pick a free port only once per app launch, then reuse it on every subsequent
        // Stop→Start — never re-randomize it. Langchain4j clients bake proxyBaseUrl in at
        // construction time and are cached (ChatSessionService); picking a new port on restart
        // would leave previously-built clients pointed at a dead port with no recovery short of
        // reselecting the model or restarting the app.
        if (proxyPort == -1) {
            proxyPort = findFreePort()
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", proxyPort), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.createContext("/") { exchange -> handleProxyRequest(exchange) }
        server.start()
        proxyServer = server
        proxyExecutor = executor
        _proxyStatus.value = ProxyStatus(isRunning = true, port = proxyPort)
        log.info("llama local-LLM reverse proxy listening on 127.0.0.1:{}", proxyPort)

        startIdleWatcherIfNeeded()
    }

    private var hasIdleWatcherStarted = false

    private fun startIdleWatcherIfNeeded() {
        if (hasIdleWatcherStarted) return
        hasIdleWatcherStarted = true
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            while (isActive) {
                delay(Duration.ofMinutes(1).toMillis().milliseconds)
                checkIdleSlot(chatSlot)
                checkIdleSlot(embeddingSlot)
            }
        }
    }

    private suspend fun checkIdleSlot(slot: ChildSlot) {
        // Cheap pre-check outside the lock; the real idle + zero-active-request check happens
        // again below under the mutex, since lastUsedAt is set when forwarding *starts*, not
        // finishes — otherwise a still-streaming request past the timeout gets force-killed.
        val idleFor = Duration.between(slot.lastUsedAt, Instant.now())
        if (slot.server != null && idleFor.toMinutes() >= IDLE_UNLOAD_TIMEOUT_MINUTES) {
            slot.mutex.withLock {
                val isStillIdle = Duration.between(slot.lastUsedAt, Instant.now()).toMinutes() >= IDLE_UNLOAD_TIMEOUT_MINUTES
                if (slot.server != null && isStillIdle && slot.activeRequestCount.get() == 0) {
                    log.info(
                        "{} ({}) idle for {} minutes — stopping to free memory",
                        slot.backend?.serverName,
                        if (slot.isEmbeddingMode) "embedding" else "chat",
                        idleFor.toMinutes(),
                    )
                    stopSlotLocked(slot)
                }
            }
        }
    }

    /**
     * Stops the reverse proxy and both child processes. Blocking — never call from a UI/Compose
     * dispatcher thread that a slot-mutex-holding coroutine (e.g. a suspended `loadModel()`
     * health-check) might need to resume on, or this deadlocks. See `Main.kt`'s `performExit`,
     * which calls the suspend [stopProxy] directly on a background dispatcher instead.
     */
    fun shutdown() {
        runBlocking { stopProxy() }
    }

    // ── Manual control (Settings UI "Local LLM" page) ───────────────────────────────────────

    /**
     * Loads (or swaps to) [entry] in its corresponding slot (chat or embedding) — used by the
     * Settings "Local LLM" page's Select/Start button, independent of the proxy's own lifecycle
     * (see [startProxy]/[stopProxy]). Throws if the binary or the model file isn't downloaded yet.
     * Also posts a [LlamaServerStartFailedEvent] if the child process itself fails to start or
     * become healthy — see [ensureModelLoaded] for the equivalent on-demand-request path.
     */
    suspend fun loadModel(entry: LlamaModelEntry) {
        val model = resolve { it.findModel(entry) } ?: error("Model \"${entry.fileName}\" is not downloaded.")
        model.file.validationError?.let { error(it) }
        val slot = slotFor(entry.isEmbedding)
        slot.mutex.withLock {
            if (!slot.isServing(model, entry.fileName)) {
                slot.status.value = slot.status.value.copy(isLoading = true, loadingModelFileName = entry.fileName)
                try {
                    stopSlotLocked(slot)
                    startSlotLocked(slot, model, entry.isEmbedding)
                } catch (e: CancellationException) {
                    // Not a real startup failure — the Settings page's last-used-model warm-up runs
                    // this from a LaunchedEffect (see localLlmBinaryCard), so leaving/recomposing
                    // that effect cancels this coroutine normally. CancellationException is a
                    // subclass of Exception, so without this it'd otherwise be caught below and
                    // misreported as the child process failing to start.
                    throw e
                } catch (e: Exception) {
                    EventBus.post(
                        LlamaServerStartFailedEvent(
                            modelFileName = entry.fileName,
                            isEmbedding = entry.isEmbedding,
                            cause = e,
                        ),
                    )
                    throw e
                } finally {
                    if (slot.status.value.isLoading) {
                        slot.status.value = slot.status.value.copy(isLoading = false, loadingModelFileName = null)
                    }
                }
            }
        }
    }

    /** Unloads both the chat and embedding child processes — the proxy itself stays up; see [stopProxy] to also stop it. */
    suspend fun unloadModels() {
        chatSlot.mutex.withLock { stopSlotLocked(chatSlot) }
        embeddingSlot.mutex.withLock { stopSlotLocked(embeddingSlot) }
    }

    /** Unloads only the chat or only the embedding child process — see [unloadModels] to unload both. */
    suspend fun unloadModel(embeddingMode: Boolean) {
        val slot = slotFor(embeddingMode)
        slot.mutex.withLock { stopSlotLocked(slot) }
    }

    /**
     * Deletes [entry]'s downloaded model file, first unloading *every* slot currently serving
     * it and waiting for full termination. Deliberately does not trust [LlamaModelEntry.isEmbedding]
     * to pick a single slot: that's static catalog metadata, whereas which slot a file actually
     * loaded into is decided dynamically by the request path that last loaded it (chat vs.
     * `/embeddings` — see `ensureModelLoaded`) and can disagree with the catalog (e.g. a
     * chat-tagged model manually used for embeddings, or a non-catalog fallback file). Checking
     * both slots' live `modelFileName` instead of `entry.isEmbedding` avoids unloading the wrong
     * slot, which would otherwise throw on Windows (the actually-open file stays locked) and
     * leave a process serving a now-unlinked file on Unix.
     */
    suspend fun deleteModel(entry: LlamaModelEntry) {
        for (slot in listOf(chatSlot, embeddingSlot)) {
            slot.mutex.withLock {
                if (slot.modelFileName == entry.fileName) stopSlotLocked(slot)
            }
        }
        // Each engine deletes only its own files, so asking every one needs no lookup.
        backends.forEach { it.deleteModel(entry) }
    }

    // ── Request handling ─────────────────────────────────────────────────────────────────────

    /**
     * Security note: this proxy is unauthenticated and trusts any client that can reach
     * 127.0.0.1 — acceptable for a loopback-only endpoint talking to our own in-process
     * langchain4j clients, but it also means a malicious web page could issue a simple
     * cross-origin `POST` here (e.g. via `fetch`) and trigger multi-GB model loading/inference
     * as a side effect, even though CORS still blocks that page from *reading* the response
     * (classic DNS-rebinding/CSRF-style risk against local servers). [REJECTED_ORIGIN_HEADER]
     * below rejects exactly that: browsers always attach an `Origin` header to cross-origin
     * fetch/XHR requests, whereas our own JDK [HttpClient]-based callers never send one — so any
     * request carrying it is dropped before being dispatched to a child process. A same-origin
     * page (e.g. one actually served from 127.0.0.1) could still omit `Origin` and slip through;
     * a per-run shared-secret header would close that gap too, but isn't implemented yet since
     * nothing is currently served from this host besides the proxy itself.
     */
    private fun handleProxyRequest(exchange: HttpExchange) {
        var acquiredSlot: ChildSlot? = null
        try {
            if (exchange.requestHeaders.containsKey(REJECTED_ORIGIN_HEADER)) {
                writeError(exchange, 403, "Cross-origin requests are not allowed.")
                return
            }

            val path = exchange.requestURI.path
            val method = exchange.requestMethod.uppercase()

            // GET/HEAD "/models" has no request body, so it can't carry a "model" field to route
            // on — used by the AI Provider wizard's "Test Connection" step and model picker.
            // Answer directly from the downloaded catalog instead of requiring a running process.
            if ((method == "GET" || method == "HEAD") && path.trimEnd('/').endsWith("/models")) {
                writeModelsList(exchange)
                return
            }

            val bodyBytes = exchange.requestBody.readBytes()
            val isEmbeddingRequest = path.contains("/embeddings")
            val modelFileName = extractModelFileName(bodyBytes)

            if (modelFileName == null) {
                writeError(exchange, 400, "Request body is missing a \"model\" field naming a downloaded .gguf file.")
                return
            }

            val model = resolve { it.findModel(modelFileName, isEmbeddingRequest) }
            if (model == null) {
                writeError(
                    exchange,
                    404,
                    "Model \"$modelFileName\" is not downloaded. Download it from Settings > AI Provider first.",
                )
                return
            }

            model.file.validationError?.let { message ->
                writeError(exchange, 500, message)
                return
            }

            val slot = slotFor(isEmbeddingRequest)
            val targetPort = try {
                runBlocking { ensureModelLoaded(slot, model, isEmbeddingRequest) }
            } catch (e: Exception) {
                log.warn("{} failed to load model \"{}\": {}", model.backend.serverName, modelFileName, e.message, e)
                EventBus.post(
                    LlamaServerStartFailedEvent(
                        modelFileName = modelFileName,
                        isEmbedding = isEmbeddingRequest,
                        cause = e,
                    ),
                )
                writeError(exchange, 502, "Local LLM proxy error: ${e.message ?: e.javaClass.simpleName}")
                return
            }
            acquiredSlot = slot
            forwardRequest(exchange, targetPort, bodyBytes)
        } catch (e: Exception) {
            log.warn("llama proxy request failed: {}", e.message, e)
            val _ = runCatching { writeError(exchange, 502, "Local LLM proxy error: ${e.message ?: e.javaClass.simpleName}") }
        } finally {
            acquiredSlot?.run { activeRequestCount.decrementAndGet() }
            exchange.close()
        }
    }

    /**
     * Synthesizes an OpenAI-style `GET /models` response listing every model actually on disk —
     * see [LocalAIBackend.listDownloadedModelNames].
     */
    private fun writeModelsList(exchange: HttpExchange) {
        val data = backends.flatMap { backend -> backend.listDownloadedModelNames().map { it to backend.engineName } }
            .joinToString(",") { (fileName, engineName) ->
                """{"id":"${escapeJsonString(fileName)}","object":"model","created":0,"owned_by":"$engineName"}"""
            }
        val body = """{"object":"list","data":[$data]}""".toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    private fun extractModelFileName(bodyBytes: ByteArray): String? {
        if (bodyBytes.isEmpty()) return null
        return try {
            val json = appJson.parseToJsonElement(String(bodyBytes, Charsets.UTF_8))
            json.jsonObject["model"]?.run { jsonPrimitive.contentOrNull }
        } catch (_: Exception) {
            null
        }
    }

    private fun forwardRequest(exchange: HttpExchange, targetPort: Int, bodyBytes: ByteArray) {
        val targetUri = URI("http://127.0.0.1:$targetPort${exchange.requestURI.path}${exchange.requestURI.rawQuery?.let { "?$it" }.orEmpty()}")
        val requestBuilder = HttpRequest.newBuilder(targetUri)
            // Mirrors the outer, client-facing timeout so raising it actually extends how long a
            // slow local prefill/generation is allowed to take end-to-end. Previously hardcoded
            // to 10 minutes, which silently capped every request regardless of this setting.
            .timeout(Duration.ofSeconds(AppConfig.models.requestTimeoutInSeconds))

        exchange.requestHeaders.forEach { (name, values) ->
            if (!name.equals("Host", ignoreCase = true) && !name.equals("Content-Length", ignoreCase = true)) {
                values.forEach { value -> val _ = runCatching { requestBuilder.header(name, value) } }
            }
        }

        val method = exchange.requestMethod.uppercase()
        val bodyPublisher = if (method == "GET" || method == "HEAD" || bodyBytes.isEmpty()) {
            HttpRequest.BodyPublishers.noBody()
        } else {
            HttpRequest.BodyPublishers.ofByteArray(bodyBytes)
        }
        requestBuilder.method(method, bodyPublisher)

        val response = forwardClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofInputStream())

        val responseHeaders = exchange.responseHeaders
        response.headers().map().forEach { (name, values) ->
            if (!name.equals("Transfer-Encoding", ignoreCase = true) && !name.equals("Content-Length", ignoreCase = true)) {
                values.forEach { value -> responseHeaders.add(name, value) }
            }
        }

        exchange.sendResponseHeaders(response.statusCode(), 0)
        response.body().use { input -> input.copyTo(exchange.responseBody) }
    }

    private fun writeError(exchange: HttpExchange, status: Int, message: String) {
        val body = """{"error":{"message":"${escapeJsonString(message)}"}}""".toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    /** Minimal JSON string escaping for values embedded in a hand-built JSON response body. */
    private fun escapeJsonString(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

    // ── Child process swap logic ─────────────────────────────────────────────────────────────

    /**
     * Ensures [slot]'s child process is serving [model], swapping out any different
     * currently-loaded model in that slot first. Returns the child process's internal port once
     * ready. Only ever contends with other requests targeting the *same* slot — see class doc.
     */
    private suspend fun ensureModelLoaded(slot: ChildSlot, model: ResolvedModel, embeddingMode: Boolean): Int = slot.mutex.withLock {
        slot.lastUsedAt = Instant.now()
        val fileName = model.file.path.fileName.toString()

        if (!slot.isServing(model, fileName)) {
            slot.status.value = slot.status.value.copy(isLoading = true, loadingModelFileName = fileName)
            try {
                stopSlotLocked(slot)
                startSlotLocked(slot, model, embeddingMode)
            } finally {
                if (slot.status.value.isLoading) {
                    slot.status.value = slot.status.value.copy(isLoading = false, loadingModelFileName = null)
                }
            }
        }
        slot.activeRequestCount.incrementAndGet()
        checkNotNull(slot.server).port
    }

    private suspend fun stopSlotLocked(slot: ChildSlot) {
        val server = slot.server ?: return
        if (slot.activeRequestCount.get() > 0) {
            val deadline = Instant.now().plusSeconds(DRAIN_TIMEOUT_SECONDS)
            while (slot.activeRequestCount.get() > 0 && Instant.now().isBefore(deadline)) {
                delay(DRAIN_POLL_INTERVAL_MS.milliseconds)
            }
            if (slot.activeRequestCount.get() > 0) {
                log.warn(
                    "Stopping {} ({}) with {} still-active request(s) after waiting {}s — " +
                        "forcing stop anyway (in-flight connection(s) may be interrupted)",
                    slot.backend?.serverName,
                    if (slot.isEmbeddingMode) "embedding" else "chat",
                    slot.activeRequestCount.get(),
                    DRAIN_TIMEOUT_SECONDS,
                )
            }
        }
        log.info("Stopping {} child process (was serving {})", slot.backend?.serverName, slot.modelFileName)
        checkNotNull(slot.backend).stopServer(server)
        slot.server = null
        slot.backend = null
        slot.modelFileName = null
        // Preserve loading/loadingModelFileName (set by the caller swapping models) instead of
        // resetting status — otherwise the "loading" indicator would flicker off between the
        // stop-old-process phase and the new process starting to load.
        slot.status.value = slot.status.value.copy(isRunning = false, modelFileName = null, port = null, engineName = null)
        logSlotStatuses()
    }

    private suspend fun startSlotLocked(slot: ChildSlot, model: ResolvedModel, embeddingMode: Boolean) {
        val server = model.backend.startServer(model.file.path, embeddingMode)
        slot.server = server
        slot.backend = model.backend
        slot.modelFileName = model.file.path.fileName.toString()
        slot.status.value = LocalAIServerStatus(
            isRunning = true,
            modelFileName = slot.modelFileName,
            isEmbeddingMode = embeddingMode,
            port = server.port,
            engineName = model.backend.engineName,
        )
        logSlotStatuses()
        // Persists whichever model actually became resident in this slot — covers both manual
        // Select/Start clicks and automatic swaps from a real request (see ensureModelLoaded) —
        // so the next app launch can restore it automatically. See AppConfig.LocalLlmConfig's doc.
        AppConfig.updateField("localLlm.lastSelectedModelFileName", slot.modelFileName.orEmpty())
        AppConfig.updateField("localLlm.lastSelectedModelIsEmbedding", embeddingMode)
    }

    /** Logs the current status of both the chat and embedding slots together — call after any state change worth observing. */
    private fun logSlotStatuses() {
        log.info(
            "Local LLM slots — chat: engine={}, running={}, model={}, port={}, loading={} (loadingModel={}); " +
                "embedding: engine={}, running={}, model={}, port={}, loading={} (loadingModel={})",
            chatSlot.status.value.engineName,
            chatSlot.status.value.isRunning,
            chatSlot.status.value.modelFileName,
            chatSlot.status.value.port,
            chatSlot.status.value.isLoading,
            chatSlot.status.value.loadingModelFileName,
            embeddingSlot.status.value.engineName,
            embeddingSlot.status.value.isRunning,
            embeddingSlot.status.value.modelFileName,
            embeddingSlot.status.value.port,
            embeddingSlot.status.value.isLoading,
            embeddingSlot.status.value.loadingModelFileName,
        )
    }
}
