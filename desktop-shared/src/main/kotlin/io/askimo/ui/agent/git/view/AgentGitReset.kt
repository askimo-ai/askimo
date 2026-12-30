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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsResetMode
import io.askimo.ui.agent.git.action.GitResetRequest
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_RESET_DIALOG_TEST_TAG = "gitResetDialog"
internal const val GIT_RESET_MODE_TEST_TAG = "gitResetMode"
internal const val GIT_RESET_CONFIRM_TEST_TAG = "gitResetConfirm"

private val RESET_DIALOG_WIDTH = 520.dp

/**
 * Asks before the reset of [request], which a commit's menu sets: the checked-out branch moves to the commit, and the
 * commits after it leave the branch, though `git reflog` keeps them. Shows the commit and the three modes, Mixed
 * selected: Soft keeps the changes of the commits it leaves staged, Mixed keeps them unstaged, and Hard discards
 * them and every other uncommitted change to tracked files. The Hard choice makes Reset a danger button, and says in
 * amber when the working tree [GitWriteCoordinator.mayHaveChanges] by [uncommitted]. A branch with an upstream is told
 * that pushing the removed commits again needs a force push. Reset closes it and runs; [block] and an operation in
 * progress disable it.
 */
@Composable
internal fun gitResetDialog(
    request: GitResetRequest,
    writes: GitWriteCoordinator,
    summary: VcsRepoSummary,
    uncommitted: VcsRepoResult<Int>?,
    block: GitWriteBlock?,
) {
    val commit = request.commit
    var mode by remember(request) { mutableStateOf(VcsResetMode.MIXED) }
    val isEnabled = block == null && summary.operation == null
    val close = { writes.resetRequest = null }
    val reset = {
        if (isEnabled) {
            close()
            writes.reset(commit, mode)
        }
    }
    val branch = gitBranchLogLabel(summary)
    val confirmModifier = { Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_RESET_CONFIRM_TEST_TAG) }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(RESET_DIALOG_WIDTH).testTag(GIT_RESET_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.reset.dialogTitle", branch, commit.id.take(GIT_SHORT_ID_LENGTH))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Column {
                    Text(text = commit.subject, style = AppTextStyles.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(text = commit.author, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(text = stringResource("agents.workspace.gitRepo.reset.text", branch), style = AppTextStyles.body)
                Column(modifier = Modifier.selectableGroup()) {
                    VcsResetMode.entries.forEach { entry ->
                        gitResetModeRow(entry, isSelected = entry == mode, onSelect = { mode = entry })
                    }
                }
                if (mode == VcsResetMode.HARD && writes.mayHaveChanges(uncommitted)) {
                    gitAmberLine(stringResource("agents.workspace.gitRepo.reset.hardLoss"))
                }
                if (summary.upstream != null) {
                    Text(
                        text = stringResource("agents.workspace.gitRepo.reset.pushedNote", branch),
                        style = AppTextStyles.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (mode == VcsResetMode.HARD) {
                dangerButton(onClick = reset, enabled = isEnabled, modifier = confirmModifier()) { Text(stringResource("agents.workspace.gitRepo.reset.action")) }
            } else {
                primaryButton(onClick = reset, enabled = isEnabled, modifier = confirmModifier()) { Text(stringResource("agents.workspace.gitRepo.reset.action")) }
            }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}

/** A mode: its radio button and name, and a sentence on what it does to the changes. */
@Composable
private fun gitResetModeRow(mode: VcsResetMode, isSelected: Boolean, onSelect: () -> Unit) {
    val (nameKey, textKey) = when (mode) {
        VcsResetMode.SOFT -> "agents.workspace.gitRepo.reset.mode.soft" to "agents.workspace.gitRepo.reset.mode.soft.text"
        VcsResetMode.MIXED -> "agents.workspace.gitRepo.reset.mode.mixed" to "agents.workspace.gitRepo.reset.mode.mixed.text"
        VcsResetMode.HARD -> "agents.workspace.gitRepo.reset.mode.hard" to "agents.workspace.gitRepo.reset.mode.hard.text"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onSelect)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(vertical = Spacing.micro)
            .testTag("$GIT_RESET_MODE_TEST_TAG-${mode.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        RadioButton(selected = isSelected, onClick = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(nameKey), style = AppTextStyles.body)
            Text(text = stringResource(textKey), style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
