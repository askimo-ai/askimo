/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.linkButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.components.successIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.alertDialog
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.clickableCard
import io.askimo.ui.session.SessionsViewModel
import io.askimo.ui.session.exportSessionDialog
import io.askimo.ui.session.renameSessionDialog

/**
 * A destructive action confirmed in one dialog and acknowledged in a second one.
 * [onConfirmed] runs between hiding the confirmation and showing the acknowledgement.
 */
@Composable
private fun confirmThenAcknowledgeDialogs(
    keyPrefix: String,
    isConfirmVisible: Boolean,
    isDoneVisible: Boolean,
    onConfirmVisibleChange: (Boolean) -> Unit,
    onDoneVisibleChange: (Boolean) -> Unit,
    onConfirmed: () -> Unit,
) {
    if (isConfirmVisible) {
        alertDialog(
            onDismissRequest = { onConfirmVisibleChange(false) },
            title = { Text(stringResource("$keyPrefix.title")) },
            text = { Text(stringResource("$keyPrefix.message")) },
            confirmButton = {
                dangerButton(
                    onClick = {
                        onConfirmVisibleChange(false)
                        onConfirmed()
                        onDoneVisibleChange(true)
                    },
                ) {
                    Text(stringResource("action.yes"))
                }
            },
            dismissButton = {
                secondaryButton(
                    onClick = { onConfirmVisibleChange(false) },
                ) {
                    Text(stringResource("action.cancel"))
                }
            },
        )
    }

    if (isDoneVisible) {
        alertDialog(
            onDismissRequest = { onDoneVisibleChange(false) },
            title = { Text(stringResource("$keyPrefix.success.title")) },
            text = { Text(stringResource("$keyPrefix.success.message")) },
            confirmButton = {
                primaryButton(
                    onClick = { onDoneVisibleChange(false) },
                ) {
                    Text(stringResource("action.ok"))
                }
            },
        )
    }
}

/** Invalidate-caches confirmation followed by the "caches deleted" acknowledgement. */
@Composable
internal fun invalidateCacheDialogs(
    isConfirmVisible: Boolean,
    isDoneVisible: Boolean,
    onConfirmVisibleChange: (Boolean) -> Unit,
    onDoneVisibleChange: (Boolean) -> Unit,
    onInvalidate: () -> Unit,
) = confirmThenAcknowledgeDialogs(
    keyPrefix = "menu.invalidate.caches",
    isConfirmVisible = isConfirmVisible,
    isDoneVisible = isDoneVisible,
    onConfirmVisibleChange = onConfirmVisibleChange,
    onDoneVisibleChange = onDoneVisibleChange,
    onConfirmed = onInvalidate,
)

/** Clear-preferences confirmation followed by the "preferences cleared" acknowledgement. */
@Composable
internal fun clearPreferencesDialogs(
    isConfirmVisible: Boolean,
    isDoneVisible: Boolean,
    onConfirmVisibleChange: (Boolean) -> Unit,
    onDoneVisibleChange: (Boolean) -> Unit,
    onClear: () -> Unit,
) = confirmThenAcknowledgeDialogs(
    keyPrefix = "menu.clear.preferences",
    isConfirmVisible = isConfirmVisible,
    isDoneVisible = isDoneVisible,
    onConfirmVisibleChange = onConfirmVisibleChange,
    onDoneVisibleChange = onDoneVisibleChange,
    onConfirmed = onClear,
)

@Composable
internal fun importBackupConfirmDialog(isVisible: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit) {
    if (!isVisible) return
    alertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource("backup.import.confirm.title")) },
        text = { Text(stringResource("backup.import.confirm.message")) },
        confirmButton = {
            primaryButton(onClick = onConfirm) {
                Text(stringResource("action.yes"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onCancel) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

/** Shown when no AI provider is configured: pick a cloud provider, set up local AI, or skip. */
@Composable
internal fun providerSetupDialog(
    isVisible: Boolean,
    localAiFailureMessage: String?,
    onDismiss: () -> Unit,
    onUseCloudProvider: () -> Unit,
    onUseLocalAi: () -> Unit,
) {
    if (!isVisible) return
    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        width = 520.dp,
        title = {
            Text(
                text = stringResource("provider.setup.required.title"),
            )
        },
    ) {
        Text(
            text = stringResource("provider.setup.required.message"),
            style = AppTextStyles.body,
        )
        localAiFailureMessage?.let { message ->
            Text(
                text = message,
                style = AppTextStyles.caption,
                color = AppColors.warningColor(),
            )
        }

        Spacer(Modifier.height(Spacing.large))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            providerSetupOptionCard(
                icon = Icons.Default.Cloud,
                title = stringResource("provider.setup.required.button"),
                subtitle = stringResource("provider.setup.required.button.subtitle"),
                onClick = onUseCloudProvider,
                modifier = Modifier.weight(1f),
            )
            providerSetupOptionCard(
                icon = Icons.Default.Computer,
                title = stringResource("provider.setup.required.use_local_ai"),
                subtitle = stringResource("provider.setup.required.use_local_ai.subtitle"),
                onClick = onUseLocalAi,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(Spacing.large))

        // De-emphasized "do nothing for now" escape hatch, set apart from
        // the two real setup paths above.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            linkButton(onClick = onDismiss) {
                Text(stringResource("provider.setup.required.skip"))
            }
        }
    }
}

@Composable
private fun providerSetupOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickableCard(cornerRadius = 12.dp, onClick = onClick),
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = title,
                style = AppTextStyles.sectionTitle,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                style = AppTextStyles.caption,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** One-time Windows hint suggesting software rendering on high-refresh (VRR/G-Sync) displays. */
@Composable
internal fun vrrHintDialog(isVisible: Boolean, onDisableHardwareAcceleration: () -> Unit, onKeep: () -> Unit) {
    if (!isVisible) return
    alertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource("settings.hardware.acceleration.vrr.hint.title")) },
        text = { Text(stringResource("settings.hardware.acceleration.vrr.hint.message")) },
        confirmButton = {
            primaryButton(onClick = onDisableHardwareAcceleration) {
                Text(stringResource("settings.hardware.acceleration.vrr.hint.disable"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onKeep) {
                Text(stringResource("settings.hardware.acceleration.vrr.hint.keep"))
            }
        },
    )
}

/** Session export, export result, file-overwrite confirmation and rename dialogs, in that order. */
@Composable
internal fun sessionDialogs(sessionsViewModel: SessionsViewModel, onSessionRenamed: () -> Unit) {
    if (sessionsViewModel.isExportDialogVisible) {
        exportSessionDialog(
            sessionTitle = sessionsViewModel.exportSessionTitle,
            selectedFormat = sessionsViewModel.exportFormat,
            defaultFilename = sessionsViewModel.exportDefaultFilename,
            onFormatChange = { format ->
                sessionsViewModel.export.updateExportFormat(format)
            },
            onDismiss = { sessionsViewModel.export.dismissExportDialog() },
            onExport = { fullPath ->
                sessionsViewModel.export.executeExport(fullPath)
            },
        )
    }

    sessionsViewModel.successMessage?.let { message ->
        sessionExportSuccessDialog(message = message, onDismiss = { sessionsViewModel.export.dismissSuccessMessage() })
    }

    if (sessionsViewModel.isOverwriteConfirmationVisible) {
        fileOverwriteDialog(
            path = sessionsViewModel.pendingExportPath,
            onCancel = { sessionsViewModel.export.cancelOverwrite() },
            onConfirm = { sessionsViewModel.export.confirmOverwrite() },
        )
    }

    if (sessionsViewModel.isRenameDialogVisible) {
        renameSessionDialog(
            currentTitle = sessionsViewModel.renameCurrentTitle,
            onDismiss = { sessionsViewModel.rename.dismissRenameDialog() },
            onRename = { newTitle ->
                sessionsViewModel.rename.executeRename(newTitle)
                // Refresh the session title in ChatViewModel if currently viewing this session
                onSessionRenamed()
            },
        )
    }
}

@Composable
private fun sessionExportSuccessDialog(message: String, onDismiss: () -> Unit) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(450.dp),
        icon = { successIcon(size = 32.dp) },
        title = {
            Text(
                text = stringResource("session.export.success.title"),
            )
        },
        text = {
            Text(
                text = message,
                style = AppTextStyles.bodySecondary,
            )
        },
        confirmButton = {
            primaryButton(onClick = onDismiss) {
                Text(stringResource("action.ok"))
            }
        },
    )
}

@Composable
internal fun fileOverwriteDialog(path: String?, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AppComponents.alertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.width(450.dp),
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(32.dp),
            )
        },
        title = {
            Text(
                text = stringResource("file.overwrite.title"),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(
                    text = stringResource("file.overwrite.message"),
                    style = AppTextStyles.bodySecondary,
                )
                path?.let { pendingPath ->
                    Text(
                        text = pendingPath,
                        style = AppTextStyles.caption,
                    )
                }
            }
        },
        dismissButton = {
            secondaryButton(onClick = onCancel) {
                Text(stringResource("action.cancel"))
            }
        },
        confirmButton = {
            dangerButton(onClick = onConfirm) {
                Text(stringResource("file.overwrite.confirm"))
            }
        },
    )
}
