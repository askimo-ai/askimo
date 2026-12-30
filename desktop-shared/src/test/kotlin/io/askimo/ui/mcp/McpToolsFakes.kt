/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.core.intent.ToolApprovalPolicy
import io.askimo.core.intent.ToolCategory
import io.askimo.core.intent.ToolConfig
import io.askimo.core.intent.ToolSource
import io.askimo.core.intent.ToolStrategy
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

internal data class EnabledCall(val instanceId: String, val toolName: String, val enabled: Boolean)

internal data class ApprovalCall(val instanceId: String, val toolName: String, val policy: ToolApprovalPolicy)

internal data class PickCall(val suggestedName: String, val title: String)

/** Records what the dialog persists and answers [listTools] with whatever [onList] returns. */
internal class FakeMcpToolsGateway : McpToolsGateway {
    var onList: suspend (String) -> Result<List<ToolConfig>> = { Result.success(emptyList()) }
    var exportTarget: File? = null
    var pickFailure: Throwable? = null

    /** Runs on the persisting thread before a call is recorded, so a test can hold persistence back. */
    var beforePersist: () -> Unit = {}

    val listCalls = CopyOnWriteArrayList<String>()
    val enabledCalls = CopyOnWriteArrayList<EnabledCall>()
    val approvalCalls = CopyOnWriteArrayList<ApprovalCall>()
    val pickCalls = CopyOnWriteArrayList<PickCall>()

    override suspend fun listTools(instanceId: String): Result<List<ToolConfig>> {
        listCalls.add(instanceId)
        return onList(instanceId)
    }

    override fun setToolEnabled(instanceId: String, toolName: String, enabled: Boolean) {
        beforePersist()
        enabledCalls.add(EnabledCall(instanceId, toolName, enabled))
    }

    override fun setToolApproval(instanceId: String, toolName: String, policy: ToolApprovalPolicy) {
        beforePersist()
        approvalCalls.add(ApprovalCall(instanceId, toolName, policy))
    }

    override suspend fun pickExportFile(suggestedName: String, title: String): File? {
        pickCalls.add(PickCall(suggestedName, title))
        pickFailure?.let { throw it }
        return exportTarget
    }
}

internal fun toolConfig(
    name: String,
    description: String? = null,
    category: ToolCategory = ToolCategory.DATABASE,
    strategy: Int = ToolStrategy.INTENT_BASED,
    approvalPolicy: ToolApprovalPolicy = ToolApprovalPolicy.DEFAULT,
    isEnabled: Boolean = true,
    isSelected: Boolean = true,
): ToolConfig = ToolConfig(
    specification = ToolSpecification.builder().name(name).description(description).build(),
    category = category,
    strategy = strategy,
    source = ToolSource.MCP_EXTERNAL,
    serverId = "instance-1",
    approvalPolicy = approvalPolicy,
    isEnabled = isEnabled,
    isSelected = isSelected,
)
