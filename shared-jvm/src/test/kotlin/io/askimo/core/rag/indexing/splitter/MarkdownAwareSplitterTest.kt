/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing.splitter

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownAwareSplitterTest {

    private val splitter = MarkdownAwareSplitter(maxCharsPerChunk = 500, chunkOverlap = 50)

    @Test
    fun `blank input yields no chunks`() {
        assertEquals(emptyList(), splitter.split(""))
        assertEquals(emptyList(), splitter.split("   \n  "))
    }

    @Test
    fun `content before first heading becomes a preamble section with null section path`() {
        val text = "Intro line one.\nIntro line two.\n\n# Heading\n\nBody."
        val chunks = splitter.split(text)

        assertEquals(2, chunks.size)
        assertEquals(null, chunks[0].sectionPath)
        assertTrue(chunks[0].text.contains("Intro line one."))
        assertEquals(1, chunks[0].startLine)
        assertEquals("Heading", chunks[1].sectionPath)
    }

    @Test
    fun `a lower or equal level heading closes the prior section`() {
        val text = """
            # A
            Body A.
            ## A1
            Body A1.
            # B
            Body B.
        """.trimIndent()

        val chunks = splitter.split(text)

        assertEquals(3, chunks.size)
        assertEquals("A", chunks[0].sectionPath)
        assertTrue(chunks[0].text.contains("Body A.") && !chunks[0].text.contains("Body A1."))
        assertEquals("A > A1", chunks[1].sectionPath)
        assertEquals("B", chunks[2].sectionPath)
    }

    @Test
    fun `heading breadcrumb reflects full ancestor path`() {
        val text = """
            # Installation
            Install steps.
            ## Prerequisites
            Need JDK 21.
        """.trimIndent()

        val chunks = splitter.split(text)

        assertEquals("Installation > Prerequisites", chunks.last().sectionPath)
    }

    @Test
    fun `oversized section is recursively split while preserving its section path`() {
        val bigBody = (1..200).joinToString("\n") { "Line $it of a very long section body." }
        val text = "# Big Section\n$bigBody"

        val chunks = splitter.split(text)

        assertTrue(chunks.size > 1, "expected the oversized section to be split into multiple chunks")
        assertTrue(chunks.all { it.sectionPath == "Big Section" })
        assertTrue(chunks.all { it.text.length <= 500 })
        // Line numbers should be non-decreasing and within the document's line range.
        chunks.zipWithNext().forEach { (a, b) -> assertTrue(a.startLine <= b.startLine) }
    }

    @Test
    fun `sibling sections at the same heading level do not leak into each other`() {
        val text = """
            # One
            Content one.
            # Two
            Content two.
            # Three
            Content three.
        """.trimIndent()

        val chunks = splitter.split(text)

        assertEquals(3, chunks.size)
        assertEquals(listOf("One", "Two", "Three"), chunks.map { it.sectionPath })
        assertTrue(chunks[0].text.contains("Content one.") && !chunks[0].text.contains("Content two."))
    }
}
