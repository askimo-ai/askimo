/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.i18n.stringResource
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
                agentEditorFooterStatus(activePath, cursor)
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

internal fun formatAgentElapsedTime(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

@Composable
private fun agentEditorFooterStatus(
    activePath: String,
    cursor: AgentEditorCursor?,
) {
    val session = remember(activePath) { AgentWorkspaceDocumentSessions.get(activePath) }
    val document by session.state.collectAsState()
    val activeCursor = cursor?.takeIf { it.path == activePath }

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
}
