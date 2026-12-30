/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

/**
 * Decides when the user has finished speaking: [onTimeout] runs **once**, the first time the
 * signal has stayed continuously below [threshold] for [durationMs] *after* at least one chunk
 * of speech (level at or above [threshold]) was heard.
 *
 * Elapsed time is the *audio* duration, derived purely from sample counts at the known
 * [sampleRate] — deliberately NOT wall-clock time (`System.currentTimeMillis()`). A wall-clock
 * timer is vulnerable to the capture thread's own scheduling jitter: e.g. when live
 * transcription (see `onPcmChunk` / `StreamingSpeechToTextService`) is busy re-running
 * `whisper_full` on a background thread, CPU contention can delay the capture thread between
 * reads, which would inflate a wall-clock timer even though the user never actually stopped
 * talking — firing [onTimeout] mid-sentence. Tracking elapsed audio makes the threshold immune
 * to that class of scheduling jitter.
 *
 * Not thread-safe: fed from the capture thread only.
 */
internal class SilenceDetector(
    private val threshold: Float,
    private val durationMs: Long,
    sampleRate: Float,
    private val onTimeout: () -> Unit,
) {
    private val msPerSample = 1000.0 / sampleRate
    private var wasSpeechDetected = false
    private var accumulatedSilenceMs = 0.0
    private var hasFired = false

    /** Feeds one captured chunk: its RMS [level] and the [bytesRead] of 16-bit PCM it holds. */
    fun onChunk(level: Float, bytesRead: Int) {
        if (hasFired) return
        if (level >= threshold) {
            wasSpeechDetected = true
            accumulatedSilenceMs = 0.0
            return
        }
        if (!wasSpeechDetected) return

        // 16-bit samples -> 2 bytes/sample; this chunk's audio duration.
        accumulatedSilenceMs += bytesRead / BYTES_PER_SAMPLE * msPerSample
        if (accumulatedSilenceMs >= durationMs) {
            hasFired = true
            onTimeout()
        }
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 2
    }
}
