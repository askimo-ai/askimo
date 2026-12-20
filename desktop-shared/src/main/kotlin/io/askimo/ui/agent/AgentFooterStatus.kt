/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import io.askimo.core.agent.AgentReadiness
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.shell.provideFooterContent
import java.io.File

internal data class AgentFooterRunStatus(
    val agentName: String?,
    val readiness: AgentReadiness?,
    val isRunning: Boolean,
    val elapsedSeconds: Int,
)

internal data class AgentEditorCursor(
    val path: String,
    val line: Int,
    val column: Int,
    val selection: AgentEditorSelection? = null,
)

@Composable
internal fun agentFooterContent(
    activePath: String?,
    cursor: AgentEditorCursor?,
    runStatus: AgentFooterRunStatus?,
) {
    provideFooterContent(
        start = { agentEditorFooterStatus(activePath, cursor) },
        center = { agentRunFooterStatus(runStatus) },
    )
}

@Composable
private fun agentEditorFooterStatus(
    activePath: String?,
    cursor: AgentEditorCursor?,
) {
    if (activePath == null) return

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

@Composable
private fun agentRunFooterStatus(runStatus: AgentFooterRunStatus?) {
    if (runStatus == null) return

    Row(
        modifier = Modifier.widthIn(max = 320.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .background(agentReadinessDotColor(runStatus.readiness), CircleShape)
                .size(6.dp),
        )
        Spacer(modifier = Modifier.width(Spacing.micro))
        Text(
            text = runStatus.agentName ?: stringResource("agents.view.no.agent"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = when {
                runStatus.isRunning -> stringResource("agents.footer.running", elapsedTime(runStatus.elapsedSeconds))

                runStatus.readiness == null -> stringResource("agents.footer.checking")

                runStatus.readiness == AgentReadiness.NOT_INSTALLED || runStatus.agentName == null ->
                    stringResource("agents.view.agent.not.installed")

                runStatus.readiness == AgentReadiness.NEEDS_SETUP -> stringResource("agents.footer.needs.setup")

                else -> stringResource("agents.footer.ready")
            },
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun elapsedTime(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
