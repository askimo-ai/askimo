/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
            TextButton(
                onClick = onConfirm,
                enabled = !isExternalChange,
                modifier = Modifier.pointerHoverIcon(if (isExternalChange) PointerIcon.Default else PointerIcon.Hand),
            ) {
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
                TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Text(stringResource("action.cancel"))
                }
            }
        },
    )
}
