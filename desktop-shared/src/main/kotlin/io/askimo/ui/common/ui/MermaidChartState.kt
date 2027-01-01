/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.askimo.core.logging.currentFileLogger
import io.askimo.tools.chart.MermaidChartData
import io.askimo.ui.service.MermaidCliNotAvailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.minutes

private val log = currentFileLogger()

private const val MAX_AI_RETRIES = 3
private val AI_FIX_TIMEOUT = 10.minutes

/**
 * A Mermaid chart: renders its diagram with the CLI, or from the cache, and when the CLI rejects the diagram,
 * asks the AI model for a fix and renders that, up to three times. The fixes start over for a new diagram and on
 * [retry].
 */
@Stable
internal class MermaidChartState(private val backend: MermaidChartBackend) {
    var isCliAvailable by mutableStateOf<Boolean?>(null)
        private set
    var isLoading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var imageData by mutableStateOf<ByteArray?>(null)
        private set

    /** The diagram [imageData] was rendered from: the AI's fix once one rendered. */
    var renderedDiagram by mutableStateOf("")
        private set

    /** Bumped by [retry] to render again. */
    var renderRequest by mutableIntStateOf(0)
        private set

    private var diagram by mutableStateOf("")
    private var fixedDiagram by mutableStateOf<String?>(null)
    private var fixCount = 0
    private var failedAttempts: List<Pair<String, String>> = emptyList()

    /** The diagram of the last render: the AI's latest fix, or the original. */
    val attemptedDiagram: String get() = fixedDiagram ?: diagram

    val screen: MermaidChartScreen get() = mermaidChartScreen(isCliAvailable, isLoading, error, imageData != null)

    suspend fun renderDiagram(diagram: String, theme: String, backgroundColor: String, entityId: String?) {
        if (diagram != this.diagram) {
            this.diagram = diagram
            clearFixes()
        }
        isLoading = true
        error = null
        do {
            val nextFix = renderAttempt(theme, backgroundColor, entityId)
            if (nextFix != null) fixedDiagram = nextFix
        } while (nextFix != null)
        isLoading = false
    }

    /** Renders the original diagram again, with three new fixes. */
    fun retry() {
        clearFixes()
        renderRequest++
    }

    /** Checks for the CLI again, for example after installing it. */
    fun recheckCli() {
        backend.resetCliAvailability()
        isCliAvailable = null
        error = null
        retry()
    }

    /** Renders [attemptedDiagram] once; returns the AI's fix to render next, or null when done. */
    private suspend fun renderAttempt(theme: String, backgroundColor: String, entityId: String?): String? {
        val source = attemptedDiagram
        val cacheKey = mermaidCacheKey(source, theme, backgroundColor)
        backend.cachedImage(cacheKey)?.let { cached ->
            log.debug("✅ Loaded diagram from cache ({} bytes)", cached.size)
            show(source, cached)
            isCliAvailable = true
            return null
        }
        log.debug("Cache miss, checking Mermaid CLI availability...")
        isCliAvailable = backend.isCliAvailable()
        if (isCliAvailable != true) return null
        return try {
            val rendered = backend.render(source, theme, backgroundColor)
            show(source, rendered)
            backend.cacheImage(cacheKey, rendered)
            log.debug("✅ Successfully rendered and cached diagram ({} bytes)", rendered.size)
            reportFix(entityId)
            null
        } catch (_: MermaidCliNotAvailableException) {
            log.warn("Mermaid CLI became unavailable during conversion")
            error = MERMAID_CLI_NOT_AVAILABLE
            isCliAvailable = false
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            askForFix(source, e.message ?: "Unknown render error")
        }
    }

    private suspend fun askForFix(source: String, renderError: String): String? {
        log.error("Failed to convert diagram (attempt {}/{}): {}", fixCount + 1, MAX_AI_RETRIES + 1, renderError)
        failedAttempts = failedAttempts + (source to renderError)
        if (fixCount >= MAX_AI_RETRIES) {
            log.warn("Diagram render failed after {} AI fix attempts, showing error", MAX_AI_RETRIES)
            error = renderError
            return null
        }
        fixCount++
        log.debug("Asking AI to fix diagram (attempt {} of {})...", fixCount, MAX_AI_RETRIES)
        return try {
            val reply = withTimeout(AI_FIX_TIMEOUT) { backend.askAiToFix(mermaidFixPrompt(failedAttempts, diagram)) }
            cleanAiDiagram(reply).also { log.debug("AI returned fixed diagram:\n{}", it) }
        } catch (_: TimeoutCancellationException) {
            log.warn("AI fix timed out after {}", AI_FIX_TIMEOUT)
            error = renderError
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("AI fix attempt failed", e)
            error = renderError
            null
        }
    }

    private fun show(source: String, image: ByteArray) {
        imageData = image
        renderedDiagram = source
        error = null
    }

    private fun reportFix(entityId: String?) {
        val fixed = fixedDiagram
        if (fixed != null && entityId != null) backend.onDiagramFixed(entityId, diagram, fixed)
    }

    private fun clearFixes() {
        fixedDiagram = null
        fixCount = 0
        failedAttempts = emptyList()
    }
}

/**
 * Remembers the chart of [data] and renders it whenever the diagram, the app's dark mode or [backgroundColor]
 * changes, and on retry.
 */
@Composable
internal fun rememberMermaidChartState(
    data: MermaidChartData,
    isDarkMode: Boolean,
    backgroundColor: String,
    entityId: String?,
    backend: MermaidChartBackend,
): MermaidChartState {
    val state = remember(backend) { MermaidChartState(backend) }
    LaunchedEffect(state, data.diagram, isDarkMode, backgroundColor, state.renderRequest) {
        state.renderDiagram(data.diagram, mermaidTheme(data.theme, isDarkMode), backgroundColor, entityId)
    }
    return state
}
