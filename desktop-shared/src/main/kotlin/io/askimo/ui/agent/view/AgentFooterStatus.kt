/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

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
import androidx.compose.runtime.Stable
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
import io.askimo.ui.agent.common.model.lineStartOffsets
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.agentEditorLineNumber
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.footer.provideFooterContent
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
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

/**
 * The footer's Go to Line dialog: whether it shows, the typed line and whether that line was rejected.
 */
@Stable
internal class AgentGoToLineState {
    var isVisible by mutableStateOf(false)
        private set
    var lineInput by mutableStateOf("")
        private set
    var hasInvalidInput by mutableStateOf(false)
        private set

    fun open(currentLine: Int) {
        lineInput = currentLine.toString()
        hasInvalidInput = false
        isVisible = true
    }

    fun updateInput(value: String) {
        lineInput = value
        hasInvalidInput = false
    }

    /** Goes to the typed line when it is within 1..[lineCount], otherwise keeps the dialog open and flags the input. */
    fun confirm(lineCount: Int, onGoToLine: (Int) -> Unit) {
        val requestedLine = agentEditorLineNumber(lineInput, lineCount)
        if (requestedLine != null) {
            onGoToLine(requestedLine)
            isVisible = false
        } else {
            hasInvalidInput = true
        }
    }

    fun dismiss() {
        isVisible = false
    }
}

/** The message key of the footer's save status, or null until the document has loaded. */
internal fun agentFooterSaveStatusKey(document: AgentWorkspaceDocumentState): String? = when {
    !document.isLoaded -> null
    document.isSaving -> "agents.footer.saving"
    document.hasExternalChanges -> "agents.footer.conflict"
    document.saveError != null -> "agents.footer.save.failed"
    document.isDirty -> "agents.editor.unsaved"
    else -> "agents.footer.saved"
}

/** Whether the footer's save status needs attention (unsaved, conflicting or failed) and shows in the error color. */
internal fun isAgentFooterSaveStatusAlert(document: AgentWorkspaceDocumentState): Boolean = document.isDirty || document.hasExternalChanges || document.saveError != null

@Composable
private fun agentEditorFooterStatus(
    activePath: String,
    cursor: AgentEditorCursor?,
    onGoToLine: (Int) -> Unit,
) {
    val session = remember(activePath) { AgentWorkspaceDocumentSessions.get(activePath) }
    val document by session.state.collectAsState()
    val activeCursor = cursor?.takeIf { it.path == activePath }
    val goToLine = remember(activePath) { AgentGoToLineState() }
    val lineInputFocusRequester = remember(activePath) { FocusRequester() }
    val lineCount = remember(document.text) { lineStartOffsets(document.text).size }
    LaunchedEffect(goToLine.isVisible) {
        if (goToLine.isVisible) lineInputFocusRequester.requestFocus()
    }

    Row(
        modifier = Modifier.widthIn(max = 360.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (activeCursor != null) agentFooterCursor(activeCursor, onClick = { goToLine.open(activeCursor.line) })
        agentFooterExtension(activePath)
        agentFooterSaveStatus(document)
    }

    if (goToLine.isVisible) agentGoToLineDialog(goToLine, lineCount, lineInputFocusRequester, onGoToLine)
}

@Composable
private fun agentFooterCursor(cursor: AgentEditorCursor, onClick: () -> Unit) {
    Text(
        text = stringResource("agents.footer.cursor", cursor.line, cursor.column),
        style = AppTextStyles.caption,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.Button, onClick = onClick),
    )
}

@Composable
private fun agentFooterExtension(activePath: String) {
    val extension = File(activePath).extension
    if (extension.isNotEmpty()) {
        Text(
            text = extension.uppercase(),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun agentFooterSaveStatus(document: AgentWorkspaceDocumentState) {
    val statusKey = agentFooterSaveStatusKey(document) ?: return
    val color = if (isAgentFooterSaveStatusAlert(document)) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = stringResource(statusKey),
        style = AppTextStyles.caption,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun agentGoToLineDialog(
    state: AgentGoToLineState,
    lineCount: Int,
    focusRequester: FocusRequester,
    onGoToLine: (Int) -> Unit,
) {
    AppComponents.alertDialog(
        onDismissRequest = state::dismiss,
        title = { Text(stringResource("agents.footer.goToLine.title")) },
        text = { agentGoToLineField(state, lineCount, focusRequester) },
        confirmButton = {
            primaryButton(onClick = { state.confirm(lineCount, onGoToLine) }) {
                Text(stringResource("agents.footer.goToLine.go"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = state::dismiss) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

@Composable
private fun agentGoToLineField(
    state: AgentGoToLineState,
    lineCount: Int,
    focusRequester: FocusRequester,
) {
    val supportingText: (@Composable () -> Unit)? = if (state.hasInvalidInput) {
        { Text(stringResource("agents.footer.goToLine.invalid", lineCount)) }
    } else {
        null
    }
    OutlinedTextField(
        value = state.lineInput,
        onValueChange = state::updateInput,
        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        label = { Text(stringResource("agents.footer.goToLine.label")) },
        singleLine = true,
        isError = state.hasInvalidInput,
        supportingText = supportingText,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = AppColors.outlinedTextFieldColors(),
    )
}
