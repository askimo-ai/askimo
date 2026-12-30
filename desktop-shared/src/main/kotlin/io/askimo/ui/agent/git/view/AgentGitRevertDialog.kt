/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents

@Composable
internal fun agentGitRevertConfirmationDialog(
    filePath: String,
    isExternalChange: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (isExternalChange) {
                        "agents.editor.gitDiff.externalChangedTitle"
                    } else {
                        "agents.editor.gitDiff.confirmTitle"
                    },
                ),
            )
        },
        text = {
            Text(
                text = stringResource(
                    if (isExternalChange) {
                        "agents.editor.gitDiff.externalChanged"
                    } else {
                        "agents.editor.gitDiff.confirmMessage"
                    },
                    filePath,
                ),
            )
        },
        confirmButton = {
            dangerButton(onClick = onConfirm, enabled = !isExternalChange) {
                Text(
                    stringResource(
                        if (isExternalChange) "action.close" else "agents.editor.gitDiff.confirmAction",
                    ),
                )
            }
        },
        dismissButton = if (isExternalChange) {
            null
        } else {
            {
                secondaryButton(onClick = onDismiss) {
                    Text(stringResource("action.cancel"))
                }
            }
        },
    )
}
