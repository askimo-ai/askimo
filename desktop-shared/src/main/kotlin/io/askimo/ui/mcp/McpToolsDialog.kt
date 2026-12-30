/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.config.McpServersConfig
import io.askimo.ui.common.components.inlineErrorMessage
import io.askimo.ui.common.components.inlineSuccessMessage
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/** Lists the tools exposed by [instance] and lets the user enable, search, set the approval policy of and export them. */
@Composable
fun mcpToolsDialog(
    instance: McpInstance,
    onDismiss: () -> Unit,
) {
    mcpToolsDialogWithGateway(instance, KoinMcpToolsGateway, onDismiss)
}

@Composable
internal fun mcpToolsDialogWithGateway(
    instance: McpInstance,
    gateway: McpToolsGateway,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(gateway) { McpToolsState(gateway, scope) }
    val serverDefinition = remember(instance.serverId) { McpServersConfig.get(instance.serverId) }
    val exportDialogTitle = stringResource("mcp.tools.dialog.export")

    LaunchedEffect(instance.id) { state.load(instance.id) }

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        onCloseRequest = onDismiss,
        width = 800.dp,
        title = { Text(text = stringResource("mcp.tools.dialog.title", instance.name)) },
        stickyHeader = { mcpToolsSearchField(state) },
        actions = { mcpToolsActions(state, instance.name, exportDialogTitle, onDismiss) },
    ) {
        mcpInstanceInfoCard(instance, serverDefinition)
        mcpToolsBody(state, instance.id)
        mcpExportFeedback(state.exportResult)
    }
}

@Composable
private fun mcpToolsSearchField(state: McpToolsState) {
    if (state.hasTools) {
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = { query -> state.searchQuery = query },
            placeholder = { Text(stringResource("mcp.tools.dialog.search.placeholder")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            colors = AppColors.outlinedTextFieldColors(),
        )
    }
}

@Composable
private fun mcpToolsActions(
    state: McpToolsState,
    instanceName: String,
    exportDialogTitle: String,
    onDismiss: () -> Unit,
) {
    if (state.hasTools) {
        secondaryButton(onClick = { state.export(instanceName, exportDialogTitle) }) {
            Text(stringResource("mcp.tools.dialog.export"))
        }
        Spacer(modifier = Modifier.width(Spacing.small))
    }
    primaryButton(onClick = onDismiss) {
        Text(stringResource("dialog.close"))
    }
}

@Composable
private fun mcpToolsBody(state: McpToolsState, instanceId: String) {
    val loadedTools = state.tools
    val loadError = state.loadError
    when {
        state.isLoading -> mcpToolsLoading()

        loadError != null -> inlineErrorMessage(errorMessage = loadError)

        loadedTools.isNullOrEmpty() -> Text(
            text = stringResource("mcp.tools.dialog.empty"),
            style = AppTextStyles.bodySecondary,
        )

        else -> mcpToolsList(state, instanceId, totalCount = loadedTools.size)
    }
}

@Composable
private fun mcpToolsLoading() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppComponents.loadingSpinner(size = 24.dp)
        Text(
            text = stringResource("mcp.tools.dialog.loading"),
            style = AppTextStyles.bodySecondary,
        )
    }
}

@Composable
private fun mcpToolsList(state: McpToolsState, instanceId: String, totalCount: Int) {
    val shownTools = state.filteredTools
    Text(
        text = if (state.searchQuery.isBlank()) {
            stringResource("mcp.tools.dialog.count", totalCount)
        } else {
            stringResource("mcp.tools.dialog.search.count", shownTools.size, totalCount)
        },
        style = AppTextStyles.caption,
    )

    if (shownTools.isEmpty()) {
        Text(
            text = stringResource("mcp.tools.dialog.search.empty"),
            style = AppTextStyles.bodySecondary,
        )
    } else {
        shownTools.forEach { tool ->
            val toolName = tool.specification.name()
            mcpToolCard(
                tool = tool,
                onEnabledChange = { enabled -> state.setToolEnabled(instanceId, toolName, enabled) },
                onPolicyChange = { policy -> state.setToolApproval(instanceId, toolName, policy) },
            )
        }
    }
}

@Composable
private fun mcpExportFeedback(result: McpToolsExportResult?) {
    when (result) {
        is McpToolsExportResult.Saved -> inlineSuccessMessage(
            message = stringResource("mcp.tools.dialog.export.success").replace("{0}", result.path),
        )

        is McpToolsExportResult.Failed -> inlineErrorMessage(
            errorMessage = stringResource("mcp.tools.dialog.export.failed").replace("{0}", result.reason),
        )

        null -> Unit
    }
}
