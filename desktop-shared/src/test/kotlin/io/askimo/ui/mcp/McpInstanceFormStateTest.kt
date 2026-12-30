/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import io.askimo.core.mcp.HttpConfig
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.Parameter
import io.askimo.core.mcp.ParameterType
import io.askimo.core.mcp.StdioConfig
import io.askimo.core.mcp.TransportType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class McpInstanceFormStateTest {
    private val template = McpServerDefinition(
        id = "tpl",
        name = "GitHub",
        description = "GitHub tools",
        transportType = TransportType.STDIO,
        stdioConfig = StdioConfig(
            commandTemplate = listOf("npx", "-y", "github-mcp", "{{token}}"),
            envTemplate = mapOf("LOG_LEVEL" to "{{level}}", "REGION" to "eu"),
            workingDirectory = "/work",
        ),
        parameters = listOf(
            Parameter(key = "token", label = "Token", type = ParameterType.SECRET),
            Parameter(key = "level", label = "Level", type = ParameterType.STRING, isRequired = false, defaultValue = "info"),
        ),
        protocolVersion = "2025-06-18",
    )

    private val storedStdio = McpServerDefinition(
        id = "stored",
        name = "Stored",
        description = "stored description",
        transportType = TransportType.STDIO,
        stdioConfig = StdioConfig(commandTemplate = listOf("my-server", "--flag", "a b")),
        protocolVersion = "2025-11-25",
    )

    private val storedHttp = McpServerDefinition(
        id = "remote",
        name = "Remote",
        description = "remote description",
        transportType = TransportType.HTTP,
        httpConfig = HttpConfig(
            urlTemplate = "https://example.test/mcp",
            headersTemplate = mapOf("X-One" to "1", "X-Two" to "2"),
            timeoutMs = 15_000,
        ),
    )

    private fun instance(name: String = "My instance", serverId: String = "stored"): McpInstance {
        val now = LocalDateTime.now()
        return McpInstance(id = "i-1", serverId = serverId, name = name, parameterValues = emptyMap(), createdAt = now, updatedAt = now)
    }

    private fun form(
        existingInstance: McpInstance? = null,
        existingServerDef: McpServerDefinition? = null,
        templateDefinition: McpServerDefinition? = null,
    ) = McpInstanceFormState(existingInstance, existingServerDef, templateDefinition)

    // ── prefill ──────────────────────────────────────────────────────────────

    @Test
    fun `a blank form has empty text fields, the STDIO tab and a one minute timeout`() {
        val form = form()

        assertEquals("", form.instanceName)
        assertEquals("", form.description)
        assertEquals("", form.command)
        assertEquals("", form.args)
        assertEquals("", form.workingDir)
        assertEquals("", form.envVars)
        assertEquals("", form.url)
        assertEquals("", form.headers)
        assertEquals("60000", form.timeoutMs)
        assertEquals(0, form.selectedTab)
        assertEquals(TransportType.STDIO, form.transportType)
        assertNull(form.protocolVersion)
        assertNull(form.activeTemplate)
        assertFalse(form.isTemplateMode)
        assertFalse(form.isAdvancedVisible)
    }

    @Test
    fun `a template prefills the name, the raw fields and the parameter defaults`() {
        val form = form(templateDefinition = template)

        assertTrue(form.isTemplateMode)
        assertEquals(template, form.activeTemplate)
        assertEquals("GitHub", form.instanceName)
        assertEquals("GitHub tools", form.description)
        assertEquals("npx", form.command)
        assertEquals("-y github-mcp {{token}}", form.args)
        assertEquals("/work", form.workingDir)
        assertEquals("LOG_LEVEL={{level}}\nREGION=eu", form.envVars)
        assertEquals("2025-06-18", form.protocolVersion)
        assertEquals(mapOf("token" to "", "level" to "info"), form.templateParamValues)
    }

    @Test
    fun `an existing instance prefills from its stored definition`() {
        val form = form(existingInstance = instance(name = "Renamed"), existingServerDef = storedStdio)

        assertEquals("Renamed", form.instanceName)
        assertEquals("stored description", form.description)
        assertEquals("my-server", form.command)
        assertEquals("--flag a b", form.args)
        assertEquals("2025-11-25", form.protocolVersion)
        assertEquals(0, form.selectedTab)
    }

    @Test
    fun `an HTTP definition opens the HTTP tab with its url, headers and timeout`() {
        val form = form(existingInstance = instance(serverId = "remote"), existingServerDef = storedHttp)

        assertEquals(1, form.selectedTab)
        assertEquals(TransportType.HTTP, form.transportType)
        assertEquals("https://example.test/mcp", form.url)
        assertEquals("X-One=1\nX-Two=2", form.headers)
        assertEquals("15000", form.timeoutMs)
    }

    @Test
    fun `editing ignores the template mode even when a template is passed`() {
        val form = form(existingInstance = instance(), existingServerDef = storedStdio, templateDefinition = template)

        assertNull(form.activeTemplate)
        assertFalse(form.isTemplateMode)
    }

    @Test
    fun `fields the stored definition lacks fall back to the template one by one`() {
        val form = form(existingInstance = instance(), existingServerDef = storedStdio, templateDefinition = template)

        assertEquals("my-server", form.command)
        assertEquals("/work", form.workingDir)
        // The stored definition has a STDIO config, so its empty environment is not replaced.
        assertEquals("", form.envVars)
        assertEquals("2025-11-25", form.protocolVersion)
    }

    @Test
    fun `a stored definition without a protocol version falls back to the template version`() {
        val withoutVersion = storedStdio.copy(protocolVersion = null)

        val form = form(existingInstance = instance(), existingServerDef = withoutVersion, templateDefinition = template)

        assertEquals("2025-06-18", form.protocolVersion)
    }

    // ── building definitions ─────────────────────────────────────────────────

    @Test
    fun `the simple template view resolves the parameters into the definition`() {
        val form = form(templateDefinition = template)
        form.setTemplateParam("token", "abc123")
        form.setTemplateParam("level", "debug")
        form.instanceName = "Renamed"
        form.description = "Edited description"
        form.protocolVersion = null

        val definition = form.buildServerDefinition("srv-1")

        assertEquals("srv-1", definition.id)
        assertEquals("Renamed", definition.name)
        assertEquals("Edited description", definition.description)
        assertNull(definition.protocolVersion)
        assertEquals(listOf("npx", "-y", "github-mcp", "abc123"), definition.stdioConfig?.commandTemplate)
        assertEquals(mapOf("LOG_LEVEL" to "debug", "REGION" to "eu"), definition.stdioConfig?.envTemplate)
        assertEquals("/work", definition.stdioConfig?.workingDirectory)
    }

    @Test
    fun `setting a template parameter keeps the other values`() {
        val form = form(templateDefinition = template)

        form.setTemplateParam("token", "abc123")

        assertEquals(mapOf("token" to "abc123", "level" to "info"), form.templateParamValues)
    }

    @Test
    fun `the advanced view of a template builds from the raw fields instead`() {
        val form = form(templateDefinition = template)
        form.setTemplateParam("token", "abc123")
        form.isAdvancedVisible = true
        form.command = "custom"
        form.args = "--port 80"

        val definition = form.buildServerDefinition("srv-1")

        assertEquals(listOf("custom", "--port", "80"), definition.stdioConfig?.commandTemplate)
        assertEquals(listOf("global"), definition.tags)
    }

    @Test
    fun `the STDIO form builds a global STDIO definition from the parsed fields`() {
        val form = form()
        form.instanceName = "Files"
        form.description = "File access"
        form.command = "npx -y \"my server\""
        form.args = "--root '/tmp/a b'"
        form.workingDir = "  "
        form.envVars = "# comment\nMODE = fast\n\nbroken line\nURL=http://x?a=b"
        form.protocolVersion = "2024-11-05"

        val definition = form.buildServerDefinition("srv-1")

        assertEquals(
            McpServerDefinition(
                id = "srv-1",
                name = "Files",
                description = "File access",
                transportType = TransportType.STDIO,
                stdioConfig = StdioConfig(
                    commandTemplate = listOf("npx", "-y", "my server", "--root", "/tmp/a b"),
                    envTemplate = mapOf("MODE" to "fast", "URL" to "http://x?a=b"),
                    workingDirectory = null,
                ),
                protocolVersion = "2024-11-05",
                tags = listOf("global"),
            ),
            definition,
        )
    }

    @Test
    fun `a non blank working directory is kept as typed`() {
        val form = form()
        form.workingDir = "/srv/app"

        assertEquals("/srv/app", form.buildServerDefinition("srv-1").stdioConfig?.workingDirectory)
    }

    @Test
    fun `the HTTP tab builds a global HTTP definition and drops the STDIO config`() {
        val form = form(existingInstance = instance(serverId = "remote"), existingServerDef = storedHttp)
        form.instanceName = "Remote"
        form.headers = "X-Trace = on"
        form.timeoutMs = "2500"

        val definition = form.buildServerDefinition("srv-1")

        assertEquals(TransportType.HTTP, definition.transportType)
        assertNull(definition.stdioConfig)
        assertEquals(HttpConfig("https://example.test/mcp", mapOf("X-Trace" to "on"), 2500), definition.httpConfig)
        assertEquals(listOf("global"), definition.tags)
    }

    @Test
    fun `an unparsable HTTP timeout falls back to one minute`() {
        val form = form()
        form.selectedTab = 1
        form.url = "https://example.test/mcp"
        form.timeoutMs = "soon"

        assertEquals(60_000L, form.buildServerDefinition("srv-1").httpConfig?.timeoutMs)
    }

    @Test
    fun `switching the tab changes the kind of definition that is built`() {
        val form = form(existingInstance = instance(), existingServerDef = storedStdio)
        form.command = "my-server"

        assertEquals(TransportType.STDIO, form.buildServerDefinition("srv-1").transportType)

        form.selectedTab = 1
        form.url = "https://example.test/mcp"

        assertEquals(TransportType.HTTP, form.buildServerDefinition("srv-1").transportType)
    }
}
