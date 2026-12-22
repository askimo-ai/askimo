/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.components.warningIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/**
 * Confirmation dialog shown when the user requests a re-index while the project is actively
 * being indexed. Warns that the current indexing will be stopped.
 *
 * @param projectName The name of the project being re-indexed
 * @param onConfirm Callback when the user confirms stopping and re-indexing
 * @param onDismiss Callback when the user cancels
 */
@Composable
fun reIndexConfirmDialog(
    projectName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(450.dp),
        title = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                warningIcon(size = 32.dp)
                Text(
                    text = stringResource("panel.reindex.confirm.title"),
                    style = AppTextStyles.pageTitle,
                )
            }
        },
        text = {
            Text(
                text = stringResource("panel.reindex.confirm.message", projectName),
                style = AppTextStyles.bodySecondary,
            )
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) {
                Text(stringResource("panel.reindex.confirm.cancel"))
            }
        },
        confirmButton = {
            dangerButton(onClick = onConfirm) {
                Text(stringResource("panel.reindex.confirm.button"))
            }
        },
    )
}
