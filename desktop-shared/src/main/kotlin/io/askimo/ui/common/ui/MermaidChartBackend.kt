/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import io.askimo.core.context.AppContext
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.DiagramFixedEvent
import io.askimo.core.logging.currentFileLogger
import io.askimo.ui.service.MermaidSvgService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

private val log = currentFileLogger()

/** What a Mermaid chart needs from outside the UI: the CLI, the render cache, the AI model and the browser. */
internal interface MermaidChartBackend {
    fun cachedImage(key: String): ByteArray?

    fun cacheImage(key: String, image: ByteArray)

    suspend fun isCliAvailable(): Boolean

    fun resetCliAvailability()

    /** Renders [diagram] as PNG; throws `MermaidCliNotAvailableException` when the CLI is gone. */
    suspend fun render(diagram: String, theme: String, backgroundColor: String): ByteArray

    suspend fun askAiToFix(prompt: String): String

    /** Reports that [fixedDiagram] rendered in place of [originalDiagram], so its message can be saved. */
    fun onDiagramFixed(entityId: String, originalDiagram: String, fixedDiagram: String)

    suspend fun isNpmAvailable(): Boolean

    suspend fun installCli(onOutput: (String) -> Unit): Boolean

    fun openInBrowser(url: String)
}

/** Renders with the local Mermaid CLI, caches PNGs in memory and in the temp folder, and fixes with the chat model. */
internal class MermaidCliChartBackend(private val service: MermaidSvgService = MermaidSvgService()) : MermaidChartBackend {
    override fun cachedImage(key: String): ByteArray? = DiagramCache.get(key)

    override fun cacheImage(key: String, image: ByteArray) = DiagramCache.put(key, image)

    override suspend fun isCliAvailable(): Boolean = withContext(Dispatchers.IO) { service.isMermaidCliAvailable() }

    override fun resetCliAvailability() = service.resetAvailabilityCache()

    override suspend fun render(diagram: String, theme: String, backgroundColor: String): ByteArray = service.convertToPng(diagram, theme, backgroundColor)

    override suspend fun askAiToFix(prompt: String): String = withContext(Dispatchers.IO) {
        AppContext.getInstance().createChatModel().chat(prompt)
    }

    override fun onDiagramFixed(entityId: String, originalDiagram: String, fixedDiagram: String) {
        EventBus.post(DiagramFixedEvent(entityId = entityId, originalDiagram = originalDiagram, fixedDiagram = fixedDiagram))
        log.debug("Posted DiagramFixedEvent for entity {}", entityId)
    }

    override suspend fun isNpmAvailable(): Boolean = withContext(Dispatchers.IO) { service.isNpmAvailable() }

    override suspend fun installCli(onOutput: (String) -> Unit): Boolean = service.installMermaidCli(onOutput)

    override fun openInBrowser(url: String) {
        try {
            Desktop.getDesktop().browse(URI(url))
        } catch (_: Exception) {}
    }
}

/**
 * Cache for rendered Mermaid diagrams.
 * Uses a thread-safe memory cache for concurrent chart renders and a temp-dir
 * disk cache for persistence across app sessions.
 */
private object DiagramCache {
    // ConcurrentHashMap so multiple LaunchedEffect coroutines can read/write safely in parallel
    private val memoryCache = ConcurrentHashMap<String, ByteArray>()

    private val cacheDir = File(
        System.getProperty("java.io.tmpdir"),
        "askimo-diagram-cache",
    ).apply {
        mkdirs()
    }

    fun get(key: String): ByteArray? {
        memoryCache[key]?.let { cachedBytes ->
            log.debug("✅ Cache HIT (memory) for key: {}", key)
            return cachedBytes
        }

        // Check disk cache in temp
        val cacheFile = File(cacheDir, "$key.png")
        return if (cacheFile.exists()) {
            try {
                cacheFile.readBytes().also { bytes ->
                    memoryCache[key] = bytes // Store in memory for faster access
                    log.debug("✅ Cache HIT (disk) for key: {}, size: {} bytes", key, bytes.size)
                }
            } catch (e: Exception) {
                log.warn("Failed to read cache file: {}", e.message)
                null
            }
        } else {
            log.debug("❌ Cache MISS for key: {}", key)
            null
        }
    }

    fun put(key: String, data: ByteArray) {
        memoryCache[key] = data
        log.debug("📝 Cached in memory: key={}, size={} bytes", key, data.size)

        // Store in temp directory
        try {
            val cacheFile = File(cacheDir, "$key.png")
            cacheFile.writeBytes(data)
            log.debug("💾 Cached to disk: {}, size={} bytes", cacheFile.absolutePath, data.size)
        } catch (e: Exception) {
            log.warn("Failed to write cache file: {}", e.message)
        }
    }
}
