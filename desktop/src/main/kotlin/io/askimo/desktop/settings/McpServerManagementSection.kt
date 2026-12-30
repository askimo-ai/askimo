/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpInstanceService
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.McpServerTemplateRegistry
import io.askimo.core.mcp.config.McpServersConfig
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.mcp.McpTemplateSection
import io.askimo.ui.mcp.addMcpInstanceDialog
import io.askimo.ui.mcp.mcpServerCatalogDialog
import io.askimo.ui.mcp.mcpToolsDialog
import kotlinx.coroutines.launch
import org.koin.java.KoinJavaComponent.get
import java.awt.Desktop
import java.net.URI

private val log = currentFileLogger()

@Composable
fun mcpServerTemplatesSection() {
    val mcpService = remember { get<McpInstanceService>(McpInstanceService::class.java) }
    var mcpInstances by remember { mutableStateOf(mcpService.getInstances()) }
    var isCatalogDialogVisible by remember { mutableStateOf(false) }
    var isAddMcpDialogVisible by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<McpServerDefinition?>(null) }
    var editingMcpInstance by remember { mutableStateOf<McpInstance?>(null) }
    var deletingMcpInstance by remember { mutableStateOf<McpInstance?>(null) }
    val scope = rememberCoroutineScope()

    val scrollState = rememberScrollState()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = Spacing.extraLarge, top = Spacing.extraLarge, bottom = Spacing.extraLarge, end = Spacing.scrollbarGutter),
                verticalArrangement = Arrangement.spacedBy(Spacing.large),
            ) {
                // Page title — consistent with all other settings sections
                Text(
                    text = stringResource("mcp.instances.title"),
                    style = AppTextStyles.pageTitle,
                    modifier = Modifier.padding(bottom = Spacing.small),
                )

                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource("mcp.instances.description"),
                            style = AppTextStyles.caption,
                        )
                        linkButton(
                            onClick = {
                                try {
                                    if (Desktop.isDesktopSupported()) {
                                        Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/desktop/mcp-integration/"))
                                    }
                                } catch (_: Exception) {}
                            },
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                text = stringResource("mcp.servers.guide"),
                                style = AppTextStyles.caption,
                                modifier = Modifier.padding(start = Spacing.extraSmall),
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        themedTooltip(text = stringResource("mcp.instance.add.tooltip")) {
                            primaryButton(
                                onClick = { isCatalogDialogVisible = true },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(Modifier.width(Spacing.small))
                                Text(stringResource("mcp.instance.add"))
                            }
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
                    ) {
                        if (mcpInstances.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(Spacing.extraLarge),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource("mcp.instances.empty"),
                                    style = AppTextStyles.bodySecondary,
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier.padding(Spacing.medium),
                                verticalArrangement = Arrangement.spacedBy(Spacing.small),
                            ) {
                                mcpInstances.forEach { instance ->
                                    key(instance.id) {
                                        mcpInstanceCard(
                                            instance = instance,
                                            onToggleEnabled = {
                                                scope.launch {
                                                    mcpService.updateInstance(
                                                        instanceId = instance.id,
                                                        enabled = !instance.isEnabled,
                                                    ).onFailure { log.warn("Failed to toggle MCP server '${instance.name}'", it) }
                                                    mcpInstances = mcpService.getInstances()
                                                }
                                            },
                                            onEdit = { editingMcpInstance = instance },
                                            onDelete = { deletingMcpInstance = instance },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = stringResource("mcp.instances.count", mcpInstances.size.toString()),
                        style = AppTextStyles.hint,
                    )
                }
            }
        }

        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }

    // Step 1 — Catalog picker (shown when user clicks "Add")
    if (isCatalogDialogVisible) {
        mcpServerCatalogDialog(
            sections = builtInTemplateSections(),
            onSelectTemplate = { template ->
                selectedTemplate = template
                isCatalogDialogVisible = false
                isAddMcpDialogVisible = true
            },
            onManualSetup = {
                selectedTemplate = null
                isCatalogDialogVisible = false
                isAddMcpDialogVisible = true
            },
            onDismiss = { isCatalogDialogVisible = false },
        )
    }

    // Step 2 — Add MCP Instance Dialog (pre-filled from template, or blank for manual)
    if (isAddMcpDialogVisible) {
        addMcpInstanceDialog(
            templateDefinition = selectedTemplate,
            onDismiss = {
                isAddMcpDialogVisible = false
                selectedTemplate = null
            },
            onSave = { serverId, name, parameters ->
                scope.launch {
                    mcpService.createInstance(
                        serverId = serverId,
                        name = name,
                        parameterValues = parameters,
                    ).onFailure { log.warn("Failed to add MCP server '$name'", it) }
                    mcpInstances = mcpService.getInstances()
                }
                isAddMcpDialogVisible = false
                selectedTemplate = null
            },
        )
    }

    // Edit MCP Instance Dialog
    editingMcpInstance?.let { instance ->
        addMcpInstanceDialog(
            existingInstance = instance,
            onDismiss = { editingMcpInstance = null },
            onSave = { serverId, name, parameters ->
                scope.launch {
                    mcpService.updateInstance(
                        instanceId = instance.id,
                        name = name,
                        parameterValues = parameters,
                    ).onFailure { log.warn("Failed to update MCP server '${instance.name}'", it) }
                    mcpInstances = mcpService.getInstances()
                }
                editingMcpInstance = null
            },
        )
    }

    // Delete Global Instance Confirmation
    deletingMcpInstance?.let { instance ->
        AppComponents.alertDialog(
            onDismissRequest = { deletingMcpInstance = null },
            title = { Text(stringResource("mcp.instance.delete.confirm.title")) },
            text = { Text(stringResource("mcp.instance.delete.confirm.message", instance.name)) },
            confirmButton = {
                dangerButton(
                    onClick = {
                        scope.launch {
                            mcpService.deleteInstance(instance.id)
                                .onFailure { log.warn("Failed to delete MCP server '${instance.name}'", it) }
                            mcpInstances = mcpService.getInstances()
                        }
                        deletingMcpInstance = null
                    },
                ) {
                    Text(stringResource("action.delete"))
                }
            },
            dismissButton = {
                secondaryButton(onClick = { deletingMcpInstance = null }) {
                    Text(stringResource("dialog.cancel"))
                }
            },
        )
    }
}

@Composable
private fun mcpInstanceCard(
    instance: McpInstance,
    onToggleEnabled: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val serverDef = remember(instance.serverId) { McpServersConfig.get(instance.serverId) }
    var isToolsDialogVisible by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = AppColors.cardColors(AppColors.Elevation.EMPHASIS),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = instance.name,
                        style = AppTextStyles.sectionTitle,
                    )
                }

                serverDef?.let { def ->
                    Text(
                        text = def.description,
                        style = AppTextStyles.caption,
                    )
                }

                Text(
                    text = stringResource("mcp.instance.server.label", instance.serverId),
                    style = AppTextStyles.caption,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                themedTooltip(
                    text = stringResource(
                        if (instance.isEnabled) "mcp.instance.disable.tooltip" else "mcp.instance.enable.tooltip",
                    ),
                ) {
                    Switch(
                        checked = instance.isEnabled,
                        onCheckedChange = { onToggleEnabled() },
                        modifier = Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .size(width = 44.dp, height = 24.dp),
                    )
                }

                themedTooltip(text = stringResource("mcp.instance.view.tools.tooltip")) {
                    IconButton(
                        onClick = { isToolsDialogVisible = true },
                        modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Build,
                            contentDescription = stringResource("mcp.instance.view.tools.tooltip"),
                            tint = AppTextStyles.primaryContent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                themedTooltip(text = stringResource("mcp.instance.edit.tooltip")) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource("mcp.instance.edit.tooltip"),
                            tint = AppTextStyles.primaryContent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                themedTooltip(text = stringResource("mcp.instance.delete.tooltip")) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource("mcp.instance.delete.tooltip"),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }

    if (isToolsDialogVisible) {
        mcpToolsDialog(
            instance = instance,
            onDismiss = { isToolsDialogVisible = false },
        )
    }
}

/**
 * Builds [McpTemplateSection]s from the built-in [McpServerTemplateRegistry], one per
 * category (excluding the synthetic "All" entry, which [mcpServerCatalogDialog] always
 * derives itself from the union of every section).
 */
private fun builtInTemplateSections(): List<McpTemplateSection> = McpServerTemplateRegistry.CATEGORIES.drop(1).map { category ->
    McpTemplateSection(label = category, templates = McpServerTemplateRegistry.getByCategory(category))
}
