/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.local

import io.askimo.core.providers.llama.LlamaModelEntry
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Path

/**
 * Engine-specific half of the built-in local LLM: where its models live on disk, and how to
 * start and stop a server process for one of them. Everything that doesn't depend on the engine
 * (reverse proxy, chat/embedding slots, idle unload, drain on swap) stays in
 * [LocalAIProcessManager], which calls [startServer] and [stopServer] while holding the slot's
 * lock.
 *
 * A backend's server must expose the OpenAI-compatible `/v1` endpoints on `127.0.0.1`, since
 * [LocalAIProcessManager] forwards requests to it unchanged.
 */
interface LocalAIBackend {

    /** Name of the server process, used in logs (e.g. `llama-server`). */
    val serverName: String

    /** Reported as `owned_by` in the `GET /models` response (e.g. `llama.cpp`). */
    val engineName: String

    /** Names of every model on disk, sorted — the ids listed by `GET /models`. */
    fun listDownloadedModelNames(): List<String>

    /** Looks up the downloaded file of [entry], or `null` if it isn't on disk. */
    fun findModel(entry: LlamaModelEntry): LocalAIModelFile?

    /**
     * Looks up the downloaded model a proxy request named, or `null` if it isn't on disk.
     *
     * [modelName] comes straight from an unauthenticated request body, so implementations must
     * never resolve it to a file outside their own models directory.
     */
    fun findModel(modelName: String, embeddingMode: Boolean): LocalAIModelFile?

    /** Deletes [entry]'s downloaded file. Any server using it has already been stopped. */
    fun deleteModel(entry: LlamaModelEntry)

    /**
     * Starts a server for [modelPath] and returns once it is ready for requests. Throws if it
     * can't be started; no process may be left behind in that case, cancellation included.
     */
    suspend fun startServer(modelPath: Path, embeddingMode: Boolean): LocalAIServer

    /** Stops [server] and waits for it to exit, killing it if it doesn't. */
    fun stopServer(server: LocalAIServer)
}

/** A downloaded model — a file, or for MLX a directory — as found by [LocalAIBackend.findModel]. */
class LocalAIModelFile(
    val path: Path,
    /** The [LocalAIServer.launchVariant] this model needs — a running server with another one is restarted. */
    val launchVariant: String?,
    /** User-facing message if the file looks corrupted or incomplete, else `null`. */
    val validationError: String?,
)

/** A running server started by [LocalAIBackend.startServer]. */
interface LocalAIServer {
    /** Local port the server listens on. */
    val port: Int

    /**
     * Engine-specific launch setting that can't change while the server runs (llama.cpp: the
     * embedding pooling type), or `null` if none applies.
     */
    val launchVariant: String?

    val isAlive: Boolean
}

// Bound on loopback like the servers: a wildcard bind with SO_REUSEADDR can be given a port
// another process already listens on at 127.0.0.1 (seen on macOS).
internal fun findFreePort(): Int = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort }
