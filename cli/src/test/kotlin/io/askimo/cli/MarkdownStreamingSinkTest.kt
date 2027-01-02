/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.cli

import org.jline.terminal.Terminal
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.test.assertEquals

class MarkdownStreamingSinkTest {

    @Test
    fun `fences and plain text render identically across token boundaries`() {
        val text = "before\n  ```kotlin\n    val x = 1\n  ```\nafter\n~~~\ntext\n~~~\n"
        val renderer = MarkdownJLineRenderer()
        val expected = renderer.markdownToAnsi("before\n") +
            renderer.markdownToAnsi("``` kotlin\nval x = 1\n```\n") +
            renderer.markdownToAnsi("after\n") +
            renderer.markdownToAnsi("```\ntext\n```\n")
        assertEquals(expected, render(listOf(text)))
        assertEquals(expected, render(text.map(Char::toString)))
    }

    @Test
    fun `mismatched and unfinished fences remain buffered until finish`() {
        val text = "start\n```kotlin\ncode\n~~~\n"
        val renderer = MarkdownJLineRenderer()
        val expected = renderer.markdownToAnsi("start\n") + renderer.markdownToAnsi("```kotlin\ncode\n~~~\n")
        assertEquals(expected, render(text.map(Char::toString)))
    }

    private fun render(tokens: List<String>): String {
        val output = StringWriter()
        val terminal = mock<Terminal>()
        whenever(terminal.writer()).thenReturn(PrintWriter(output))
        val sink = MarkdownStreamingSink(terminal, MarkdownJLineRenderer())
        tokens.forEach(sink::append)
        sink.finish()
        sink.finish()
        return output.toString()
    }
}
