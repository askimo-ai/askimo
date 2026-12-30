/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitRevertRequest
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_REVERT_DIALOG_TEST_TAG = "gitRevertDialog"
internal const val GIT_REVERT_NO_COMMIT_TEST_TAG = "gitRevertNoCommit"
internal const val GIT_REVERT_CONFIRM_TEST_TAG = "gitRevertConfirm"

private val REVERT_DIALOG_WIDTH = 520.dp

/**
 * Asks before the revert of [request], which a commit's menu sets: it adds a commit to the checked-out branch that undoes
 * the changes of the commit, which stays in the history. Shows the commit, and one checkbox, unchecked: Revert without
 * committing leaves the undone changes staged in the working tree (`--no-commit`). Says in amber when the working tree
 * [GitWriteCoordinator.mayHaveChanges] by [uncommitted], that git refuses if the commit changes the same files. Revert
 * closes it and runs; [block] and an operation in progress disable it.
 */
@Composable
internal fun gitRevertDialog(
    request: GitRevertRequest,
    writes: GitWriteCoordinator,
    summary: VcsRepoSummary,
    uncommitted: VcsRepoResult<Int>?,
    block: GitWriteBlock?,
) {
    val commit = request.commit
    var isNoCommitChecked by remember(request) { mutableStateOf(false) }
    val isEnabled = block == null && summary.operation == null
    val close = { writes.revertRequest = null }
    val revert = {
        if (isEnabled) {
            close()
            writes.revert(commit, noCommit = isNoCommitChecked)
        }
    }
    val branch = gitBranchLogLabel(summary)
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(REVERT_DIALOG_WIDTH).testTag(GIT_REVERT_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.revert.dialogTitle", commit.id.take(GIT_SHORT_ID_LENGTH), branch)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Column {
                    Text(text = commit.subject, style = AppTextStyles.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(text = commit.author, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(text = stringResource("agents.workspace.gitRepo.revert.text", branch), style = AppTextStyles.body)
                gitCheckboxOption(
                    label = stringResource("agents.workspace.gitRepo.revert.noCommit"),
                    text = stringResource("agents.workspace.gitRepo.revert.noCommit.text"),
                    isChecked = isNoCommitChecked,
                    onCheckedChange = { isNoCommitChecked = it },
                    testTag = GIT_REVERT_NO_COMMIT_TEST_TAG,
                )
                if (writes.mayHaveChanges(uncommitted)) {
                    gitAmberLine(stringResource("agents.workspace.gitRepo.revert.uncommittedNote"))
                }
            }
        },
        confirmButton = {
            primaryButton(
                onClick = revert,
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_REVERT_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.revert.action")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}
