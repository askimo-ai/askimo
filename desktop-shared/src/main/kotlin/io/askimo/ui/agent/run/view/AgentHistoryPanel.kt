/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentRunRecord
import io.askimo.core.util.TimeUtil
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.clickableRounded
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip

/** Number of most-recent history records shown before the "Show all" button appears. */
private const val COLLAPSED_HISTORY_LIMIT = 5

/** Display pattern for run timestamps, e.g. "Oct 5, 14:30:12" — rendered in the user's local timezone. */
private const val RUN_TIME_PATTERN = "MMM d, HH:mm:ss"

@Composable
private fun skillRunHistoryPanelRow(
    record: AgentRunRecord,
    agentName: String?,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val isError = record.error != null
    val timeLabel = TimeUtil.format(record.createdAt, RUN_TIME_PATTERN)
    val tooltipText = remember(record, agentName) {
        buildString {
            append(timeLabel)
            if (agentName != null) {
                append(" · ")
                append(agentName)
            }
            if (record.userInput.isNotBlank()) {
                append("\n")
                append(record.userInput)
            }
            if (isError) {
                append("\n⚠ ")
                append(record.error)
            }
        }
    }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    themedTooltip(text = tooltipText, placement = TooltipPlacement.AUTO) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerHoverIcon(PointerIcon.Hand)
                .hoverable(interactionSource)
                .background(
                    color = if (isHovered) {
                        AppColors.surfaceColor(AppColors.Elevation.RAISED)
                    } else {
                        AppColors.surfaceColor(AppColors.Elevation.RECESSED)
                    },
                    shape = RoundedCornerShape(8.dp),
                )
                .clickableRounded(shape = RoundedCornerShape(8.dp), onClick = onClick)
                .padding(start = Spacing.medium, end = Spacing.extraSmall, top = Spacing.small, bottom = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                if (isError) Icons.Default.Close else Icons.Default.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                ) {
                    if (record.isPinned) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = stringResource("agents.view.history.pinned"),
                            modifier = Modifier.size(12.dp),
                            tint = AppColors.tertiaryIconColor(),
                        )
                    }
                    Text(
                        timeLabel,
                        style = AppTextStyles.caption,
                    )
                    // Which agent ran this turn (e.g. Claude Code, GitHub Copilot CLI) — surfaced so a
                    // workspace's history stays legible once multiple agents have been used
                    // across its runs, not just the timestamp/title.
                    if (agentName != null) {
                        Text(
                            "·",
                            style = AppTextStyles.caption,
                            color = AppColors.tertiaryIconColor(),
                        )
                        Text(
                            agentName,
                            style = AppTextStyles.caption,
                            color = AppColors.tertiaryIconColor(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (record.title.isNotBlank()) {
                    Text(
                        record.title,
                        style = AppTextStyles.bodyCompact,
                        color = AppColors.secondaryIconColor(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (isHovered) {
                historyRowActions(pinned = record.isPinned, onTogglePin = onTogglePin, onDelete = onDelete)
            }
        }
    }
}

/** Hover-only pin/unpin and delete buttons at the right edge of a history row. */
@Composable
private fun historyRowActions(pinned: Boolean, onTogglePin: () -> Unit, onDelete: () -> Unit) {
    val pinLabel = stringResource(if (pinned) "agents.view.history.unpin" else "agents.view.history.pin")
    themedTooltip(text = pinLabel) {
        IconButton(
            onClick = onTogglePin,
            modifier = Modifier
                .size(28.dp)
                .pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                if (pinned) Icons.Outlined.PushPin else Icons.Default.PushPin,
                contentDescription = pinLabel,
                tint = AppColors.secondaryIconColor(),
                modifier = Modifier.size(14.dp),
            )
        }
    }
    IconButton(
        onClick = onDelete,
        modifier = Modifier
            .size(28.dp)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            Icons.Default.Delete,
            contentDescription = "Delete record",
            tint = AppColors.destructiveIconColor(),
            modifier = Modifier.size(14.dp),
        )
    }
}

/** Sessions whose title or first prompt contains [query], ignoring case; all of them when [query] is blank. */
internal fun filterRunHistory(runHistory: List<AgentRunRecord>, query: String): List<AgentRunRecord> {
    val needle = query.trim()
    if (needle.isEmpty()) return runHistory
    return runHistory.filter { it.title.contains(needle, ignoreCase = true) || it.userInput.contains(needle, ignoreCase = true) }
}

/** "Sessions" title with search and refresh actions; the search field shows below it while open. */
@Composable
internal fun agentRunSessionsHeader(
    isSearchVisible: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource("agents.view.sessions.title"),
                style = AppTextStyles.fieldLabel,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            sessionsHeaderIcon(Icons.Default.Search, stringResource("agents.view.sessions.search"), onToggleSearch)
            sessionsHeaderIcon(Icons.Default.Refresh, stringResource("action.refresh"), onRefresh)
        }
        if (isSearchVisible) {
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource("agents.view.sessions.search.placeholder"), style = AppTextStyles.body) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource("agents.view.search.clear"),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                },
                singleLine = true,
                textStyle = AppTextStyles.body,
                colors = AppColors.outlinedTextFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                            onToggleSearch()
                            true
                        } else {
                            false
                        }
                    },
            )
        }
    }
}

@Composable
private fun sessionsHeaderIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    themedTooltip(text = label) {
        IconButton(onClick = onClick, modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp), tint = AppColors.secondaryIconColor())
        }
    }
}

/**
 * Rows for a workspace's run history — used to enter, pin or delete a past conversation.
 * Pinned conversations come first (see `AgentsViewModel.refreshHistory`).
 * Rendered directly inside an already-scrollable parent, such as the agentic-run "home"
 * screen (`agenticRunArea`'s empty-conversation state), so past runs are visible
 * immediately instead of hidden behind a side-panel History tab.
 *
 * Only the [COLLAPSED_HISTORY_LIMIT] top records (pinned first, then most recent) are shown initially — a
 * "Show all" button reveals the rest, so a long-lived workspace's home screen doesn't
 * turn into an endless list by default.
 */
@Composable
internal fun agentRunHistoryList(
    runHistory: List<AgentRunRecord>,
    agentNameById: (String?) -> String? = { null },
    onSelectRecord: (AgentRunRecord) -> Unit = {},
    onDeleteRecord: (AgentRunRecord) -> Unit = {},
    onTogglePinRecord: (AgentRunRecord) -> Unit = {},
) {
    if (runHistory.isEmpty()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.extraLarge),
        ) {
            Icon(Icons.Default.History, null, modifier = Modifier.size(36.dp), tint = AppColors.surfaceColor(AppColors.Elevation.RECESSED))
            Text(stringResource("agents.view.history.empty"), style = AppTextStyles.caption, color = AppColors.tertiaryIconColor())
        }
    } else {
        var isShowingAll by remember { mutableStateOf(false) }
        val visibleHistory = if (isShowingAll) runHistory else runHistory.take(COLLAPSED_HISTORY_LIMIT)

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            visibleHistory.forEach { record ->
                skillRunHistoryPanelRow(
                    record = record,
                    agentName = agentNameById(record.agentId),
                    onClick = { onSelectRecord(record) },
                    onDelete = { onDeleteRecord(record) },
                    onTogglePin = { onTogglePinRecord(record) },
                )
            }
            if (!isShowingAll && runHistory.size > COLLAPSED_HISTORY_LIMIT) {
                TextButton(
                    onClick = { isShowingAll = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text(
                        stringResource("agents.view.history.show.more", runHistory.size),
                        style = AppTextStyles.caption,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
