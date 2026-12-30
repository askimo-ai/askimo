/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SilenceDetectorTest {

    private var fired = 0

    // 16 kHz: 1600 bytes = 800 samples = 50 ms of audio.
    private fun detector(threshold: Float = 0.1f, durationMs: Long = 100) = SilenceDetector(threshold, durationMs, 16_000f) { fired++ }

    @Test
    fun `fires after enough silence following speech`() {
        val detector = detector()

        detector.onChunk(0.5f, 1600)
        detector.onChunk(0f, 1600)
        assertEquals(0, fired, "50 ms of silence")
        detector.onChunk(0f, 1600)

        assertEquals(1, fired, "100 ms of silence")
    }

    @Test
    fun `fires only once`() {
        val detector = detector()
        detector.onChunk(0.5f, 1600)

        repeat(10) { detector.onChunk(0f, 1600) }

        assertEquals(1, fired)
    }

    @Test
    fun `silence before any speech is ignored`() {
        val detector = detector()

        repeat(10) { detector.onChunk(0f, 1600) }

        assertEquals(0, fired)
    }

    @Test
    fun `speech resets the accumulated silence`() {
        val detector = detector()
        detector.onChunk(0.5f, 1600)
        detector.onChunk(0f, 1600)

        detector.onChunk(0.5f, 1600)
        detector.onChunk(0f, 1600)

        assertEquals(0, fired, "two separate 50 ms gaps")
    }

    @Test
    fun `a level equal to the threshold is speech`() {
        val detector = detector(threshold = 0.1f)

        detector.onChunk(0.1f, 1600)
        detector.onChunk(0.09f, 1600)
        detector.onChunk(0.09f, 1600)

        assertEquals(1, fired)
    }

    @Test
    fun `a level equal to the threshold also resets the silence`() {
        val detector = detector(threshold = 0.1f)
        detector.onChunk(0.5f, 1600)
        detector.onChunk(0f, 1600)

        detector.onChunk(0.1f, 1600)
        detector.onChunk(0f, 1600)

        assertEquals(0, fired)
    }

    @Test
    fun `duration is counted from the bytes read, two bytes per sample`() {
        val detector = detector(durationMs = 100)
        detector.onChunk(0.5f, 1600)

        detector.onChunk(0f, 3199)
        assertEquals(0, fired, "3199 bytes are 1599 whole samples, just under 100 ms")
        detector.onChunk(0f, 2)

        assertEquals(1, fired)
    }

    @Test
    fun `the sample rate sets how long a chunk lasts`() {
        var slowFired = 0
        val detector = SilenceDetector(0.1f, 100, 8_000f) { slowFired++ }
        detector.onChunk(0.5f, 1600)

        detector.onChunk(0f, 1600)

        assertEquals(1, slowFired, "800 samples at 8 kHz are 100 ms")
    }

    @Test
    fun `a failing timeout callback still counts as fired`() {
        val detector = SilenceDetector(0.1f, 50, 16_000f) {
            fired++
            error("boom")
        }
        detector.onChunk(0.5f, 1600)

        runCatching { detector.onChunk(0f, 1600) }
        detector.onChunk(0f, 1600)

        assertEquals(1, fired)
    }
}
