/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.mcp.config

import io.askimo.core.mcp.HttpConfig
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.StdioConfig
import io.askimo.core.mcp.TransportType
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpServersConfigValidationTest {
    @Test
    fun `stdio errors accumulate in order including every command template`() {
        val definition = McpServerDefinition(
            id = "",
            name = "",
            description = "",
            transportType = TransportType.STDIO,
            stdioConfig = StdioConfig(commandTemplate = listOf("{{bad", "{{}}", "}}")),
        )
        val result = McpServersConfig.validate(definition)
        assertFalse(result.isValid)
        assertEquals(
            listOf(
                "Server definition ID cannot be blank",
                "Server definition name cannot be blank",
                "Command template error: Unmatched opening braces",
                "Command template error: Empty placeholder found",
                "Command template error: Unmatched closing braces at position 2",
            ),
            result.errors,
        )
        val empty = definition.copy(stdioConfig = StdioConfig(commandTemplate = emptyList()))
        assertEquals("STDIO commandTemplate cannot be empty", McpServersConfig.validate(empty).errors.last())
    }

    @Test
    fun `http errors accumulate in order including every header and timeout`() {
        val definition = McpServerDefinition(
            id = "",
            name = "",
            description = "",
            transportType = TransportType.HTTP,
            httpConfig = HttpConfig(
                urlTemplate = "{{bad",
                headersTemplate = linkedMapOf("First" to "}}", "Second" to "{{}}"),
                timeoutMs = 0,
            ),
        )
        val result = McpServersConfig.validate(definition)
        assertFalse(result.isValid)
        assertEquals(
            listOf(
                "Server definition ID cannot be blank",
                "Server definition name cannot be blank",
                "URL error: Unmatched opening braces",
                "Header 'First' error: Unmatched closing braces at position 2",
                "Header 'Second' error: Empty placeholder found",
                "HTTP timeoutMs must be positive",
            ),
            result.errors,
        )
        val blankUrl = definition.copy(httpConfig = HttpConfig(urlTemplate = " "))
        assertEquals("HTTP url cannot be blank", McpServersConfig.validate(blankUrl).errors.last())
    }

    @Test
    fun `valid transports pass and definitions require their transport configuration`() {
        assertTrue(
            McpServersConfig.validate(
                McpServerDefinition("id", "name", "", TransportType.STDIO, stdioConfig = StdioConfig(listOf("cmd"))),
            ).isValid,
        )
        assertTrue(
            McpServersConfig.validate(
                McpServerDefinition("id", "name", "", TransportType.HTTP, httpConfig = HttpConfig("http://localhost")),
            ).isValid,
        )
        assertFailsWith<IllegalArgumentException> { McpServerDefinition("id", "name", "", TransportType.STDIO) }
        assertFailsWith<IllegalArgumentException> { McpServerDefinition("id", "name", "", TransportType.HTTP) }
    }
}
