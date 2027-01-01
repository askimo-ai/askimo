/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.memory

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryPressureTrackerTest {

    @Test
    fun `pressure level switches at the warning and critical ratios`() {
        assertEquals(MemoryPressureLevel.NORMAL, memoryPressureLevel(0.69))
        assertEquals(MemoryPressureLevel.WARNING, memoryPressureLevel(0.70))
        assertEquals(MemoryPressureLevel.WARNING, memoryPressureLevel(0.89))
        assertEquals(MemoryPressureLevel.CRITICAL, memoryPressureLevel(0.90))
    }

    @Test
    fun `update publishes usage and clamps utilization to full`() {
        val tracker = MemoryPressureTracker()

        tracker.update(usedTokens = 1_500, budgetTokens = 1_000, isContextSizeLearned = true)

        assertEquals(MemoryPressureLevel.CRITICAL, tracker.pressureLevel.value)
        assertEquals(1f, tracker.utilization.value)
        assertEquals(1_500, tracker.usedTokens.value)
        assertEquals(1_000, tracker.budgetTokens.value)
        assertTrue(tracker.isContextSizeLearned.value)
    }

    @Test
    fun `a zero budget reads as empty instead of dividing by zero`() {
        val tracker = MemoryPressureTracker()
        tracker.update(usedTokens = 900, budgetTokens = 100, isContextSizeLearned = false)

        tracker.update(usedTokens = 500, budgetTokens = 0, isContextSizeLearned = false)

        assertEquals(MemoryPressureLevel.NORMAL, tracker.pressureLevel.value)
        assertEquals(0f, tracker.utilization.value)
    }
}
