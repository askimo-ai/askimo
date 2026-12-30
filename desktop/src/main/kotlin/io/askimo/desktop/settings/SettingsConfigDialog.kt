/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import io.askimo.core.providers.SettingField
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.appMenuTheme
import kotlinx.coroutines.flow.drop

@Composable
fun settingsConfigDialog(
    viewModel: AIProviderViewModel,
    onDismiss: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource("settings.configure.title", viewModel.provider?.name.orEmpty()),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.large),
            ) {
                viewModel.settingsFields.forEach { field ->
                    when (field) {
                        is SettingField.TextField -> if (field.isPassword) {
                            key(field.name) {
                                settingsPasswordField(field) { viewModel.updateSettingsField(field.name, it) }
                            }
                        } else {
                            OutlinedTextField(
                                value = field.value,
                                onValueChange = { viewModel.updateSettingsField(field.name, it) },
                                label = { Text(field.label) },
                                placeholder = { Text(field.description) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                colors = AppColors.outlinedTextFieldColors(),
                            )
                        }

                        is SettingField.EnumField -> {
                            var isExpanded by remember { mutableStateOf(false) }

                            ExposedDropdownMenuBox(
                                expanded = isExpanded,
                                onExpandedChange = { isExpanded = it },
                            ) {
                                OutlinedTextField(
                                    value = field.options.find { it.value == field.value }?.label ?: field.value,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text(field.label) },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isExpanded) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                                    colors = AppColors.outlinedTextFieldColors(),
                                )
                                ExposedDropdownMenu(
                                    expanded = isExpanded,
                                    onDismissRequest = { isExpanded = false },
                                ) {
                                    appMenuTheme {
                                        field.options.forEach { option ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            text = option.label,
                                                        )
                                                        Text(
                                                            text = option.description,
                                                            style = AppTextStyles.hint,
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    viewModel.updateSettingsField(field.name, option.value)
                                                    isExpanded = false
                                                },
                                                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        is SettingField.NumberField -> {
                            OutlinedTextField(
                                value = field.value.toString(),
                                onValueChange = { viewModel.updateSettingsField(field.name, it) },
                                label = { Text(field.label) },
                                placeholder = { Text(field.description) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                colors = AppColors.outlinedTextFieldColors(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            primaryButton(
                onClick = {
                    viewModel.closeSettingsDialog()
                },
            ) {
                Text(stringResource("action.done"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

/**
 * A password setting, fully masked. The state-based secure field replaces the deprecated `PasswordVisualTransformation`.
 * Its state starts from the saved value and then owns the text, so the view model's reply to each edit does not move
 * the cursor; every change after the first value goes to [onValueChange].
 */
@Composable
private fun settingsPasswordField(field: SettingField.TextField, onValueChange: (String) -> Unit) {
    val state = rememberTextFieldState(field.value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { currentOnValueChange(it) }
    }
    OutlinedSecureTextField(
        state = state,
        label = { Text(field.label) },
        placeholder = { Text(field.description) },
        modifier = Modifier.fillMaxWidth(),
        textObfuscationMode = TextObfuscationMode.Hidden,
        colors = AppColors.outlinedTextFieldColors(),
    )
}
