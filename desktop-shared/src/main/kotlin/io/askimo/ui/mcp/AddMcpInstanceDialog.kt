/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.mcp

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.langchain4j.agent.tool.ToolSpecification
import io.askimo.core.mcp.McpInstance
import io.askimo.core.mcp.McpServerDefinition
import io.askimo.core.mcp.Parameter
import io.askimo.core.mcp.ParameterType
import io.askimo.core.mcp.config.McpServersConfig
import io.askimo.ui.common.components.inlineErrorMessage
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.rememberDialogState
import io.askimo.ui.common.components.rememberSyncedTextFieldState
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/**
 * Dialog for creating or editing an MCP server instance.
 *
 * When [templateDefinition] is provided (selected from the catalog), the dialog renders
 * labeled parameter fields for each [io.askimo.core.mcp.Parameter] declared by the template
 * instead of showing the raw command/env textarea fields
 *
 * When [templateDefinition] is null (manual setup or editing an existing instance), the full
 * raw STDIO / HTTP configuration fields are shown.
 */
@Composable
fun addMcpInstanceDialog(
    existingInstance: McpInstance? = null,
    templateDefinition: McpServerDefinition? = null,
    onDismiss: () -> Unit,
    onSave: (serverId: String, name: String, parameters: Map<String, String>) -> Unit,
) {
    mcpInstanceDialog(
        existingInstance = existingInstance,
        templateDefinition = templateDefinition,
        gateway = KoinMcpConnectionGateway,
        onDismiss = onDismiss,
        onSave = onSave,
    )
}

@Composable
internal fun mcpInstanceDialog(
    existingInstance: McpInstance?,
    templateDefinition: McpServerDefinition?,
    gateway: McpConnectionGateway,
    onDismiss: () -> Unit,
    onSave: (serverId: String, name: String, parameters: Map<String, String>) -> Unit,
) {
    val dialogState = rememberDialogState()
    val scope = rememberCoroutineScope()

    // Editing an existing instance takes precedence over a template
    val form = remember(existingInstance, templateDefinition) {
        McpInstanceFormState(
            existingInstance = existingInstance,
            existingServerDef = existingInstance?.let { McpServersConfig.get(it.serverId) },
            templateDefinition = templateDefinition,
        )
    }
    val connection = remember(gateway) { McpConnectionState(gateway) }
    val existingServerId = existingInstance?.serverId

    AppComponents.scaffoldDialog(
        onDismissRequest = { /* modal: do not dismiss on outside click */ },
        properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false),
        onCloseRequest = onDismiss,
        width = 800.dp,
        title = { mcpDialogTitle(isEditing = existingInstance != null) },
        stickyHeader = { mcpNameAndDescriptionFields(form) },
        actions = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("dialog.cancel"))
            }
            Spacer(Modifier.width(Spacing.small))
            testConnectionButton(connection) {
                connection.start(scope, McpDialogAction.TEST, dialogState, form, existingServerId) {}
            }
            Spacer(Modifier.width(Spacing.small))
            saveButton(connection) {
                connection.start(scope, McpDialogAction.SAVE, dialogState, form, existingServerId) { serverId ->
                    // Connection successful, save permanently with protected secrets
                    gateway.save(form.buildServerDefinition(serverId))
                    onSave(serverId, form.instanceName, emptyMap())
                }
            }
        },
    ) {
        mcpTransportSection(form)

        HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.medium))

        connectionStatusSection(connection)

        // Show error message if any
        dialogState.errorMessage?.let { error ->
            inlineErrorMessage(errorMessage = error)
        }
    }
}

@Composable
private fun mcpDialogTitle(isEditing: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Text(
            text = stringResource(
                if (isEditing) "mcp.instance.edit.dialog.title" else "mcp.instance.add.dialog.title",
            ),
        )
        Text(
            text = stringResource(
                if (isEditing) "mcp.instance.edit.dialog.description" else "mcp.instance.add.dialog.description",
            ),
            style = AppTextStyles.bodySecondary,
        )
    }
}

@Composable
private fun mcpNameAndDescriptionFields(form: McpInstanceFormState) {
    OutlinedTextField(
        value = form.instanceName,
        onValueChange = { form.instanceName = it },
        label = { Text(stringResource("mcp.instance.name")) },
        placeholder = { Text(stringResource("mcp.instance.name.placeholder")) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        colors = AppColors.outlinedTextFieldColors(),
    )

    OutlinedTextField(
        value = form.description,
        onValueChange = { form.description = it },
        label = { Text(stringResource("mcp.instance.field.description")) },
        placeholder = { Text(stringResource("mcp.instance.field.description.placeholder")) },
        modifier = Modifier.fillMaxWidth(),
        minLines = 2,
        maxLines = 3,
        colors = AppColors.outlinedTextFieldColors(),
    )
}

@Composable
private fun testConnectionButton(connection: McpConnectionState, onClick: () -> Unit) {
    secondaryButton(enabled = !connection.isTesting, onClick = onClick) {
        if (connection.activeAction == McpDialogAction.TEST) {
            AppComponents.loadingSpinner(modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Spacing.extraSmall))
            Text(stringResource("mcp.instance.testing"))
        } else {
            Text(stringResource("mcp.instance.test.connection"))
        }
    }
}

@Composable
private fun saveButton(connection: McpConnectionState, onClick: () -> Unit) {
    primaryButton(enabled = !connection.isTesting, onClick = onClick) {
        if (connection.activeAction == McpDialogAction.SAVE) {
            AppComponents.loadingSpinner(
                modifier = Modifier.size(16.dp),
                trackColor = AppColors.onPrimaryTrackColor(),
            )
            Spacer(Modifier.width(Spacing.extraSmall))
            Text(stringResource("mcp.instance.saving"))
        } else {
            Text(stringResource("action.save"))
        }
    }
}

/**
 * The server configuration: raw transport fields in manual mode, or in template mode the labeled
 * parameter fields with a toggle that swaps them for the raw fields.
 */
@Composable
private fun mcpTransportSection(form: McpInstanceFormState) {
    val template = form.activeTemplate
    if (template == null) {
        transportFields(form)
        return
    }

    advancedToggleRow(
        isAdvancedVisible = form.isAdvancedVisible,
        onToggle = { form.isAdvancedVisible = !form.isAdvancedVisible },
    )
    if (form.isAdvancedVisible) {
        transportFields(form)
    } else {
        templateParameterFields(
            template = template,
            paramValues = form.templateParamValues,
            onParamChange = form::setTemplateParam,
        )
    }
}

@Composable
private fun advancedToggleRow(isAdvancedVisible: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        Text(
            text = stringResource(
                if (isAdvancedVisible) "mcp.instance.template.advanced.hide" else "mcp.instance.template.advanced.show",
            ),
            style = AppTextStyles.fieldLabel,
        )
        Icon(
            imageVector = if (isAdvancedVisible) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = AppTextStyles.secondaryContent,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun transportFields(form: McpInstanceFormState) {
    advancedTransportFields(
        selectedTab = form.selectedTab,
        onTabChange = { form.selectedTab = it },
        command = form.command, onCommandChange = { form.command = it },
        args = form.args, onArgsChange = { form.args = it },
        workingDir = form.workingDir, onWorkingDirChange = { form.workingDir = it },
        envVars = form.envVars, onEnvVarsChange = { form.envVars = it },
        url = form.url, onUrlChange = { form.url = it },
        headers = form.headers, onHeadersChange = { form.headers = it },
        timeoutMs = form.timeoutMs, onTimeoutMsChange = { form.timeoutMs = it },
        protocolVersion = form.protocolVersion, onProtocolVersionChange = { form.protocolVersion = it },
    )
}

/** The connection status title, the last test result and the tools the server offered. */
@Composable
private fun connectionStatusSection(connection: McpConnectionState) {
    Text(
        text = stringResource("mcp.instance.connection.status"),
        style = AppTextStyles.sectionTitle,
    )

    Text(
        text = stringResource("mcp.instance.connection.info"),
        style = AppTextStyles.caption,
    )

    connection.isTestSuccessful?.let { success ->
        testResultRow(success)
    }

    // No nested scroll; the scaffold dialog scrollbar handles it
    if (connection.availableTools.isNotEmpty()) {
        availableToolsSection(connection.availableTools)
    }
}

@Composable
private fun testResultRow(success: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        modifier = Modifier.padding(vertical = Spacing.small),
    ) {
        Text(
            text = if (success) "✅" else "❌",
            style = AppTextStyles.body,
        )
        Text(
            text = stringResource(
                if (success) "mcp.instance.test.success" else "mcp.instance.test.failed",
            ),
            style = AppTextStyles.body,
            color = if (success) AppTextStyles.secondaryContent else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun availableToolsSection(tools: List<ToolSpecification>) {
    HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.medium))

    Text(
        text = stringResource("mcp.instance.tools.title"),
        style = AppTextStyles.sectionTitle,
    )

    Text(
        text = stringResource("mcp.instance.tools.count", tools.size.toString()),
        style = AppTextStyles.caption,
        modifier = Modifier.padding(vertical = Spacing.small),
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = AppColors.surfaceColor(AppColors.Elevation.RAISED),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            tools.forEach { toolSpec ->
                toolRow(toolSpec)
                if (toolSpec != tools.last()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
                }
            }
        }
    }
}

@Composable
private fun toolRow(toolSpec: ToolSpecification) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = toolSpec.name(),
                style = AppTextStyles.body,
            )
            toolSpec.description()?.let { desc ->
                Text(
                    text = desc,
                    style = AppTextStyles.caption,
                )
            }
        }
    }
}

/**
 * Labeled input fields for each parameter of a catalog [template].
 * SECRET parameters show a password visibility toggle.
 */
@Composable
private fun templateParameterFields(
    template: McpServerDefinition,
    paramValues: Map<String, String>,
    onParamChange: (key: String, value: String) -> Unit,
) {
    if (template.parameters.isEmpty()) {
        noCredentialsCard()
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(
            text = stringResource("mcp.instance.template.config.title"),
            style = AppTextStyles.sectionTitle,
        )
        Text(
            text = stringResource("mcp.instance.template.config.description"),
            style = AppTextStyles.caption,
        )

        template.parameters.forEach { param ->
            templateParameterField(
                param = param,
                value = paramValues[param.key].orEmpty(),
                onValueChange = { onParamChange(param.key, it) },
            )
        }
    }
}

@Composable
private fun noCredentialsCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Text(
            text = stringResource("mcp.instance.template.no.credentials"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(Spacing.medium),
        )
    }
}

@Composable
private fun templateParameterField(
    param: Parameter,
    value: String,
    onValueChange: (String) -> Unit,
) {
    val isSecret = param.type == ParameterType.SECRET
    val optionalSuffix = if (param.isRequired) "" else stringResource("mcp.instance.template.param.optional")
    val labelText = param.label + optionalSuffix
    val placeholder: (@Composable () -> Unit)? = param.placeholder?.let { { Text(it) } }
    val supportingText: (@Composable () -> Unit)? = param.description?.let { desc -> { Text(desc) } }

    if (isSecret) {
        var isSecretVisible by remember { mutableStateOf(false) }
        OutlinedSecureTextField(
            state = rememberSyncedTextFieldState(value, onValueChange),
            label = { Text(labelText) },
            placeholder = placeholder,
            supportingText = supportingText,
            modifier = Modifier.fillMaxWidth(),
            textObfuscationMode = if (isSecretVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            trailingIcon = { secretVisibilityToggle(isSecretVisible) { isSecretVisible = !isSecretVisible } },
            colors = AppColors.outlinedTextFieldColors(),
        )
    } else {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(labelText) },
            placeholder = placeholder,
            supportingText = supportingText,
            modifier = Modifier.fillMaxWidth(),
            singleLine = param.type != ParameterType.PATH,
            colors = AppColors.outlinedTextFieldColors(),
        )
    }
}

@Composable
private fun secretVisibilityToggle(isVisible: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            imageVector = if (isVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
            contentDescription = if (isVisible) "Hide" else "Show",
        )
    }
}

/**
 * The transport configuration fields (STDIO / HTTP tabs + all raw inputs).
 * Shared between manual mode and the Advanced section in template mode.
 *
 * [protocolVersion] is `null` when auto-detection is desired (the default).
 */
@Composable
private fun advancedTransportFields(
    selectedTab: Int,
    onTabChange: (Int) -> Unit,
    command: String,
    onCommandChange: (String) -> Unit,
    args: String,
    onArgsChange: (String) -> Unit,
    workingDir: String,
    onWorkingDirChange: (String) -> Unit,
    envVars: String,
    onEnvVarsChange: (String) -> Unit,
    url: String,
    onUrlChange: (String) -> Unit,
    headers: String,
    onHeadersChange: (String) -> Unit,
    timeoutMs: String,
    onTimeoutMsChange: (String) -> Unit,
    protocolVersion: String?,
    onProtocolVersionChange: (String?) -> Unit,
) {
    // Known protocol versions — null sentinel = auto-detect
    val versions: List<String?> = listOf(null, "2026-07-28", "2025-11-25", "2025-06-18", "2024-11-05")
    var isProtocolVersionExpanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(
            text = stringResource("mcp.instance.field.transport"),
            style = AppTextStyles.groupTitle,
        )
        SecondaryTabRow(
            selectedTabIndex = selectedTab,
            modifier = Modifier.fillMaxWidth(),
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { onTabChange(0) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                text = {
                    Text(
                        text = stringResource("mcp.instance.transport.stdio"),
                        color = if (selectedTab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { onTabChange(1) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                text = {
                    Text(
                        text = stringResource("mcp.instance.transport.http"),
                        color = if (selectedTab == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }

        AnimatedVisibility(visible = selectedTab == 0) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                OutlinedTextField(
                    value = command,
                    onValueChange = onCommandChange,
                    label = { Text(stringResource("mcp.instance.field.command")) },
                    placeholder = { Text(stringResource("mcp.instance.field.command.placeholder")) },
                    supportingText = { Text(stringResource("mcp.instance.field.command.hint")) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                )
                OutlinedTextField(
                    value = args,
                    onValueChange = onArgsChange,
                    label = { Text(stringResource("mcp.instance.field.args")) },
                    placeholder = { Text(stringResource("mcp.instance.field.args.placeholder")) },
                    supportingText = { Text(stringResource("mcp.instance.field.args.hint")) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                )
                OutlinedTextField(
                    value = workingDir,
                    onValueChange = onWorkingDirChange,
                    label = { Text(stringResource("mcp.instance.field.workingdir")) },
                    placeholder = { Text(System.getProperty("user.home")) },
                    supportingText = { Text(stringResource("mcp.instance.field.workingdir.hint")) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                )
                OutlinedTextField(
                    value = envVars, onValueChange = onEnvVarsChange,
                    label = { Text(stringResource("mcp.instance.env.label")) },
                    placeholder = { Text(stringResource("mcp.instance.env.placeholder")) },
                    supportingText = { Text(stringResource("mcp.instance.env.hint")) },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 5,
                    colors = AppColors.outlinedTextFieldColors(),
                )
            }
        }

        AnimatedVisibility(visible = selectedTab == 1) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = onUrlChange,
                    label = { Text(stringResource("mcp.instance.http.url.label")) },
                    placeholder = { Text(stringResource("mcp.instance.http.url.placeholder")) },
                    supportingText = { Text(stringResource("mcp.instance.http.url.hint")) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                )
                OutlinedTextField(
                    value = headers, onValueChange = onHeadersChange,
                    label = { Text(stringResource("mcp.instance.http.headers.label")) },
                    placeholder = { Text(stringResource("mcp.instance.http.headers.placeholder")) },
                    supportingText = { Text(stringResource("mcp.instance.http.headers.hint")) },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 5,
                    colors = AppColors.outlinedTextFieldColors(),
                )
                OutlinedTextField(
                    value = timeoutMs,
                    onValueChange = onTimeoutMsChange,
                    label = { Text(stringResource("mcp.instance.http.timeout.label")) },
                    placeholder = { Text("60000") },
                    supportingText = { Text(stringResource("mcp.instance.http.timeout.hint")) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                )
            }
        }

        HorizontalDivider()

        // ── Protocol version ──────────────────────────────────────────────
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = protocolVersion ?: stringResource("mcp.instance.protocol.version.auto"),
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource("mcp.instance.protocol.version.label")) },
                supportingText = { Text(stringResource("mcp.instance.protocol.version.hint")) },
                trailingIcon = {
                    Icon(
                        imageVector = if (isProtocolVersionExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                colors = AppColors.outlinedTextFieldColors(),
            )
            // Transparent click interceptor — captures the click before the read-only TextField does
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable { isProtocolVersionExpanded = true }
                    .pointerHoverIcon(PointerIcon.Hand),
            )
            AppComponents.dropdownMenu(
                expanded = isProtocolVersionExpanded,
                onDismissRequest = { isProtocolVersionExpanded = false },
            ) {
                versions.forEachIndexed { index, v ->
                    AppComponents.themedDropdownMenuItem(
                        text = {
                            Text(
                                text = v ?: stringResource("mcp.instance.protocol.version.auto"),
                            )
                        },
                        onClick = {
                            onProtocolVersionChange(v)
                            isProtocolVersionExpanded = false
                        },
                        isSelected = v == protocolVersion,
                        showDivider = index < versions.lastIndex,
                    )
                }
            }
        }
    }
}
