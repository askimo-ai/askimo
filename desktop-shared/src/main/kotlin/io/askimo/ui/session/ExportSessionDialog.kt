/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.export.ExportFormat
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.util.FileDialogUtils
import java.io.File

/**
 * Combined export session dialog that allows users to select export format and file location.
 *
 * @param sessionTitle The title of the session being exported
 * @param selectedFormat Currently selected export format
 * @param defaultFilename Default filename with extension
 * @param onFormatChange Callback when format is changed
 * @param onDismiss Callback when dialog is dismissed
 * @param onExport Callback when export is confirmed with the selected file path
 */
@Composable
fun exportSessionDialog(
    sessionTitle: String,
    selectedFormat: ExportFormat,
    defaultFilename: String,
    onFormatChange: (ExportFormat) -> Unit,
    onDismiss: () -> Unit,
    onExport: (String) -> Unit,
) {
    var filePath by remember { mutableStateOf("") }
    var showFileBrowser by remember { mutableStateOf(false) }

    val fileChooserTitle = stringResource("session.export.file.chooser.title")

    // Update file path when format changes
    LaunchedEffect(defaultFilename) {
        if (filePath.isEmpty() || filePath.substringAfterLast('/').substringBeforeLast('.') ==
            defaultFilename.substringBeforeLast('.')
        ) {
            val homeDir = System.getProperty("user.home")
            filePath = "$homeDir/$defaultFilename"
        } else {
            val directory = filePath.substringBeforeLast('/')
            val baseFilename = filePath.substringAfterLast('/').substringBeforeLast('.')
            filePath = "$directory/$baseFilename.${selectedFormat.extension}"
        }
    }

    // Native file chooser via FileKit
    if (showFileBrowser) {
        LaunchedEffect(Unit) {
            val baseName = File(filePath).nameWithoutExtension
            val target = FileDialogUtils.pickSavePath(
                suggestedName = baseName,
                extension = selectedFormat.extension,
                title = fileChooserTitle,
            )
            if (target != null) {
                filePath = target.absolutePath
            }
            showFileBrowser = false
        }
    }

    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        width = 700.dp,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Text(
                    text = stringResource("session.export.title"),
                    style = AppTextStyles.pageTitle,
                )
                Text(
                    text = sessionTitle,
                    style = AppTextStyles.bodySecondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        actions = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("action.cancel"))
            }
            Spacer(modifier = Modifier.width(Spacing.small))
            primaryButton(
                onClick = { if (filePath.isNotBlank()) onExport(filePath) },
                enabled = filePath.isNotBlank(),
            ) {
                Text(stringResource("session.export.button.export"))
            }
        },
    ) {
        // Description
        Text(
            text = stringResource("session.export.description"),
            style = AppTextStyles.bodySecondary,
        )

        AppComponents.settingsDropdownField(
            label = stringResource("session.export.select.format"),
            hint = selectedFormat.getDescription(),
            value = selectedFormat,
            options = ExportFormat.sessionFormats,
            onValueChange = onFormatChange,
            displayName = { "${it.getDisplayName()} (.${it.extension})" },
            labelStyle = AppTextStyles.sectionTitle,
        )

        // File path section
        Text(
            text = stringResource("session.export.location"),
            style = AppTextStyles.sectionTitle,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = filePath,
                onValueChange = { filePath = it },
                label = { Text(stringResource("session.export.file.path")) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                colors = AppColors.outlinedTextFieldColors(),
            )
            IconButton(
                onClick = { showFileBrowser = true },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = stringResource("session.export.browse"),
                    tint = AppTextStyles.primaryContent,
                )
            }
        }
    }
}
