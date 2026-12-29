/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.time.Instant

internal const val GIT_PULL_DIALOG_TEST_TAG = "gitPullDialog"
internal const val GIT_PULL_STASH_TEST_TAG = "gitPullStash"
internal const val GIT_PULL_CONFIRM_TEST_TAG = "gitPullConfirm"

/** The tags of the mode rows end with the mode, as in `gitPullMode-REBASE`. */
internal const val GIT_PULL_MODE_TEST_TAG = "gitPullMode"

private val PULL_DIALOG_WIDTH = 520.dp

/**
 * Whether Pull can run, besides the [GitWriteBlock] that disables every write: on a branch whose upstream exists. A
 * deleted upstream is null in the summary.
 */
internal fun gitCanPull(summary: VcsRepoSummary): Boolean = summary.branch != null && summary.upstream != null

/**
 * **Pull…**: opens the Pull dialog, which the menu's Pull… opens too. Besides [block], it is disabled with
 * the reason in its tooltip on a detached `HEAD`, without an upstream, or when the upstream was deleted. The dialog
 * closes when Pull starts, and the pull's output and result show beside the write actions, like Fetch's.
 */
@Composable
internal fun gitPullButton(writes: GitWriteCoordinator, state: AgentGitRepoState, summary: VcsRepoSummary, block: GitWriteBlock?) {
    // Hidden while an operation is in progress; the dialog does not open again by itself when it ends.
    DisposableEffect(writes) { onDispose { writes.isPullDialogOpen = false } }
    val branch = summary.branch
    val upstream = summary.upstream?.shortName
    gitWriteButton(
        label = stringResource("agents.workspace.git.menu.pull"),
        icon = Icons.Default.Download,
        hue = AppColors.CategoricalHue.AMBER,
        isRunning = writes.running == GitWriteAction.PULL,
        block = block,
        disabledReason = gitPullDisabledReason(summary),
        onClick = { writes.isPullDialogOpen = true },
    )
    if (writes.isPullDialogOpen && branch != null && upstream != null) {
        gitPullDialog(writes, state, summary, branch, upstream, isEnabled = block == null)
    }
}

/**
 * Why Pull can't run on [summary]'s branch, besides the [GitWriteBlock] that disables every write: a detached `HEAD`,
 * or no upstream, or one that was deleted.
 */
@Composable
internal fun gitPullDisabledReason(summary: VcsRepoSummary): String? {
    val branch = summary.branch
    return when {
        branch == null -> stringResource("agents.workspace.gitRepo.pull.detached")
        VcsSummaryNote.UPSTREAM_GONE in summary.notes -> stringResource("agents.workspace.gitRepo.upstream.gone")
        summary.upstream == null -> stringResource("agents.workspace.gitRepo.pull.noUpstream", branch)
        else -> null
    }
}

/**
 * How to pull: Fast-forward only, Merge or Rebase, the user's Git setting selected and marked, read when the
 * dialog first opens; then whether to stash the changes first, offered only when the working tree may have changes.
 * Rebase always stashes first, so its checkbox is checked and locked, and switching back shows the user's own choice.
 * The counts are the last fetch's; Pull fetches first.
 */
@Composable
private fun gitPullDialog(
    writes: GitWriteCoordinator,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    branch: String,
    upstream: String,
    isEnabled: Boolean,
) {
    LaunchedEffect(writes) { writes.loadPullSetting() }
    val mode = writes.pullMode
    val shouldOfferStash = writes.mayHaveChanges(state.uncommitted)
    val stashMessage = stringResource("agents.workspace.gitRepo.pull.stashMessage")
    val close = { writes.isPullDialogOpen = false }
    val pull = {
        if (isEnabled && mode != null) {
            close()
            // Rebase stashes even when the count says the tree is clean: git refuses to rebase over any change.
            val shouldStashFirst = mode == VcsPullMode.REBASE || (shouldOfferStash && writes.shouldStashBeforePull)
            writes.pull(mode, shouldStashFirst, stashMessage)
        }
    }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(PULL_DIALOG_WIDTH).testTag(GIT_PULL_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.pull.dialogTitle", upstream)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(text = gitPullCounts(summary), style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (mode == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        AppComponents.loadingSpinner(size = 14.dp)
                        Text(text = stringResource("agents.workspace.gitRepo.pull.loading"), style = AppTextStyles.bodySecondary)
                    }
                } else {
                    gitPullOptions(writes, mode, summary, branch, upstream, shouldOfferStash)
                }
            }
        },
        confirmButton = {
            primaryButton(onClick = pull, enabled = isEnabled && mode != null, modifier = Modifier.testTag(GIT_PULL_CONFIRM_TEST_TAG)) {
                Text(stringResource("agents.workspace.gitRepo.pull.title"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = close) { Text(stringResource("action.cancel")) }
        },
    )
}

/**
 * The modes, the user's Git setting marked; the note that Fast-forward only will fail; and, when [shouldOfferStash],
 * the stash checkbox, which Rebase checks and locks.
 */
@Composable
private fun gitPullOptions(writes: GitWriteCoordinator, mode: VcsPullMode, summary: VcsRepoSummary, branch: String, upstream: String, shouldOfferStash: Boolean) {
    val setting = (writes.pullSetting as? VcsRepoResult.Ok)?.value
    val isRebase = mode == VcsPullMode.REBASE
    Column(modifier = Modifier.selectableGroup()) {
        VcsPullMode.entries.forEach { entry ->
            gitPullModeRow(entry, isSelected = entry == mode, isSetting = entry == setting, branch, upstream, onSelect = { writes.pullMode = entry })
        }
    }
    val isDiverged = (summary.aheadOfUpstream ?: 0) > 0 && (summary.behindUpstream ?: 0) > 0
    if (mode == VcsPullMode.FAST_FORWARD_ONLY && isDiverged) gitPullDivergedNote(branch, upstream)
    if (shouldOfferStash) {
        gitPullStashRow(isChecked = isRebase || writes.shouldStashBeforePull, isLocked = isRebase, onCheckedChange = { writes.shouldStashBeforePull = it })
    }
}

/** "↓3 to pull · ↑1 to push, as of the last fetch (2026-01-05 14:03)"; "?" for a count that is not known. */
@Composable
private fun gitPullCounts(summary: VcsRepoSummary): String {
    val behind = summary.behindUpstream?.toString() ?: "?"
    val ahead = summary.aheadOfUpstream?.toString() ?: "?"
    return summary.lastFetchMillis?.let {
        stringResource("agents.workspace.gitRepo.pull.counts", behind, ahead, historyDateTimeFormat.format(Instant.ofEpochMilli(it)))
    } ?: stringResource("agents.workspace.gitRepo.pull.countsNoDate", behind, ahead)
}

/** A mode: its radio button and name, "(your Git setting)" when [isSetting], and a sentence on what it does. */
@Composable
private fun gitPullModeRow(mode: VcsPullMode, isSelected: Boolean, isSetting: Boolean, branch: String, upstream: String, onSelect: () -> Unit) {
    val (nameKey, text) = when (mode) {
        VcsPullMode.FAST_FORWARD_ONLY -> "agents.workspace.gitRepo.pull.mode.fastForward" to stringResource("agents.workspace.gitRepo.pull.mode.fastForward.text", branch)
        VcsPullMode.MERGE -> "agents.workspace.gitRepo.pull.mode.merge" to stringResource("agents.workspace.gitRepo.pull.mode.merge.text")
        VcsPullMode.REBASE -> "agents.workspace.gitRepo.pull.mode.rebase" to stringResource("agents.workspace.gitRepo.pull.mode.rebase.text", branch, upstream)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onSelect)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(vertical = Spacing.micro)
            .testTag("$GIT_PULL_MODE_TEST_TAG-${mode.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        RadioButton(selected = isSelected, onClick = null)
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(text = stringResource(nameKey), style = AppTextStyles.body)
                if (isSetting) {
                    Text(
                        text = stringResource("agents.workspace.gitRepo.pull.setting"),
                        style = AppTextStyles.body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(text = text, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Fast-forward only will fail: the last fetch says both sides have new commits. */
@Composable
private fun gitPullDivergedNote(branch: String, upstream: String) {
    gitAmberLine(stringResource("agents.workspace.gitRepo.pull.diverged", branch, upstream))
}

/** Stash changes first and restore them after; checked and disabled while [isLocked], with the reason in a tooltip. */
@Composable
private fun gitPullStashRow(isChecked: Boolean, isLocked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    themedTooltip(text = if (isLocked) stringResource("agents.workspace.gitRepo.pull.stashLocked") else "") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = isChecked, enabled = !isLocked, role = Role.Checkbox, onValueChange = onCheckedChange)
                .pointerHoverIcon(if (isLocked) PointerIcon.Default else PointerIcon.Hand)
                .padding(vertical = Spacing.micro)
                .testTag(GIT_PULL_STASH_TEST_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Checkbox(checked = isChecked, onCheckedChange = null, enabled = !isLocked)
            Text(text = stringResource("agents.workspace.gitRepo.pull.stashFirst"), style = AppTextStyles.body)
        }
    }
}
