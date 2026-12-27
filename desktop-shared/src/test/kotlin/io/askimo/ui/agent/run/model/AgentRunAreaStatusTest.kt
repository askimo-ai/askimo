/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AgentRunAreaStatusTest {

    @Test
    fun `running agent picker hides its status text`() {
        assertEquals("", agentPickerStatus(isRunning = true, fallbackStatus = "Agent running"))
        assertEquals("Ready", agentPickerStatus(isRunning = false, fallbackStatus = "Ready"))
    }

    @Test
    fun `running agent badge keeps its pulse alpha`() {
        assertEquals(0.35f, agentRunningBadgeAlpha(isRunning = true, pulseAlpha = 0.35f))
        assertEquals(1f, agentRunningBadgeAlpha(isRunning = false, pulseAlpha = 0.35f))
    }
}
