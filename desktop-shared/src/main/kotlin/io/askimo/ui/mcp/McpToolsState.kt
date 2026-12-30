/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolConfig
import io.askimo.core.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How the last JSON export of the tools ended. */
internal sealed interface McpToolsExportResult {
    data class Saved(val path: String) : McpToolsExportResult

    data class Failed(val reason: String) : McpToolsExportResult
}

/**
 * What the tools dialog shows and changes: the tools of an instance, the search query, the
 * outcome of loading them and of the last export. Persisting goes through the [gateway].
 */
@Stable
internal class McpToolsState(
    private val gateway: McpToolsGateway,
    private val scope: CoroutineScope,
) {
    var tools by mutableStateOf<List<ToolConfig>?>(null)
        private set

    var isLoading by mutableStateOf(true)
        private set

    var loadError by mutableStateOf<String?>(null)
        private set

    var searchQuery by mutableStateOf("")

    var exportResult by mutableStateOf<McpToolsExportResult?>(null)
        private set

    /** The loaded tools matching [searchQuery]. */
    val filteredTools: List<ToolConfig> by derivedStateOf { filterTools(tools, searchQuery) }

    val hasTools: Boolean get() = !tools.isNullOrEmpty()

    /** Loads the tools of [instanceId], replacing the previous ones on success and recording [loadError] otherwise. */
    suspend fun load(instanceId: String) {
        isLoading = true
        loadError = null
        try {
            gateway.listTools(instanceId).fold(
                onSuccess = { tools = it },
                onFailure = { error -> loadError = toolsLoadFailureMessage(error) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.message ?: TOOLS_LOAD_FAILED_MESSAGE
        } finally {
            isLoading = false
        }
    }

    /** Reflects the change immediately, then persists it. */
    fun setToolEnabled(instanceId: String, toolName: String, enabled: Boolean) {
        tools = tools?.withToolEnabled(toolName, enabled)
        scope.launch(Dispatchers.IO) {
            gateway.setToolEnabled(instanceId, toolName, enabled)
        }
    }

    /** Persists the policy, then reflects it. */
    fun setToolApproval(instanceId: String, toolName: String, policy: ToolApprovalPolicy) {
        scope.launch(Dispatchers.IO) {
            gateway.setToolApproval(instanceId, toolName, policy)
            tools = tools?.withToolApproval(toolName, policy)
        }
    }

    /** Asks where to save, then writes the loaded tools as JSON. Does nothing without tools. */
    fun export(instanceName: String, dialogTitle: String) {
        val exportable = tools?.takeIf { it.isNotEmpty() } ?: return
        scope.launch {
            exportResult = exportToJson(exportable, instanceName, dialogTitle).fold(
                onSuccess = { path -> McpToolsExportResult.Saved(path) },
                onFailure = { error -> McpToolsExportResult.Failed(error.message ?: "Unknown error") },
            )
        }
    }

    private suspend fun exportToJson(
        exportable: List<ToolConfig>,
        instanceName: String,
        dialogTitle: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val targetFile = gateway.pickExportFile(exportSuggestedName(instanceName), dialogTitle)
                ?: error("Export cancelled")
            targetFile.writeText(toolsToJson(exportable), Charsets.UTF_8)
            targetFile.absolutePath
        }
    }
}
