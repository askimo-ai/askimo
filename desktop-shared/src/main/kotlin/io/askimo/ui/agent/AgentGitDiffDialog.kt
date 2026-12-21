/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.askimo.ui.common.i18n.stringResource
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
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 480.dp, max = 1100.dp)
                .heightIn(min = 320.dp, max = 760.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(Spacing.large),
                verticalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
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
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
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
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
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
                }
            }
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
    AlertDialog(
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
