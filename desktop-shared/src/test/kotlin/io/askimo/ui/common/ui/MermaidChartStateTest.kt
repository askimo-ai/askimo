/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class MermaidChartStateTest {
    private val backend = FakeMermaidChartBackend().apply {
        renderer = { diagram -> error("error in $diagram") }
        fixer = { "fix${prompts.size}" }
    }
    private val state = MermaidChartState(backend)

    @Test
    fun `an AI fix that never answers gives up after ten minutes and shows the render error`() = runTest {
        backend.fixer = { awaitCancellation() }

        state.renderDiagram("graph A", "default", "#ffffff", entityId = null)

        assertEquals(10.minutes.inWholeMilliseconds, testScheduler.currentTime)
        assertEquals("error in graph A", state.error)
        assertEquals(MermaidChartScreen.ERROR, state.screen)
    }

    @Test
    fun `a new diagram gets three fixes of its own`() = runTest {
        state.renderDiagram("graph A", "default", "#ffffff", entityId = null)
        state.renderDiagram("graph B", "default", "#ffffff", entityId = null)

        assertEquals(listOf("graph B", "fix4", "fix5", "fix6"), backend.renders.drop(4))
        assertEquals("error in fix6", state.error)
        assertTrue(backend.prompts.last().contains("ORIGINAL DIAGRAM (for reference only — do not return this verbatim):\ngraph B"))
    }

    @Test
    fun `leaving the chart during an AI fix doesn't turn into an error`() = runTest {
        backend.fixer = { awaitCancellation() }

        val render = launch { state.renderDiagram("graph A", "default", "#ffffff", entityId = null) }
        advanceTimeBy(1.minutes)
        render.cancel()
        render.join()

        assertNull(state.error)
        assertEquals(MermaidChartScreen.RENDERING, state.screen)
    }
}
