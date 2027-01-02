/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.askimo.core.event.EventSeverity
import io.askimo.core.vcs.diff.LineHunk
import io.askimo.ui.agent.run.view.agentChangeCounts
import io.askimo.ui.agent.run.view.changeIconButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.appPopupTheme

internal const val AGENT_HUNK_POPUP_TAG = "agent-hunk-popup"
private val POPUP_MIN_WIDTH = 240.dp
private val POPUP_MAX_WIDTH = 560.dp
private val REMOVED_LINES_MAX_HEIGHT = 240.dp

/**
 * One part of an agent's change, opened from its gutter marker: the lines it removed, and Undo this change (put them
 * back in the editor) or Keep this change (stop showing it).
 */
@Composable
internal fun agentHunkPopup(
    hunk: LineHunk,
    actions: AgentHunkActions,
    offset: IntOffset,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        appPopupTheme {
            Surface(
                color = AppColors.popupContainerColor(),
                shape = MaterialTheme.shapes.small,
                border = AppColors.popupBorderStroke(),
                shadowElevation = 4.dp,
                modifier = Modifier.testTag(AGENT_HUNK_POPUP_TAG),
            ) {
                Column(
                    modifier = Modifier.widthIn(min = POPUP_MIN_WIDTH, max = POPUP_MAX_WIDTH).padding(Spacing.small),
                    verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                ) {
                    hunkPopupHeader(hunk, actions, onUndo = {
                        onUndo()
                        onDismiss()
                    }, onKeep = {
                        actions.onKeep(hunk)
                        onDismiss()
                    })
                    if (hunk.removedLines.isNotEmpty()) removedLines(hunk.removedLines)
                }
            }
        }
    }
}

@Composable
private fun hunkPopupHeader(hunk: LineHunk, actions: AgentHunkActions, onUndo: () -> Unit, onKeep: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Text(
            text = stringResource(if (hunk.removedLines.isEmpty()) "agents.changes.hunk.onlyAdded" else "agents.changes.hunk.before"),
            style = AppTextStyles.caption,
            modifier = Modifier.weight(1f),
        )
        agentChangeCounts(hunk.addedCount, hunk.removedLines.size)
        val undoLabel = stringResource("agents.changes.hunk.undo")
        changeIconButton(
            icon = Icons.AutoMirrored.Filled.Undo,
            label = undoLabel,
            tint = AppColors.eventSeverityAccentColor(EventSeverity.ERROR),
            enabled = actions.canUndo,
            tooltip = if (actions.canUndo) undoLabel else stringResource("agents.changes.hunk.undoWhileRunning"),
            onClick = onUndo,
        )
        changeIconButton(
            icon = Icons.Default.Check,
            label = stringResource("agents.changes.hunk.keep"),
            tint = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS),
            onClick = onKeep,
        )
    }
}

@Composable
private fun removedLines(lines: List<String>) {
    Text(
        text = lines.joinToString("\n"),
        style = AppTextStyles.codeStyle(AppTextStyles.caption),
        softWrap = false,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = REMOVED_LINES_MAX_HEIGHT)
            .background(AppColors.diffRemovedColor(), MaterialTheme.shapes.extraSmall)
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
    )
}
