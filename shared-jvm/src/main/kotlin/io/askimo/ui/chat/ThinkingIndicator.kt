/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * The "thinking" indicator shown before the first streamed event: elapsed seconds and a
 * spinner frame (200ms interval, like the CLI).
 */
internal class ThinkingIndicator(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var isThinking by mutableStateOf(false)
        private set

    var elapsedSeconds by mutableStateOf(0)
        private set

    var frameIndex by mutableStateOf(0)
        private set

    private var timerJob: Job? = null
    private var animationJob: Job? = null

    val spinnerFrame: Char
        get() = SPINNER_FRAMES[frameIndex % SPINNER_FRAMES.size]

    /**
     * Starts thinking. Elapsed time is computed from [startTimeMillis] so re-subscribing to an
     * already-running thread shows the real elapsed time instead of restarting from 0.
     */
    fun start(startTimeMillis: Long = clock()) {
        cancelJobs()
        isThinking = true
        elapsedSeconds = elapsedSince(startTimeMillis)
        frameIndex = 0

        timerJob = scope.launch {
            while (isThinking) {
                delay(1000.milliseconds)
                elapsedSeconds = elapsedSince(startTimeMillis)
            }
        }
        animationJob = scope.launch {
            while (isThinking) {
                delay(200.milliseconds)
                frameIndex++
            }
        }
    }

    /** Stops thinking; the last elapsed time stays visible. */
    fun stop() {
        isThinking = false
        cancelJobs()
    }

    /** Stops thinking and clears the elapsed time, e.g. for a new chat. */
    fun reset() {
        stop()
        elapsedSeconds = 0
    }

    private fun elapsedSince(startTimeMillis: Long): Int = ((clock() - startTimeMillis) / 1000).toInt()

    private fun cancelJobs() {
        timerJob?.cancel()
        timerJob = null
        animationJob?.cancel()
        animationJob = null
    }

    private companion object {
        val SPINNER_FRAMES = charArrayOf('⠋', '⠙', '⠹', '⠸', '⠼', '⠴', '⠦', '⠧', '⠇', '⠏')
    }
}
