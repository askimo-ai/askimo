/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.view

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.changes.domain.AgentFileChangeKind
import io.askimo.core.agent.changes.domain.UntrackedArea
import io.askimo.core.agent.changes.domain.UntrackedReason
import io.askimo.core.event.EventSeverity
import io.askimo.ui.agent.run.model.AgentChangeEntry
import io.askimo.ui.agent.run.model.AgentChangeProblem
import io.askimo.ui.agent.run.model.AgentChangeReviewState
import io.askimo.ui.agent.run.model.AgentChangeStatus
import io.askimo.ui.agent.run.model.AgentInlineDiff
import io.askimo.ui.agent.run.state.AgentChangeReview
import io.askimo.ui.common.components.ButtonSize
import io.askimo.ui.common.components.compactTextButton
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.components.successButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.text.NumberFormat

internal const val AGENT_CHANGE_REVIEW_TAG = "agent-change-review"
internal const val AGENT_CHANGE_ROW_TAG_PREFIX = "agent-change-row:"
internal const val AGENT_CHANGE_TOGGLE_TAG = "agent-change-toggle"
private val ROWS_MAX_HEIGHT = 220.dp
private val ROW_ACTION_SIZE = 24.dp
private val ROW_ACTION_ICON_SIZE = 16.dp
private const val DISABLED_ICON_ALPHA = 0.38f

/**
 * The files agents changed in the workspace, with Accept and Deny (Undo for Autopilot) per file and for all.
 * Hidden when there is nothing to review or report.
 *
 * @param review The review of the workspace's agent changes.
 * @param onShowDiff Opens the diff of a file.
 * @param onOpenFile Opens a file in the editor.
 * @param onDeny Puts back one file, or every listed file when `null`; while a turn runs it stops the agent first.
 */
@Composable
internal fun agentChangeReviewCard(
    review: AgentChangeReview,
    onShowDiff: (String) -> Unit,
    onOpenFile: (File) -> Unit,
    onDeny: (path: String?) -> Unit,
) {
    val state by review.state.collectAsState()
    val scope = rememberCoroutineScope()
    var isExpanded by remember { mutableStateOf(true) }
    val hasNotice = state.isTrackingUnavailable || state.untrackedAreas.isNotEmpty()
    if (state.entries.isEmpty() && state.problem == null && !hasNotice) return

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier
                .widthIn(max = ThemePreferences.CONTENT_MAX_WIDTH)
                .fillMaxWidth()
                .padding(horizontal = Spacing.large, vertical = Spacing.extraSmall)
                .testTag(AGENT_CHANGE_REVIEW_TAG),
            colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(Spacing.medium),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                if (state.entries.isNotEmpty()) {
                    changeReviewHeader(state, isExpanded, onToggle = { isExpanded = !isExpanded }, onDeny, review, scope)
                }
                state.problem?.let { problem -> changeProblemRow(problem, review, scope) }
                if (isExpanded && state.entries.isNotEmpty()) {
                    if (state.entries.any { it.isUnexpected }) {
                        changeWarning(stringResource("agents.changes.unexpected"))
                    }
                    Column(
                        modifier = Modifier.heightIn(max = ROWS_MAX_HEIGHT).verticalScroll(rememberScrollState()),
                    ) {
                        state.entries.forEach { entry ->
                            changeRow(
                                entry = entry,
                                state = state,
                                onShowDiff = onShowDiff,
                                onOpenFile = { onOpenFile(review.fileOf(entry.path)) },
                                onDeny = { onDeny(entry.path) },
                                review = review,
                                scope = scope,
                            )
                        }
                    }
                    Text(stringResource("agents.changes.ignoredNote"), style = AppTextStyles.hint)
                }
                if (state.isTrackingUnavailable) {
                    Text(stringResource("agents.changes.unavailable"), style = AppTextStyles.caption)
                }
                state.untrackedAreas.forEach { area -> Text(untrackedText(area), style = AppTextStyles.caption) }
            }
        }
    }
}

@Composable
private fun changeReviewHeader(
    state: AgentChangeReviewState,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onDeny: (path: String?) -> Unit,
    review: AgentChangeReview,
    scope: CoroutineScope,
) {
    val pending = state.pendingCount
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        val toggleLabel = stringResource(if (isExpanded) "agents.changes.collapse" else "agents.changes.expand")
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = toggleLabel,
                    onClick = onToggle,
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag(AGENT_CHANGE_TOGGLE_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Icon(
                imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = toggleLabel,
                modifier = Modifier.size(18.dp),
                tint = AppColors.secondaryIconColor(),
            )
            Text(text = changeReviewTitle(state), style = AppTextStyles.itemTitle)
        }
        val canDenyAll = !state.isDenyAllAfterTurn
        val canAcceptAll = !state.isDenyAllAfterTurn
        denyTooltip(state, isQueued = state.isDenyAllAfterTurn, runningKey = "agents.changes.stopAndDenyAll") {
            dangerButton(onClick = { onDeny(null) }, enabled = canDenyAll, size = ButtonSize.COMPACT) {
                Text(stringResource(if (pending > 0) "agents.changes.denyAll" else "agents.changes.undoAll"))
            }
        }
        if (pending > 0) {
            successButton(onClick = { scope.launch { review.acceptAll() } }, enabled = canAcceptAll, size = ButtonSize.COMPACT) {
                Text(stringResource("agents.changes.acceptAll"))
            }
        } else {
            secondaryButton(onClick = { scope.launch { review.acceptAll() } }, enabled = canAcceptAll, size = ButtonSize.COMPACT) {
                Text(stringResource("agents.changes.dismiss"))
            }
        }
    }
}

/** The row's `+N -M`, read from disk again whenever the review records a new version of the file. */
@Composable
private fun rowChangeCounts(entry: AgentChangeEntry, review: AgentChangeReview) {
    var counts by remember(entry.path) { mutableStateOf<AgentInlineDiff.Ready?>(null) }
    LaunchedEffect(entry) { counts = review.inlineDiff(entry.path) as? AgentInlineDiff.Ready }
    counts?.let { agentChangeCounts(it.added, it.removed) }
}

@Composable
private fun changeReviewTitle(state: AgentChangeReviewState): String = when {
    state.isTurnRunning -> stringResource("agents.changes.title.running", state.entries.size)
    state.pendingCount > 0 -> stringResource("agents.changes.title", state.pendingCount)
    else -> stringResource("agents.changes.title.autopilot", state.entries.size)
}

@Composable
private fun changeRow(
    entry: AgentChangeEntry,
    state: AgentChangeReviewState,
    onShowDiff: (String) -> Unit,
    onOpenFile: () -> Unit,
    onDeny: () -> Unit,
    review: AgentChangeReview,
    scope: CoroutineScope,
) {
    val isDenying = state.isDenying(entry.path)
    Row(
        modifier = Modifier.fillMaxWidth().testTag(AGENT_CHANGE_ROW_TAG_PREFIX + entry.path),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        themedTooltip(text = stringResource(kindLabelKey(entry.kind))) {
            Text(text = kindLetter(entry.kind), style = AppTextStyles.badge, color = kindColor(entry.kind))
        }
        Text(
            text = entry.path,
            style = AppTextStyles.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .then(
                    if (entry.kind == AgentFileChangeKind.DELETED) {
                        Modifier
                    } else {
                        Modifier.clickable(onClick = onOpenFile).pointerHoverIcon(PointerIcon.Hand)
                    },
                ),
        )
        val isPending = entry.status == AgentChangeStatus.PENDING
        rowChangeCounts(entry, review)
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
                enabled = !isDenying,
                onClick = { scope.launch { review.accept(entry.path) } },
            )
        }
        val denyLabel = stringResource(if (isPending) "agents.changes.deny" else "agents.changes.undo")
        changeIconButton(
            icon = if (isPending) Icons.Default.Close else Icons.AutoMirrored.Filled.Undo,
            label = denyLabel,
            tint = AppColors.eventSeverityAccentColor(EventSeverity.ERROR),
            enabled = !isDenying,
            tooltip = when {
                !state.isTurnRunning -> denyLabel
                isDenying -> stringResource("agents.changes.stopping")
                else -> stringResource("agents.changes.stopAndDeny")
            },
            onClick = onDeny,
        )
    }
}

/** The lines an agent added and removed in a file, as `+N -M` in the diff colors. */
@Composable
internal fun agentChangeCounts(added: Int, removed: Int) {
    val format = remember { NumberFormat.getIntegerInstance() }
    val style = AppTextStyles.codeStyle(AppTextStyles.caption)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Text(text = "+${format.format(added)}", style = style, color = AppColors.diffAddedMarkerColor())
        Text(text = "-${format.format(removed)}", style = style, color = AppColors.diffRemovedMarkerColor())
    }
}

/**
 * A 24dp colored icon action for one reviewed file (Diff, Accept, Deny or Undo), with [label] as its screen-reader
 * label and, unless [tooltip] says more, its tooltip. Shared by the review card and the editor's change bar.
 */
@Composable
internal fun changeIconButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tooltip: String = label,
) {
    themedTooltip(text = tooltip) {
        Box(
            modifier = Modifier
                .size(ROW_ACTION_SIZE)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(ROW_ACTION_ICON_SIZE),
                tint = if (enabled) tint else tint.copy(alpha = DISABLED_ICON_ALPHA),
            )
        }
    }
}

@Composable
private fun changeProblemRow(problem: AgentChangeProblem, review: AgentChangeReview, scope: CoroutineScope) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        val text = when (problem) {
            is AgentChangeProblem.UnsavedEdits -> stringResource("agents.changes.problem.unsaved", problem.path)
            is AgentChangeProblem.ChangedSinceReview -> stringResource("agents.changes.problem.changed", problem.path)
            is AgentChangeProblem.RestoreFailed -> stringResource("agents.changes.problem.failed", problem.path, problem.message)
        }
        Text(text = text, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
        if (problem is AgentChangeProblem.ChangedSinceReview) {
            dangerButton(onClick = { scope.launch { review.deny(problem.path, force = true) } }, size = ButtonSize.COMPACT) {
                Text(stringResource("agents.changes.problem.overwrite"))
            }
        }
        compactTextButton(onClick = { scope.launch { review.dismissProblem() } }) {
            Text(stringResource("agents.changes.problem.dismiss"))
        }
    }
}

@Composable
private fun changeWarning(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = AppColors.warningColor(), modifier = Modifier.size(14.dp))
        Text(text = text, style = AppTextStyles.caption)
    }
}

/** While a turn runs, explains that Deny stops the agent first, or that it is stopping. */
@Composable
private fun denyTooltip(
    state: AgentChangeReviewState,
    isQueued: Boolean,
    runningKey: String,
    content: @Composable () -> Unit,
) {
    when {
        !state.isTurnRunning -> content()
        isQueued -> themedTooltip(text = stringResource("agents.changes.stopping")) { content() }
        else -> themedTooltip(text = stringResource(runningKey)) { content() }
    }
}

@Composable
private fun untrackedText(area: UntrackedArea): String {
    val where = area.path.ifEmpty { stringResource("agents.changes.untracked.workspace") }
    val reason = when (area.reason) {
        UntrackedReason.TOO_LARGE -> stringResource("agents.changes.untracked.reason.tooLarge")
        UntrackedReason.TIMEOUT -> stringResource("agents.changes.untracked.reason.timeout")
        UntrackedReason.FAILED -> stringResource("agents.changes.untracked.reason.failed")
    }
    return stringResource("agents.changes.untracked", where, reason)
}

private fun kindLetter(kind: AgentFileChangeKind): String = when (kind) {
    AgentFileChangeKind.ADDED -> "A"
    AgentFileChangeKind.MODIFIED -> "M"
    AgentFileChangeKind.DELETED -> "D"
}

private fun kindLabelKey(kind: AgentFileChangeKind): String = when (kind) {
    AgentFileChangeKind.ADDED -> "agents.changes.kind.added"
    AgentFileChangeKind.MODIFIED -> "agents.changes.kind.modified"
    AgentFileChangeKind.DELETED -> "agents.changes.kind.deleted"
}

@Composable
private fun kindColor(kind: AgentFileChangeKind): Color = AppColors.eventSeverityAccentColor(
    when (kind) {
        AgentFileChangeKind.ADDED -> EventSeverity.SUCCESS
        AgentFileChangeKind.MODIFIED -> EventSeverity.WARNING
        AgentFileChangeKind.DELETED -> EventSeverity.ERROR
    },
)
