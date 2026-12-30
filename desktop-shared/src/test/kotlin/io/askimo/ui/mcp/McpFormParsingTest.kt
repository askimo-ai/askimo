/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class McpFormParsingTest {
    // ── parseCommandLine ─────────────────────────────────────────────────────

    @Test
    fun `a command line is split on whitespace`() {
        assertEquals(listOf("npx", "-y", "server"), parseCommandLine("npx  -y\tserver\n"))
    }

    @Test
    fun `a blank command line has no arguments`() {
        assertEquals(emptyList<String>(), parseCommandLine(""))
        assertEquals(emptyList<String>(), parseCommandLine("  \t "))
    }

    @Test
    fun `quoted text stays together and loses its quotes`() {
        assertEquals(listOf("run", "my server", "it works"), parseCommandLine("run \"my server\" 'it works'"))
    }

    @Test
    fun `the other quote character is literal inside quotes`() {
        assertEquals(listOf("a'b c"), parseCommandLine("\"a'b c\""))
        assertEquals(listOf("a\"b c"), parseCommandLine("'a\"b c'"))
    }

    @Test
    fun `quotes in the middle of a word join the pieces`() {
        assertEquals(listOf("ab cd"), parseCommandLine("a\"b c\"d"))
    }

    @Test
    fun `an empty quoted argument is dropped`() {
        assertEquals(listOf("a", "b"), parseCommandLine("a \"\" b"))
    }

    @Test
    fun `an unclosed quote runs to the end of the line`() {
        assertEquals(listOf("run", "unclosed text"), parseCommandLine("run \"unclosed text"))
    }

    // ── parseEnvironmentVariables ────────────────────────────────────────────

    @Test
    fun `each line is a trimmed key and value`() {
        assertEquals(
            mapOf("A" to "1", "B" to "two words"),
            parseEnvironmentVariables("A=1\n  B  =  two words  \n"),
        )
    }

    @Test
    fun `only the first equals sign separates the key from the value`() {
        assertEquals(mapOf("URL" to "http://x?a=b"), parseEnvironmentVariables("URL=http://x?a=b"))
    }

    @Test
    fun `blank lines, comments and lines without an equals sign are skipped`() {
        assertEquals(
            mapOf("KEPT" to "yes"),
            parseEnvironmentVariables("\n# note\n   # indented note\nno equals here\nKEPT=yes\n"),
        )
    }

    @Test
    fun `a repeated key keeps its last value`() {
        assertEquals(mapOf("A" to "2"), parseEnvironmentVariables("A=1\nA=2"))
    }

    @Test
    fun `a blank text has no entries`() {
        assertEquals(emptyMap<String, String>(), parseEnvironmentVariables(""))
        assertEquals(emptyMap<String, String>(), parseEnvironmentVariables(" \n \t"))
    }

    @Test
    fun `windows line endings are handled`() {
        assertEquals(mapOf("A" to "1", "B" to "2"), parseEnvironmentVariables("A=1\r\nB=2\r\n"))
    }

    @Test
    fun `a key or a value may be empty`() {
        assertEquals(mapOf("EMPTY" to "", "" to "orphan"), parseEnvironmentVariables("EMPTY=\n=orphan"))
    }
}
