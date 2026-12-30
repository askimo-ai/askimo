/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.core.mcp.McpClientFactory
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.ServerDefinitionSecretManager
import io.askimo.core.mcp.config.McpServersConfig
import org.koin.java.KoinJavaComponent.get
import java.time.LocalDateTime

/** What the MCP instance dialog needs from the outside world to test and store a server. */
internal interface McpConnectionGateway {
    /**
     * Stores [serverDef] so the client factory can find it, connects and lists the server's tools.
     * When [isTemporary] the stored definition is removed again afterwards, whatever the outcome.
     */
    suspend fun listTools(
        serverId: String,
        serverDef: McpServerDefinition,
        instanceName: String,
        isTemporary: Boolean,
    ): Result<List<ToolSpecification>>

    /** Permanently stores [serverDef]. */
    fun save(serverDef: McpServerDefinition)
}

/** Connects through the [McpClientFactory] registered in Koin and stores definitions in [McpServersConfig]. */
internal object KoinMcpConnectionGateway : McpConnectionGateway {
    override suspend fun listTools(
        serverId: String,
        serverDef: McpServerDefinition,
        instanceName: String,
        isTemporary: Boolean,
    ): Result<List<ToolSpecification>> {
        save(serverDef)
        return try {
            val now = LocalDateTime.now()
            val instance = McpInstance(
                id = serverId,
                serverId = serverId,
                name = instanceName,
                parameterValues = emptyMap(),
                isEnabled = true,
                createdAt = now,
                updatedAt = now,
            )
            get<McpClientFactory>(McpClientFactory::class.java)
                .createMcpClient(instance, "test-connection-$serverId")
                .map { it.listTools() }
        } finally {
            if (isTemporary) {
                McpServersConfig.remove(serverId)
            }
        }
    }

    override fun save(serverDef: McpServerDefinition) {
        val (protectedDef, _) = ServerDefinitionSecretManager.protectSecrets(serverDef)
        McpServersConfig.add(protectedDef)
    }
}
