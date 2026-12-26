/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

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
import io.askimo.core.vcs.VcsBlameLine
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.core.vcs.diff.UnifiedLineDiff
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import java.nio.file.Path
import java.text.NumberFormat

internal sealed interface AgentGitDialogView {
    data object Changes : AgentGitDialogView

    /** [initialCommit] comes from a blame click. */
    data class History(val initialCommit: GitCommitRef? = null) : AgentGitDialogView
}

/** What the Git dialog shows, for the active file at [path]. Opening it again replaces the request. */
internal data class AgentGitDialogRequest(
    val path: String,
    val displayPath: String,
    val view: AgentGitDialogView,
    /** Taken when the dialog opens; null unless the working-tree diff was ready. Enables the Changes view. */
    val changes: AgentGitChangesSnapshot?,
    /** The file's repository when its history can be shown (a committed file in a repository with commits). Enables the History view. */
    val repoRoot: Path?,
)

/** The ready working-tree diff when the dialog opened, plus what Revert needs. */
internal data class AgentGitChangesSnapshot(
    val diff: UnifiedLineDiff,
    val baseline: String,
    val session: AgentWorkspaceDocumentSession,
)

/** Enough to show a commit before the history list reaches it. */
internal data class GitCommitRef(
    val repoRoot: Path,
    val commitId: String,
    val path: String,
    val previousCommitId: String?,
    val previousPath: String?,
)

/** The commit a blame [line] points at, or null when the line has no commit or path. */
internal fun gitCommitRef(repoRoot: Path?, line: VcsBlameLine): GitCommitRef? {
    val commitId = line.commitId ?: return null
    val path = line.path ?: return null
    return GitCommitRef(repoRoot ?: return null, commitId, path, line.previousCommitId, line.previousPath)
}

/**
 * The Git dialog request for the editor, and the reveal request a line opened from it sends back to
 * the editor. The dialog belongs to the active tab: it closes when another tab becomes active.
 */
internal class AgentGitDialogController {
    var request by mutableStateOf<AgentGitDialogRequest?>(null)
        private set

    /** A line opened from the dialog. Its ID is negative, so it never clashes with the caller's requests. */
    var revealRequest by mutableStateOf<AgentEditorRevealRequest?>(null)
        private set

    private var lastRevealId = 0L

    fun open(request: AgentGitDialogRequest) {
        this.request = request
    }

    fun close() {
        request = null
    }

    fun onActivePathChanged(activePath: String?) {
        if (request?.path != activePath) request = null
    }

    /** The request to draw while [activePath] is active, so a stale request never shows for one frame. */
    fun visibleRequest(activePath: String?): AgentGitDialogRequest? = request?.takeIf { it.path == activePath }

    /** Closes the dialog and asks the editor to put the caret on 1-based [line] of the dialog's file. */
    fun openLine(line: Int) {
        val current = request ?: return
        request = null
        revealRequest = AgentEditorRevealRequest(
            id = --lastRevealId,
            path = current.path,
            line = line,
            startColumn = 0,
            endColumn = 0,
            matchedText = "",
        )
    }

    /** Clears the reveal request with [id] and returns true, or returns false when [id] is not this controller's. */
    fun onRevealHandled(id: Long): Boolean {
        if (id != revealRequest?.id) return false
        revealRequest = null
        return true
    }
}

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
                    modifier = Modifier.fillMaxSize().padding(bottom = Spacing.small),
                )
            }
        }
    }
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
        )
        AppComponents.filterChip(
            label = stringResource("agents.editor.gitDialog.history"),
            selected = historySelected,
            onClick = onSelectHistory,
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
private fun gitChangeCounts(added: Int, removed: Int) {
    val format = remember { NumberFormat.getIntegerInstance() }
    val style = AppTextStyles.codeStyle(AppTextStyles.caption)
    Text(text = "+${format.format(added)}", style = style, color = AppColors.diffAddedMarkerColor())
    Text(text = "-${format.format(removed)}", style = style, color = AppColors.diffRemovedMarkerColor())
}
