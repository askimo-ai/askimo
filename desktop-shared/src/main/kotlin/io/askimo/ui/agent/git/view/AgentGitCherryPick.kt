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
import io.askimo.ui.agent.git.action.GitCherryPickRequest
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

internal const val GIT_CHERRY_PICK_DIALOG_TEST_TAG = "gitCherryPickDialog"
internal const val GIT_CHERRY_PICK_RECORD_ORIGIN_TEST_TAG = "gitCherryPickRecordOrigin"
internal const val GIT_CHERRY_PICK_NO_COMMIT_TEST_TAG = "gitCherryPickNoCommit"
internal const val GIT_CHERRY_PICK_CONFIRM_TEST_TAG = "gitCherryPickConfirm"

private val CHERRY_PICK_DIALOG_WIDTH = 520.dp

/**
 * Asks before the cherry-pick of [request], which a commit's menu sets: it applies the commit's changes to the
 * checked-out branch as a new commit. Shows the commit, and two checkboxes, both unchecked: "cherry picked from" adds
 * the original commit's id to the message (`-x`), and Apply without committing leaves the changes staged in the working
 * tree (`-n`), which has no message to add to, so it greys the first one out and ignores it. Says in amber when the
 * working tree [GitWriteCoordinator.mayHaveChanges] by [uncommitted], that git refuses if the commit changes the same
 * files. Cherry-pick closes it and runs; [block] and an operation in progress disable it.
 */
@Composable
internal fun gitCherryPickDialog(
    request: GitCherryPickRequest,
    writes: GitWriteCoordinator,
    summary: VcsRepoSummary,
    uncommitted: VcsRepoResult<Int>?,
    block: GitWriteBlock?,
) {
    val commit = request.commit
    var isRecordOriginChecked by remember(request) { mutableStateOf(false) }
    var isNoCommitChecked by remember(request) { mutableStateOf(false) }
    val isEnabled = block == null && summary.operation == null
    val close = { writes.cherryPickRequest = null }
    val cherryPick = {
        if (isEnabled) {
            close()
            writes.cherryPick(commit, recordOrigin = isRecordOriginChecked && !isNoCommitChecked, noCommit = isNoCommitChecked)
        }
    }
    val branch = gitBranchLogLabel(summary)
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(CHERRY_PICK_DIALOG_WIDTH).testTag(GIT_CHERRY_PICK_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.cherryPick.dialogTitle", commit.id.take(GIT_SHORT_ID_LENGTH), branch)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Column {
                    Text(text = commit.subject, style = AppTextStyles.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(text = commit.author, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(text = stringResource("agents.workspace.gitRepo.cherryPick.text", branch), style = AppTextStyles.body)
                gitCheckboxOption(
                    label = stringResource("agents.workspace.gitRepo.cherryPick.recordOrigin"),
                    text = stringResource("agents.workspace.gitRepo.cherryPick.recordOrigin.text"),
                    isChecked = isRecordOriginChecked && !isNoCommitChecked,
                    onCheckedChange = { isRecordOriginChecked = it },
                    testTag = GIT_CHERRY_PICK_RECORD_ORIGIN_TEST_TAG,
                    isEnabled = !isNoCommitChecked,
                )
                gitCheckboxOption(
                    label = stringResource("agents.workspace.gitRepo.cherryPick.noCommit"),
                    text = stringResource("agents.workspace.gitRepo.cherryPick.noCommit.text"),
                    isChecked = isNoCommitChecked,
                    onCheckedChange = { isNoCommitChecked = it },
                    testTag = GIT_CHERRY_PICK_NO_COMMIT_TEST_TAG,
                )
                if (writes.mayHaveChanges(uncommitted)) {
                    gitAmberLine(stringResource("agents.workspace.gitRepo.cherryPick.uncommittedNote"))
                }
            }
        },
        confirmButton = {
            primaryButton(
                onClick = cherryPick,
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_CHERRY_PICK_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.cherryPick.action")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}
