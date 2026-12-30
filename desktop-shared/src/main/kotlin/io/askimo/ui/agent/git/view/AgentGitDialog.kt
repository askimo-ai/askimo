/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.core.vcs.diff.truncation
import io.askimo.ui.agent.git.state.AgentGitChangesSnapshot
import io.askimo.ui.agent.git.state.AgentGitDialogRequest
import io.askimo.ui.agent.git.state.AgentGitDialogView
import io.askimo.ui.agent.git.state.GitHistoryState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import java.nio.file.Path
import java.text.NumberFormat

internal const val GIT_DIALOG_TEST_TAG = "agentGitDialog"

/**
 * The modal Git dialog for the active file. Each action that leaves the dialog (revert, add to
 * agent, open a line, open in the terminal) is handled by the caller, which closes the dialog first.
 * [headOid] is the repository's current `HEAD`; when it moves, the History list reloads.
 */
@Composable
internal fun agentGitDialog(
    request: AgentGitDialogRequest,
    vcs: WorkspaceVcsStatusProvider,
    headOid: String?,
    canAddToAgent: Boolean,
    onAddToAgent: (AgentGitChangesSnapshot) -> Boolean,
    onRequestRevert: (AgentGitChangesSnapshot) -> Unit,
    onOpenLine: (Int) -> Unit,
    onOpenCommitInTerminal: (repoRoot: Path, VcsCommit) -> Unit,
    onOpenHistoryInTerminal: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var view by remember(request) { mutableStateOf(request.view) }
    val scope = rememberCoroutineScope()
    val history = remember(request.path, request.repoRoot, vcs) {
        request.repoRoot?.let { GitHistoryState(vcs, Path.of(request.path), it, scope) }
    }
    val initialCommit = (request.view as? AgentGitDialogView.History)?.initialCommit
    if (history != null && initialCommit != null) {
        LaunchedEffect(history, initialCommit) { history.openCommit(initialCommit) }
    }
    if (history != null && view is AgentGitDialogView.History) {
        LaunchedEffect(history, headOid) { history.onHeadChanged(headOid) }
    }
    AppComponents.scaffoldDialogFixedBody(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(GIT_DIALOG_TEST_TAG),
        bodyBottomPadding = view.bodyEdgePadding(),
        bodyHorizontalPadding = view.bodyEdgePadding(),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(
                    text = stringResource(
                        if (view is AgentGitDialogView.History) "agents.editor.gitHistory.title" else "agents.editor.gitDiff.title",
                        request.displayPath,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (request.changes != null && history != null) {
                    gitDialogViewSwitch(
                        historySelected = view is AgentGitDialogView.History,
                        onSelectChanges = { view = AgentGitDialogView.Changes },
                        onSelectHistory = { if (view !is AgentGitDialogView.History) view = AgentGitDialogView.History() },
                    )
                }
            }
        },
    ) {
        when (view) {
            AgentGitDialogView.Changes -> request.changes?.let { changes ->
                gitChangesPane(
                    displayPath = request.displayPath,
                    changes = changes,
                    canAddToAgent = canAddToAgent,
                    onAddToAgent = { onAddToAgent(changes) },
                    onRequestRevert = { onRequestRevert(changes) },
                    onOpenLine = onOpenLine,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            is AgentGitDialogView.History -> history?.let { state ->
                gitHistoryPane(
                    state = state,
                    onOpenCommitInTerminal = { commit -> onOpenCommitInTerminal(state.repoRoot, commit) },
                    onOpenHistoryInTerminal = onOpenHistoryInTerminal,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** History's list and draggable divider run to the dialog's side and bottom edges; Changes keeps the usual padding. */
private fun AgentGitDialogView.bodyEdgePadding(): Dp = when (this) {
    is AgentGitDialogView.History -> 0.dp
    AgentGitDialogView.Changes -> AppComponents.dialogContentPadding
}

@Composable
private fun gitDialogViewSwitch(
    historySelected: Boolean,
    onSelectChanges: () -> Unit,
    onSelectHistory: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        AppComponents.filterChip(
            label = stringResource("agents.editor.gitDialog.changes"),
            selected = !historySelected,
            onClick = onSelectChanges,
            // The same colors as the Repository dialog's uncommitted changes and folder filter.
            hue = AppColors.CategoricalHue.AMBER,
        )
        AppComponents.filterChip(
            label = stringResource("agents.editor.gitDialog.history"),
            selected = historySelected,
            onClick = onSelectHistory,
            hue = AppColors.CategoricalHue.TEAL,
        )
    }
}

@Composable
private fun gitChangesPane(
    displayPath: String,
    changes: AgentGitChangesSnapshot,
    canAddToAgent: Boolean,
    onAddToAgent: () -> Boolean,
    onRequestRevert: () -> Unit,
    onOpenLine: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isAttachmentLimitReached by remember(changes) { mutableStateOf(false) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Text(
                text = stringResource("agents.editor.gitDiff.subtitle"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            gitChangeCounts(changes.diff.added, changes.diff.removed)
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = { isAttachmentLimitReached = !onAddToAgent() },
                    enabled = canAddToAgent,
                    modifier = Modifier.pointerHoverIcon(if (canAddToAgent) PointerIcon.Hand else PointerIcon.Default),
                ) {
                    Text(stringResource("agents.editor.gitDiff.addToAgent"))
                }
                TextButton(onClick = onRequestRevert, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Text(stringResource("agents.editor.gitDiff.revert"))
                }
            }
        }
        if (isAttachmentLimitReached || !canAddToAgent) {
            Text(
                text = stringResource("agents.editor.gitDiff.attachmentLimit"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.error,
            )
        }
        gitDiffView(
            filePath = displayPath,
            patch = changes.diff.patch,
            truncation = changes.diff.truncation(),
            modifier = Modifier.fillMaxWidth().weight(1f).padding(bottom = Spacing.small),
            onOpenLine = onOpenLine,
        )
    }
}

@Composable
internal fun gitChangeCounts(added: Int, removed: Int) {
    val format = remember { NumberFormat.getIntegerInstance() }
    val style = AppTextStyles.codeStyle(AppTextStyles.caption)
    Text(text = "+${format.format(added)}", style = style, color = AppColors.diffAddedMarkerColor())
    Text(text = "-${format.format(removed)}", style = style, color = AppColors.diffRemovedMarkerColor())
}
