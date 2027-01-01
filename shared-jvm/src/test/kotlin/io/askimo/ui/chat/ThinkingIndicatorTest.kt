/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThinkingIndicatorTest {

    @Test
    fun `elapsed time counts from the thread start and ticks every second`() = runTest {
        val indicator = ThinkingIndicator(backgroundScope) { testScheduler.currentTime }

        // A re-subscribing view model passes the thread's real start time, 5 seconds ago.
        indicator.start(startTimeMillis = -5_000)
        assertTrue(indicator.isThinking)
        assertEquals(5, indicator.elapsedSeconds)

        advanceTimeBy(2_001)

        assertEquals(7, indicator.elapsedSeconds)
        assertEquals(10, indicator.frameIndex)
    }

    @Test
    fun `stop freezes the elapsed time and reset clears it`() = runTest {
        val indicator = ThinkingIndicator(backgroundScope) { testScheduler.currentTime }
        indicator.start()
        advanceTimeBy(3_001)

        indicator.stop()
        advanceTimeBy(5_000)

        assertFalse(indicator.isThinking)
        assertEquals(3, indicator.elapsedSeconds)

        indicator.reset()
        assertEquals(0, indicator.elapsedSeconds)
    }

    @Test
    fun `restarting does not leave the previous animation running`() = runTest {
        val indicator = ThinkingIndicator(backgroundScope) { testScheduler.currentTime }
        indicator.start()
        indicator.start()

        advanceTimeBy(1_001)

        assertEquals(5, indicator.frameIndex)
    }

    @Test
    fun `spinner frame wraps around the frame set`() = runTest {
        val indicator = ThinkingIndicator(backgroundScope) { testScheduler.currentTime }
        indicator.start()
        val first = indicator.spinnerFrame

        advanceTimeBy(2_001) // 10 frames later

        assertEquals(first, indicator.spinnerFrame)
    }
}
