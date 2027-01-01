/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MermaidDiagramsTest {

    @Test
    fun `a theme named by the diagram wins, otherwise the app's dark mode picks it`() {
        assertEquals("forest", mermaidTheme("Forest", isDarkMode = true))
        assertEquals("dark", mermaidTheme("DEFAULT", isDarkMode = true))
        assertEquals("dark", mermaidTheme("", isDarkMode = true))
        assertEquals("default", mermaidTheme("default", isDarkMode = false))
    }

    @Test
    fun `the background color is the surface color as hex`() {
        assertEquals("#ff7f00", mermaidHexColor(red = 1f, green = 0.5f, blue = 0f))
    }

    @Test
    fun `the cache key keeps the format of the PNGs already cached on disk`() {
        assertEquals("697144665", mermaidCacheKey("flowchart TD\nA-->B", "dark", "#1e1e2e"))
    }

    @Test
    fun `the fix prompt lists every attempt with its error, then the original diagram and the rules`() {
        val prompt = mermaidFixPrompt(
            attempts = listOf("graph A" to "Parse error 1", "graph B" to "Parse error 2"),
            originalDiagram = "graph A",
        )

        assertEquals("The following Mermaid diagram has failed to render across 2 attempt(s).", prompt.lines().first())
        assertTrue(prompt.contains("ATTEMPT 1:\nDIAGRAM:\ngraph A\n\nERROR:\nParse error 1\n\nATTEMPT 2:\nDIAGRAM:\ngraph B\n\nERROR:\nParse error 2"))
        assertTrue(prompt.contains("ORIGINAL DIAGRAM (for reference only — do not return this verbatim):\ngraph A\n\nRules you MUST follow"))
        assertTrue(prompt.endsWith("with no explanation, no markdown fences, and no extra text."))
    }

    @Test
    fun `the fix prompt's own lines are not indented`() {
        val prompt = mermaidFixPrompt(attempts = listOf("graph A\n  A-->B" to "error"), originalDiagram = "graph A\n  A-->B")

        val indented = prompt.lines().filter { it.startsWith("    ") }
        assertEquals(emptyList(), indented)
    }

    @Test
    fun `code fences around the AI's diagram are removed`() {
        assertEquals("graph TD\nA-->B", cleanAiDiagram("```mermaid\ngraph TD\nA-->B\n```"))
        assertEquals("graph TD", cleanAiDiagram("```\ngraph TD\n```  "))
        assertEquals("graph TD", cleanAiDiagram("  graph TD\n"))
    }

    @Test
    fun `the chart shows the CLI check, then setup, progress, the error and the diagram, in that order`() {
        assertEquals(MermaidChartScreen.CHECKING_CLI, mermaidChartScreen(null, isLoading = true, error = "x", hasImage = true))
        assertEquals(MermaidChartScreen.CLI_SETUP, mermaidChartScreen(false, isLoading = true, error = null, hasImage = true))
        assertEquals(MermaidChartScreen.RENDERING, mermaidChartScreen(true, isLoading = true, error = "x", hasImage = true))
        assertEquals(MermaidChartScreen.ERROR, mermaidChartScreen(true, isLoading = false, error = "x", hasImage = true))
        assertEquals(MermaidChartScreen.DIAGRAM, mermaidChartScreen(true, isLoading = false, error = null, hasImage = true))
        assertEquals(MermaidChartScreen.UNEXPECTED, mermaidChartScreen(true, isLoading = false, error = null, hasImage = false))
    }

    @Test
    fun `the full-screen view zooms in bigger steps and further than the inline one`() {
        assertEquals(3f, MermaidZoomScale.INLINE.zoomIn(2.95f))
        assertEquals(5f, MermaidZoomScale.FULL_SCREEN.zoomIn(4.9f))
        assertEquals(0.7f, MermaidZoomScale.FULL_SCREEN.zoomIn(0.5f), 0.0001f)
        assertEquals(MERMAID_MIN_ZOOM, MermaidZoomScale.FULL_SCREEN.zoomOut(0.6f))
    }
}
