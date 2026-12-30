/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.mcp.HttpConfig
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.McpServerTemplateRegistry
import io.askimo.core.mcp.StdioConfig
import io.askimo.core.mcp.TransportType

private const val DEFAULT_TIMEOUT_MS = "60000"
private const val FALLBACK_TIMEOUT_MS = 60000L

/**
 * Form values of the MCP instance dialog.
 *
 * Every field is pre-filled from the stored definition of [existingInstance] first and from
 * [templateDefinition] second, field by field. A template only drives the simple parameter view
 * when creating a new instance: editing ignores it ([activeTemplate] is `null`).
 */
internal class McpInstanceFormState(
    existingInstance: McpInstance?,
    existingServerDef: McpServerDefinition?,
    templateDefinition: McpServerDefinition?,
) {
    private val sources = listOfNotNull(existingServerDef, templateDefinition)

    /** The catalog template when creating a new instance, `null` for manual setup and editing. */
    val activeTemplate: McpServerDefinition? = templateDefinition.takeIf { existingInstance == null }

    val isTemplateMode: Boolean get() = activeTemplate != null

    var instanceName by mutableStateOf(existingInstance?.name ?: templateDefinition?.name.orEmpty())
    var description by mutableStateOf(sources.firstOrNull()?.description.orEmpty())

    /** Values of the template parameters, keyed by [io.askimo.core.mcp.Parameter.key]. */
    var templateParamValues by mutableStateOf(
        templateDefinition?.parameters.orEmpty().associate { it.key to it.defaultValue.orEmpty() },
    )
        private set

    /** Whether the raw fields replace the template parameter view (template mode only). */
    var isAdvancedVisible by mutableStateOf(false)

    /** 0 = STDIO, 1 = HTTP. */
    var selectedTab by mutableStateOf(if (sources.firstOrNull()?.transportType == TransportType.HTTP) 1 else 0)

    var command by mutableStateOf(prefillStdio { commandTemplate.firstOrNull() }.orEmpty())
    var args by mutableStateOf(prefillStdio { commandTemplate.drop(1).joinToString(" ") }.orEmpty())
    var workingDir by mutableStateOf(prefillStdio { workingDirectory }.orEmpty())
    var envVars by mutableStateOf(prefillStdio { envTemplate.toKeyValueLines() }.orEmpty())

    var url by mutableStateOf(prefillHttp { urlTemplate }.orEmpty())
    var headers by mutableStateOf(prefillHttp { headersTemplate.toKeyValueLines() }.orEmpty())
    var timeoutMs by mutableStateOf(prefillHttp { timeoutMs.toString() } ?: DEFAULT_TIMEOUT_MS)

    /** `null` means auto-detect. */
    var protocolVersion by mutableStateOf(prefill { it.protocolVersion })

    val transportType: TransportType get() = if (selectedTab == 0) TransportType.STDIO else TransportType.HTTP

    fun setTemplateParam(key: String, value: String) {
        templateParamValues += key to value
    }

    fun buildServerDefinition(serverId: String): McpServerDefinition = when {
        activeTemplate != null && !isAdvancedVisible -> buildFromTemplate(activeTemplate, serverId)
        transportType == TransportType.STDIO -> buildStdioDefinition(serverId)
        else -> buildHttpDefinition(serverId)
    }

    private fun buildFromTemplate(template: McpServerDefinition, serverId: String): McpServerDefinition = McpServerTemplateRegistry.resolve(
        template = template,
        instanceId = serverId,
        instanceName = instanceName,
        paramValues = templateParamValues,
    ).copy(description = description, protocolVersion = protocolVersion)

    private fun buildStdioDefinition(serverId: String) = McpServerDefinition(
        id = serverId,
        name = instanceName,
        description = description,
        transportType = TransportType.STDIO,
        stdioConfig = StdioConfig(
            commandTemplate = parseCommandLine(command) + parseCommandLine(args),
            envTemplate = parseEnvironmentVariables(envVars),
            workingDirectory = workingDir.ifBlank { null },
        ),
        httpConfig = null,
        protocolVersion = protocolVersion,
        tags = GLOBAL_TAGS,
    )

    private fun buildHttpDefinition(serverId: String) = McpServerDefinition(
        id = serverId,
        name = instanceName,
        description = description,
        transportType = TransportType.HTTP,
        stdioConfig = null,
        httpConfig = HttpConfig(
            urlTemplate = url,
            headersTemplate = parseEnvironmentVariables(headers),
            timeoutMs = timeoutMs.toLongOrNull() ?: FALLBACK_TIMEOUT_MS,
        ),
        protocolVersion = protocolVersion,
        tags = GLOBAL_TAGS,
    )

    private fun <T : Any> prefill(select: (McpServerDefinition) -> T?): T? = sources.firstNotNullOfOrNull(select)

    private fun <T : Any> prefillStdio(select: StdioConfig.() -> T?): T? = prefill { it.stdioConfig?.select() }

    private fun <T : Any> prefillHttp(select: HttpConfig.() -> T?): T? = prefill { it.httpConfig?.select() }

    private fun Map<String, String>.toKeyValueLines() = entries.joinToString("\n") { "${it.key}=${it.value}" }

    private companion object {
        val GLOBAL_TAGS = listOf("global")
    }
}
