/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

@Composable
fun editDirectiveDialog(
    initialName: String,
    initialContent: String,
    onDismiss: () -> Unit,
    onConfirm: (newName: String, newContent: String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var content by remember { mutableStateOf(initialContent) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var contentError by remember { mutableStateOf<String?>(null) }

    val nameRequiredError = stringResource("directive.edit.name.required")
    val contentRequiredError = stringResource("directive.edit.content.required")

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        width = 850.dp,
        title = {
            Text(
                text = stringResource("directive.edit.title"),
                style = AppTextStyles.pageTitle,
            )
        },
        actions = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("settings.cancel"))
            }
            Spacer(modifier = Modifier.width(Spacing.small))

            primaryButton(
                onClick = {
                    var hasError = false

                    if (name.isBlank()) {
                        nameError = nameRequiredError
                        hasError = true
                    }

                    if (content.isBlank()) {
                        contentError = contentRequiredError
                        hasError = true
                    }

                    if (!hasError) onConfirm(name.trim(), content.trim())
                },
            ) {
                Text(stringResource("directive.edit.save"))
            }
        },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                nameError = null
            },
            label = { Text(stringResource("directive.edit.name.label")) },
            placeholder = { Text(stringResource("directive.edit.name.placeholder")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = nameError != null,
            supportingText = nameError?.let { { Text(it) } },
            colors = AppColors.outlinedTextFieldColors(),
        )

        OutlinedTextField(
            value = content,
            onValueChange = {
                content = it
                contentError = null
            },
            label = { Text(stringResource("directive.edit.content.label")) },
            placeholder = { Text(stringResource("directive.edit.content.placeholder")) },
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp),
            maxLines = 8,
            isError = contentError != null,
            supportingText = contentError?.let { { Text(it) } },
            colors = AppColors.outlinedTextFieldColors(),
        )
    }
}
