/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.core.providers.ProviderConfigField
import io.askimo.core.providers.ProviderRegistry
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

@Composable
internal fun instanceEditForm(state: ProviderModelPanelState, instanceId: String) {
    val instance = state.availableInstances.firstOrNull { it.id == instanceId } ?: return
    val providerDisplayName = ProviderRegistry.getProviderDisplayName(instance.providerType)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.medium),
        verticalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource("provider.edit.title", state.editDisplayName.ifBlank { providerDisplayName }),
                    style = AppTextStyles.itemTitle,
                )
                Text(
                    text = providerDisplayName,
                    style = AppTextStyles.hint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HorizontalDivider()

        // Scrollable fields
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            instanceDisplayNameField(state)
            state.editConfigFields.forEach { field ->
                providerConfigField(field, state)
            }
            state.editConnectionError?.let { connectionErrorCard(it) }
        }

        HorizontalDivider()
        instanceEditActions(
            isTesting = state.isTestingEdit,
            hasNameError = state.editDisplayNameError != null,
            onSave = { state.saveEdit(instanceId) },
            onCancel = { state.cancelEdit() },
        )
    }
}

@Composable
private fun instanceDisplayNameField(state: ProviderModelPanelState) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Text(
            text = stringResource("provider.instance.name.label"),
            style = AppTextStyles.fieldLabel,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.editDisplayName,
            onValueChange = { state.updateEditDisplayName(it) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = state.editDisplayNameError != null,
            placeholder = { Text(stringResource("provider.instance.name.placeholder"), style = AppTextStyles.caption) },
            supportingText = state.editDisplayNameError?.let { error ->
                { Text(text = error, color = MaterialTheme.colorScheme.error, style = AppTextStyles.errorText) }
            },
            textStyle = AppTextStyles.caption,
        )
    }
}

@Composable
private fun providerConfigField(field: ProviderConfigField, state: ProviderModelPanelState) {
    when (field) {
        is ProviderConfigField.InfoField -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Text(
                    text = field.message,
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Spacing.medium),
                )
            }
        }

        is ProviderConfigField.ApiKeyField -> {
            AppComponents.formField(
                label = field.label,
                description = field.description,
                required = field.isRequired,
            ) {
                AppComponents.appSecretTextField(
                    value = state.editFieldValues[field.name].orEmpty(),
                    onValueChange = { state.updateEditField(field.name, it) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            text = if (field.hasExistingValue) stringResource("provider.apikey.stored") else stringResource("provider.apikey.enter"),
                            style = AppTextStyles.body,
                        )
                    },
                )
            }
        }

        is ProviderConfigField.BaseUrlField -> {
            AppComponents.formField(
                label = field.label,
                description = field.description,
                required = field.isRequired,
            ) {
                OutlinedTextField(
                    value = state.editFieldValues[field.name].orEmpty(),
                    onValueChange = { state.updateEditField(field.name, it) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(stringResource("settings.placeholder.baseurl"), style = AppTextStyles.caption) },
                    textStyle = AppTextStyles.caption,
                    colors = AppColors.outlinedTextFieldColors(),
                )
            }
        }

        is ProviderConfigField.SelectField -> providerSelectField(
            field = field,
            currentValue = state.editFieldValues[field.name] ?: field.value,
            onSelect = { state.updateEditField(field.name, it) },
        )
    }
}

@Composable
private fun providerSelectField(
    field: ProviderConfigField.SelectField,
    currentValue: String,
    onSelect: (String) -> Unit,
) {
    val selectHint: (@Composable () -> Unit)? = field.options
        .find { it.value == currentValue }?.description
        ?.takeIf { it.isNotBlank() }
        ?.let { desc ->
            {
                Text(
                    text = desc,
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    AppComponents.formField(
        label = field.label,
        description = field.description,
        required = field.isRequired,
        hint = selectHint,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            field.options.forEach { option ->
                if (currentValue == option.value) {
                    primaryButton(onClick = {}) {
                        Text(option.label)
                    }
                } else {
                    secondaryButton(onClick = { onSelect(option.value) }) {
                        Text(option.label)
                    }
                }
            }
        }
    }
}

@Composable
private fun connectionErrorCard(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = message,
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun instanceEditActions(
    isTesting: Boolean,
    hasNameError: Boolean,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small, Alignment.End),
    ) {
        secondaryButton(onClick = onCancel, enabled = !isTesting) {
            Text(stringResource("settings.cancel"))
        }
        primaryButton(
            onClick = onSave,
            enabled = !isTesting && !hasNameError,
        ) {
            Text(stringResource("settings.save"))
        }
    }
}
