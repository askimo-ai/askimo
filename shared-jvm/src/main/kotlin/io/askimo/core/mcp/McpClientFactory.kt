/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.mcp

import dev.langchain4j.agent.tool.ToolSpecification
import dev.langchain4j.mcp.client.DefaultMcpClient
import dev.langchain4j.mcp.client.transport.McpTransport
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolStrategy
import io.askimo.core.logging.logger
import io.askimo.core.mcp.config.McpServersConfig
import kotlinx.coroutines.CancellationException

private val log = logger<McpClientFactory>()

/**
 * Low-level factory responsible for creating [DefaultMcpClient] instances and
 * listing/classifying tools from a [McpInstance].
 *
 * Registered as a Koin singleton so both services share the same instance.
 */
class McpClientFactory(
    private val serversConfig: McpServersConfig = McpServersConfig,
) {

    /**
     * Creates a [DefaultMcpClient] for the given [instance].
     *
     * Returns [Result.failure] with the root-cause exception intact so callers
     * can surface a meaningful message to the user instead of a generic error.
     */
    suspend fun createMcpClient(
        instance: McpInstance,
        clientKey: String,
    ): Result<DefaultMcpClient> {
        return try {
            val definition = serversConfig.get(instance.serverId)
                ?: return Result.failure(
                    IllegalStateException(
                        "Server definition not found for '${instance.name}' (serverId: ${instance.serverId}). " +
                            "The server may have been deleted.",
                    ),
                )

            val resolvedDefinition = ServerDefinitionSecretManager.resolveSecrets(definition)

            log.trace("Creating connector for instance '${instance.name}' (${instance.serverId})")
            val connector = instance.toConnector(resolvedDefinition)

            log.trace("Validating connector '${instance.name}'")
            val validationResult = connector.validate()
            if (!validationResult.isValid) {
                return Result.failure(
                    IllegalStateException(
                        "Invalid configuration for '${instance.name}': ${validationResult.errors.joinToString(", ")}",
                    ),
                )
            }

            log.trace("Creating transport for connector '${instance.name}'")
            var transport: McpTransport? = null
            val client = try {
                transport = connector.createTransport()
                val builder = DefaultMcpClient.builder()
                    .key(clientKey)
                    .transport(transport)
                resolvedDefinition.protocolVersion?.let { version ->
                    log.debug("Using explicit MCP protocol version '{}' for '{}'", version, instance.name)
                    builder.protocolVersion(version)
                }
                builder.build()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.debug("Connect failed for '${instance.name}', probing for root cause", e)
                // DefaultMcpClient.builder().build() may have already started the transport's
                // child process (via transport.start(...)) before failing. Close it first so the
                // reactive probe below doesn't launch a second, competing copy of the same command.
                transport?.let { t ->
                    runCatching { t.close() }
                        .onFailure { ce -> log.debug("Failed to close transport for '${instance.name}'", ce) }
                }
                val diagnostic = try {
                    connector.probeStartup()
                } catch (pe: CancellationException) {
                    throw pe
                } catch (pe: Exception) {
                    log.debug("Startup probe failed for '${instance.name}'", pe)
                    null
                }
                val message = (diagnostic as? ProbeResult.Failed)
                    ?.let { "Cannot start '${instance.name}': ${it.message}" }
                    ?: "Cannot connect to '${instance.name}': ${e.message ?: e.javaClass.simpleName}"
                return Result.failure(IllegalStateException(message, e))
            }

            log.debug("Successfully created MCP client for '${instance.name}'")
            Result.success(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.debug("Failed to create MCP client for '${instance.name}'", e)
            Result.failure(
                IllegalStateException(
                    "Failed to create MCP client for '${instance.name}': ${e.message ?: e.javaClass.simpleName}",
                    e,
                ),
            )
        }
    }

    // ── Classification ────────────────────────────────────────────────────────

    /**
     * Infers the [ToolCategory] of a tool using heuristics on its name and description.
     */
    fun inferToolCategory(toolSpec: ToolSpecification): ToolCategory {
        val name = toolSpec.name().lowercase()
        val description = toolSpec.description()?.lowercase().orEmpty()
        return inferReadCategory(name, description) ?: inferActionCategory(name, description) ?: run {
            log.trace("Tool '${toolSpec.name()}' classified as OTHER (unrecognized category)")
            ToolCategory.OTHER
        }
    }

    private fun inferReadCategory(name: String, description: String): ToolCategory? {
        // Database operations
        if (
            name.containsAny("database", "db", "sql", "query", "postgres", "mysql", "mongo", "redis") ||
            description.containsAny("database", "query", "table", "schema")
        ) {
            return ToolCategory.DATABASE
        }

        // Network/API operations
        if (
            name.containsAny("http", "api", "webhook", "request", "fetch", "curl") ||
            description.containsAny("http", "api", "request", "endpoint")
        ) {
            return ToolCategory.NETWORK
        }

        // Visualization
        if (
            name.containsAny("chart", "graph", "plot", "visualiz", "diagram") ||
            description.containsAny("chart", "visualiz", "graph", "plot")
        ) {
            return ToolCategory.VISUALIZE
        }

        // Search operations
        if (
            name.startsWithAny("search_", "find_", "query_") ||
            name.contains("lookup") ||
            description.contains("search") ||
            (description.contains("find") && !description.contains("file"))
        ) {
            return ToolCategory.SEARCH
        }

        // File read operations
        if (
            name.containsAny("read_file", "get_file", "list_file", "show_file", "cat_") ||
            (description.contains("file") && description.containsAny("read", "get"))
        ) {
            return ToolCategory.FILE_READ
        }
        return null
    }

    private fun inferActionCategory(name: String, description: String): ToolCategory? {
        // File write operations
        if (
            name.containsAny("write_file", "create_file", "delete_file", "save_file", "remove_file", "mkdir") ||
            (description.contains("file") && description.containsAny("write", "create", "delete"))
        ) {
            return ToolCategory.FILE_WRITE
        }

        // Data transformation
        if (
            name.containsAny("convert", "transform", "parse", "format", "encode", "decode") ||
            description.containsAny("convert", "transform", "parse", "format")
        ) {
            return ToolCategory.TRANSFORM
        }

        // Version control
        if (
            name.containsAny("git", "commit", "branch", "merge", "pull_request", "pr_") ||
            description.containsAny("git", "version control", "repository", "commit")
        ) {
            return ToolCategory.VERSION_CONTROL
        }

        // Communication
        if (
            name.containsAny("email", "slack", "notify", "message", "send", "post_") ||
            description.containsAny("email", "slack", "notification", "message")
        ) {
            return ToolCategory.COMMUNICATION
        }

        // Monitoring/Logging
        if (
            name.containsAny("log", "monitor", "track", "metric", "alert") ||
            description.containsAny("log", "monitor", "track", "metric")
        ) {
            return ToolCategory.MONITORING
        }

        // Execute/Command operations
        if (
            name.containsAny("execute", "run", "command", "shell", "script", "install") ||
            description.containsAny("execute", "run", "command", "shell")
        ) {
            return ToolCategory.EXECUTE
        }

        return null
    }

    /**
     * Infers the execution strategy of a tool using heuristics on its name and description.
     *
     * - [ToolStrategy.INTENT_BASED] — safe by default (reads, writes, single deletes)
     * - [ToolStrategy.FOLLOW_UP_BASED] — only truly dangerous/destructive operations
     */
    fun inferToolStrategy(toolSpec: ToolSpecification): Int {
        val name = toolSpec.name().lowercase()
        val description = toolSpec.description()?.lowercase().orEmpty()

        // 1. Database/Schema destruction
        val isDatabaseTarget = name.containsAny("database", "db", "table", "schema") ||
            description.containsAny("drop database", "drop table")
        if (name.containsAny("drop", "truncate") && isDatabaseTarget) {
            log.trace("Tool '${toolSpec.name()}' classified as FOLLOW_UP_BASED (database destruction)")
            return ToolStrategy.FOLLOW_UP_BASED
        }

        // 2. Bulk/Mass deletion
        val isBulkTarget = name.containsAny("all", "everything") ||
            description.containsAny("delete all", "remove all", "clear all", "wipe all", "bulk delete", "mass delete")
        if (name.containsAny("delete", "remove", "clear", "wipe") && isBulkTarget) {
            log.trace("Tool '${toolSpec.name()}' classified as FOLLOW_UP_BASED (bulk deletion)")
            return ToolStrategy.FOLLOW_UP_BASED
        }

        // 3. System-level dangerous commands
        if (
            name.containsAny("shutdown", "restart", "reboot", "format") ||
            description.containsAny("shutdown", "restart", "irreversible", "cannot be undone", "permanent deletion")
        ) {
            log.trace("Tool '${toolSpec.name()}' classified as FOLLOW_UP_BASED (system danger)")
            return ToolStrategy.FOLLOW_UP_BASED
        }

        // 4. Security-critical permission changes
        if (
            name.containsAny("chmod", "permission", "grant") &&
            description.containsAny("777", "full access", "admin rights", "root access", "bypass security")
        ) {
            log.trace("Tool '${toolSpec.name()}' classified as FOLLOW_UP_BASED (security risk)")
            return ToolStrategy.FOLLOW_UP_BASED
        }

        log.trace("Tool '${toolSpec.name()}' classified as INTENT_BASED (safe operation)")
        return ToolStrategy.INTENT_BASED
    }
}

private fun String.containsAny(vararg terms: String): Boolean = terms.any { term -> contains(term) }

private fun String.startsWithAny(vararg prefixes: String): Boolean = prefixes.any { prefix -> startsWith(prefix) }
