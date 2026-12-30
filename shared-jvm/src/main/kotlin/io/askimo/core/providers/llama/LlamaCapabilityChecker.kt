/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.providers.llama

import io.askimo.core.logging.logger
import java.lang.management.ManagementFactory

/**
 * How well a model's size fits the machine's RAM — advisory only, shown per-model in the UI.
 * Mirrors LM Studio's compatibility badge and Ollama's "fails late, not at install" behavior:
 * neither gates installing/enabling the engine on hardware, so Askimo doesn't either.
 */
enum class ModelRamFit {
    /** Comfortably fits alongside the OS and a reasonable context window. */
    COMFORTABLE,

    /** Fits, but leaves little headroom — expect slower inference and/or heavy swapping. */
    MAY_BE_SLOW,

    /** Larger than the machine's total RAM is likely able to load at all. */
    LIKELY_TOO_LARGE,
}

/**
 * Reads total system RAM and classifies how well a given model size fits it.
 *
 * Advisory data only — never gates installing/enabling `llama-server` (that's hard-blocked only
 * by [LlamaServerCatalog.detectCurrentPlatform] returning `null`, i.e. unsupported OS/arch).
 * [classify] feeds the per-model badge in `localLlmModelRow` and [HuggingFaceGgufBrowser]'s
 * starter-pick sizing — never used as a pass/fail switch for the whole engine.
 *
 * Cheap, one-shot read — call on demand (e.g. `remember { }` in a composable).
 */
object LlamaCapabilityChecker {
    private val log = logger<LlamaCapabilityChecker>()

    /** Multiplier for RAM a loaded model needs beyond its raw file size (KV cache, context, overhead). */
    private const val RUNTIME_OVERHEAD_MULTIPLIER = 1.2

    /** Below this fraction of total RAM needed, a model is [ModelRamFit.COMFORTABLE]. */
    private const val COMFORTABLE_RAM_FRACTION = 0.5

    /** Below this fraction of total RAM needed, a model is [ModelRamFit.MAY_BE_SLOW] rather than too large. */
    private const val MAY_BE_SLOW_RAM_FRACTION = 0.9

    /** Total physical system RAM, in bytes. `0` if undetermined (see [readTotalRamBytes]). */
    fun totalRamBytes(): Long = readTotalRamBytes()

    /**
     * Classifies how comfortably [approxSizeBytes] fits in [totalRamBytes]. Returns `null` when
     * either is unknown/zero — callers should omit the badge rather than guess.
     */
    fun classify(
        approxSizeBytes: Long,
        totalRamBytes: Long = totalRamBytes(),
    ): ModelRamFit? {
        if (approxSizeBytes <= 0L || totalRamBytes <= 0L) return null

        val neededBytes = (approxSizeBytes * RUNTIME_OVERHEAD_MULTIPLIER).toLong()
        return when {
            neededBytes <= totalRamBytes * COMFORTABLE_RAM_FRACTION -> ModelRamFit.COMFORTABLE
            neededBytes <= totalRamBytes * MAY_BE_SLOW_RAM_FRACTION -> ModelRamFit.MAY_BE_SLOW
            else -> ModelRamFit.LIKELY_TOO_LARGE
        }
    }

    /**
     * Total physical system RAM via [com.sun.management.OperatingSystemMXBean]. Falls back to
     * `0` (unknown) if the MXBean isn't that implementation on some JVM/packaging combo.
     */
    private fun readTotalRamBytes(): Long = try {
        val osBean = ManagementFactory.getOperatingSystemMXBean()
        if (osBean is com.sun.management.OperatingSystemMXBean) {
            osBean.totalMemorySize
        } else {
            log.warn("OperatingSystemMXBean is not com.sun.management variant; cannot read total RAM")
            0L
        }
    } catch (e: Exception) {
        log.warn("Failed to read total system RAM", e)
        0L
    }
}
