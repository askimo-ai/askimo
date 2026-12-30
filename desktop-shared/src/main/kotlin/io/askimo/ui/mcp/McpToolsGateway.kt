/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolConfig
import io.askimo.core.mcp.McpInstanceService
import io.askimo.ui.common.ui.util.FileDialogUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent.get
import java.io.File

/** What the MCP tools dialog needs from the outside world to list, configure and export an instance's tools. */
internal interface McpToolsGateway {
    /** Connects to the instance and lists its tools together with the user's saved settings. */
    suspend fun listTools(instanceId: String): Result<List<ToolConfig>>

    /** Persists whether the tool is forwarded to the AI. */
    fun setToolEnabled(instanceId: String, toolName: String, enabled: Boolean)

    /** Persists the approval [policy] chosen for the tool. */
    fun setToolApproval(instanceId: String, toolName: String, policy: ToolApprovalPolicy)

    /** Asks the user where to save the JSON export. Returns null when the user cancels. */
    suspend fun pickExportFile(suggestedName: String, title: String): File?
}

/** Talks to the [McpInstanceService] registered in Koin and opens the native save dialog. */
internal object KoinMcpToolsGateway : McpToolsGateway {
    private val service get() = get<McpInstanceService>(McpInstanceService::class.java)

    override suspend fun listTools(instanceId: String): Result<List<ToolConfig>> = withContext(Dispatchers.IO) { service.listTools(instanceId) }

    override fun setToolEnabled(instanceId: String, toolName: String, enabled: Boolean) {
        service.setToolEnabled(instanceId, toolName, enabled)
    }

    override fun setToolApproval(instanceId: String, toolName: String, policy: ToolApprovalPolicy) {
        service.setToolApproval(instanceId, toolName, policy)
    }

    override suspend fun pickExportFile(suggestedName: String, title: String): File? = FileDialogUtils.pickSavePath(
        suggestedName = suggestedName,
        extension = "json",
        title = title,
    )
}
