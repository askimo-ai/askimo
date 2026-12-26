/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.shell.provideFooterContent
import java.io.File

@Composable
internal fun agentFooterContent(
    workspaceRoot: File,
    activePath: String?,
    cursor: AgentEditorCursor?,
    onOpenFile: (File) -> Unit,
    onRevealFile: () -> Unit,
    onGoToLine: (Int) -> Unit,
) {
    provideFooterContent(
        start = {
            if (activePath != null) {
                agentWorkspaceBreadcrumb(
                    workspaceRoot = workspaceRoot,
                    activePath = activePath,
                    onOpenFile = onOpenFile,
                    onRevealFile = onRevealFile,
                )
            }
        },
        end = {
            if (activePath != null) {
                agentEditorFooterStatus(activePath, cursor, onGoToLine)
            }
        },
    )
}

internal data class AgentEditorCursor(
    val path: String,
    val line: Int,
    val column: Int,
    val selection: AgentEditorSelection? = null,
)

internal fun agentEditorLineNumber(input: String, lineCount: Int): Int? = input.toIntOrNull()?.takeIf { it in 1..lineCount }

@Composable
private fun agentEditorFooterStatus(
    activePath: String,
    cursor: AgentEditorCursor?,
    onGoToLine: (Int) -> Unit,
) {
    val session = remember(activePath) { AgentWorkspaceDocumentSessions.get(activePath) }
    val document by session.state.collectAsState()
    val activeCursor = cursor?.takeIf { it.path == activePath }
    var isGoToLineDialogVisible by remember(activePath) { mutableStateOf(false) }
    var lineInput by remember(activePath) { mutableStateOf("") }
    var hasInvalidLineInput by remember(activePath) { mutableStateOf(false) }
    val lineInputFocusRequester = remember(activePath) { FocusRequester() }
    val lineCount = remember(document.text) { lineStartOffsets(document.text).size }
    LaunchedEffect(isGoToLineDialogVisible) {
        if (isGoToLineDialogVisible) lineInputFocusRequester.requestFocus()
    }

    Row(
        modifier = Modifier.widthIn(max = 360.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (activeCursor != null) {
            Text(
                text = stringResource("agents.footer.cursor", activeCursor.line, activeCursor.column),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button) {
                        lineInput = activeCursor.line.toString()
                        hasInvalidLineInput = false
                        isGoToLineDialogVisible = true
                    },
            )
        }

        File(activePath).extension.takeIf(String::isNotEmpty)?.let { extension ->
            Text(
                text = extension.uppercase(),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }

        val saveStatus = when {
            !document.isLoaded -> null
            document.isSaving -> stringResource("agents.footer.saving")
            document.hasExternalChanges -> stringResource("agents.footer.conflict")
            document.saveError != null -> stringResource("agents.footer.save.failed")
            document.isDirty -> stringResource("agents.editor.unsaved")
            else -> stringResource("agents.footer.saved")
        }
        saveStatus?.let { status ->
            Text(
                text = status,
                style = AppTextStyles.caption,
                color = if (document.isDirty || document.hasExternalChanges || document.saveError != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (isGoToLineDialogVisible) {
        AppComponents.alertDialog(
            onDismissRequest = { isGoToLineDialogVisible = false },
            title = { Text(stringResource("agents.footer.goToLine.title")) },
            text = {
                OutlinedTextField(
                    value = lineInput,
                    onValueChange = { newLineInput ->
                        lineInput = newLineInput
                        hasInvalidLineInput = false
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(lineInputFocusRequester),
                    label = { Text(stringResource("agents.footer.goToLine.label")) },
                    singleLine = true,
                    isError = hasInvalidLineInput,
                    supportingText = if (hasInvalidLineInput) {
                        { Text(stringResource("agents.footer.goToLine.invalid", lineCount)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = AppColors.outlinedTextFieldColors(),
                )
            },
            confirmButton = {
                primaryButton(onClick = {
                    val requestedLine = agentEditorLineNumber(lineInput, lineCount)
                    if (requestedLine != null) {
                        onGoToLine(requestedLine)
                        isGoToLineDialogVisible = false
                    } else {
                        hasInvalidLineInput = true
                    }
                }) {
                    Text(stringResource("agents.footer.goToLine.go"))
                }
            },
            dismissButton = {
                secondaryButton(onClick = { isGoToLineDialogVisible = false }) {
                    Text(stringResource("action.cancel"))
                }
            },
        )
    }
}
