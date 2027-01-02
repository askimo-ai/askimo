/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.askimo.core.event.EventSeverity
import io.askimo.ui.agent.run.model.AgentChangeStatus
import io.askimo.ui.agent.run.model.AgentInlineDiff
import io.askimo.ui.agent.run.state.AgentChangeReview
import io.askimo.ui.agent.run.view.agentChangeCounts
import io.askimo.ui.agent.run.view.changeIconButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.launch
import java.io.File

internal const val AGENT_PENDING_CHANGE_BAR_TAG = "agent-pending-change-bar"

/**
 * Shown above an open file that an agent changed and the user hasn't accepted or denied yet. With the agent's [diff],
 * it shows the lines added and removed and moves between the changes with [onRevealLine] (1-based line).
 */
@Composable
internal fun agentPendingChangeBar(
    review: AgentChangeReview,
    file: File,
    onShowDiff: (String) -> Unit,
    diff: AgentInlineDiff? = null,
    onRevealLine: (Int) -> Unit = {},
) {
    val state by review.state.collectAsState()
    val scope = rememberCoroutineScope()
    val path = remember(file) { review.pathOf(file) }
    val entry = path?.let(state::entry) ?: return
    val isBusy = entry.path in state.busyPaths
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surfaceColor(AppColors.Elevation.EMPHASIS))
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall)
            .testTag(AGENT_PENDING_CHANGE_BAR_TAG),
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val isPending = entry.status == AgentChangeStatus.PENDING
        Text(
            text = stringResource(if (isPending) "agents.changes.editor.bar" else "agents.changes.editor.bar.autopilot"),
            style = AppTextStyles.caption,
            modifier = Modifier.weight(1f),
        )
        (diff as? AgentInlineDiff.Ready)?.takeIf { it.hunks.isNotEmpty() }?.let { ready ->
            changeNavigation(ready, entry.path, onRevealLine)
        }
        changeIconButton(
            icon = Icons.Default.Difference,
            label = stringResource("agents.changes.diff"),
            tint = AppColors.secondaryIconColor(),
            onClick = { onShowDiff(entry.path) },
        )
        if (isPending) {
            changeIconButton(
                icon = Icons.Default.Check,
                label = stringResource("agents.changes.accept"),
                tint = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS),
                enabled = !state.isDenying(entry.path),
                onClick = { scope.launch { review.accept(entry.path) } },
            )
        }
        val denyLabel = stringResource(if (isPending) "agents.changes.deny" else "agents.changes.undo")
        changeIconButton(
            icon = if (isPending) Icons.Default.Close else Icons.AutoMirrored.Filled.Undo,
            label = denyLabel,
            tint = AppColors.eventSeverityAccentColor(EventSeverity.ERROR),
            enabled = state.canDeny && !isBusy,
            tooltip = if (state.canDeny) denyLabel else stringResource("agents.changes.denyWhileRunning"),
            onClick = { scope.launch { review.deny(entry.path) } },
        )
    }
}

/** `+N -M`, "Change i of n" once moved, and Previous/Next change, which wrap around. */
@Composable
private fun changeNavigation(diff: AgentInlineDiff.Ready, path: String, onRevealLine: (Int) -> Unit) {
    var index by remember(path) { mutableIntStateOf(-1) }
    val count = diff.hunks.size
    val shown = index.takeIf { it in 0 until count }
    agentChangeCounts(diff.added, diff.removed)
    shown?.let { Text(stringResource("agents.changes.editor.position", it + 1, count), style = AppTextStyles.caption) }
    fun go(step: Int) {
        index = ((shown ?: if (step > 0) -1 else 0) + step).mod(count)
        onRevealLine(diff.hunks[index].change.startLine + 1)
    }
    changeIconButton(
        icon = Icons.Default.KeyboardArrowUp,
        label = stringResource("agents.changes.editor.previous"),
        tint = AppColors.secondaryIconColor(),
        onClick = { go(-1) },
    )
    changeIconButton(
        icon = Icons.Default.KeyboardArrowDown,
        label = stringResource("agents.changes.editor.next"),
        tint = AppColors.secondaryIconColor(),
        onClick = { go(1) },
    )
}
