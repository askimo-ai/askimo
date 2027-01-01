/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import io.askimo.core.logging.logger
import io.askimo.core.memory.TokenAwareSummarizingMemory.Companion.CRITICAL_FRACTION
import io.askimo.core.memory.TokenAwareSummarizingMemory.Companion.WARNING_FRACTION
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Maps a token utilization [ratio] (used / budget) to a [MemoryPressureLevel]. */
internal fun memoryPressureLevel(ratio: Double): MemoryPressureLevel = when {
    ratio >= CRITICAL_FRACTION -> MemoryPressureLevel.CRITICAL
    ratio >= WARNING_FRACTION -> MemoryPressureLevel.WARNING
    else -> MemoryPressureLevel.NORMAL
}

/**
 * Holds the reactive memory-usage state that [TokenAwareSummarizingMemory] exposes to the UI.
 * The memory pushes fresh numbers through [update] after every mutation and toggles
 * [isSummarizing] around each summarization cycle.
 */
internal class MemoryPressureTracker {

    private val log = logger<MemoryPressureTracker>()

    private val _pressureLevel = MutableStateFlow(MemoryPressureLevel.NORMAL)
    val pressureLevel: StateFlow<MemoryPressureLevel> = _pressureLevel.asStateFlow()

    private val _utilization = MutableStateFlow(0f)
    val utilization: StateFlow<Float> = _utilization.asStateFlow()

    private val _usedTokens = MutableStateFlow(0)
    val usedTokens: StateFlow<Int> = _usedTokens.asStateFlow()

    private val _budgetTokens = MutableStateFlow(0)
    val budgetTokens: StateFlow<Int> = _budgetTokens.asStateFlow()

    private val _isSummarizing = MutableStateFlow(false)
    val isSummarizing: StateFlow<Boolean> = _isSummarizing.asStateFlow()

    private val _isContextSizeLearned = MutableStateFlow(false)
    val isContextSizeLearned: StateFlow<Boolean> = _isContextSizeLearned.asStateFlow()

    /** Publishes [usedTokens] against [budgetTokens]; a non-positive budget reads as empty. */
    fun update(usedTokens: Int, budgetTokens: Int, isContextSizeLearned: Boolean) {
        val ratio = if (budgetTokens > 0) usedTokens.toDouble() / budgetTokens else 0.0
        _pressureLevel.value = memoryPressureLevel(ratio)
        log.debug(
            "Pressure updated: {} ({}/{} {}%)",
            _pressureLevel.value,
            usedTokens,
            budgetTokens,
            String.format(Locale.ROOT, "%.1f", ratio * 100),
        )
        _utilization.value = ratio.toFloat().coerceIn(0f, 1f)
        _usedTokens.value = usedTokens
        _budgetTokens.value = budgetTokens
        _isContextSizeLearned.value = isContextSizeLearned
    }

    fun setSummarizing(summarizing: Boolean) {
        _isSummarizing.value = summarizing
    }
}
