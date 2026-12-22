/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

@Composable
internal fun agentGitDiffDialog(
    filePath: String,
    patch: String,
    canAddToAgent: Boolean,
    onAddToAgent: () -> Boolean,
    onRequestRevert: () -> Unit,
    onDismiss: () -> Unit,
) {
    var attachmentLimitReached by remember(filePath) { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        width = 900.dp,
        maxHeightFraction = 0.9f,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Text(
                    text = stringResource("agents.editor.gitDiff.title", filePath),
                    style = AppTextStyles.sectionTitle,
                )
                Text(
                    text = stringResource("agents.editor.gitDiff.subtitle"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        actions = {
            TextButton(
                onClick = {
                    attachmentLimitReached = false
                    onRequestRevert()
                },
            ) {
                Text(stringResource("agents.editor.gitDiff.revert"))
            }
            TextButton(
                onClick = {
                    attachmentLimitReached = !onAddToAgent()
                },
                enabled = canAddToAgent,
            ) {
                Text(stringResource("agents.editor.gitDiff.addToAgent"))
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource("action.close"))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 320.dp, max = 520.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                .verticalScroll(scrollState)
                .padding(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            patch.lineSequence().forEach { line ->
                val color = when {
                    line.startsWith("+") && !line.startsWith("+++") -> MaterialTheme.colorScheme.primary
                    line.startsWith("-") && !line.startsWith("---") -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = line,
                    style = AppTextStyles.codeStyle(AppTextStyles.caption),
                    color = color,
                )
            }
        }
        if (attachmentLimitReached || !canAddToAgent) {
            Text(
                text = stringResource("agents.editor.gitDiff.attachmentLimit"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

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
                TextButton(onClick = onDismiss) {
                    Text(stringResource("action.cancel"))
                }
            }
        },
    )
}
