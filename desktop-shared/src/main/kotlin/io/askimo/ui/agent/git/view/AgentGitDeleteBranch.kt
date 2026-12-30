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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.GitBranchDeletion
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_DELETE_BRANCH_DIALOG_TEST_TAG = "gitDeleteBranchDialog"
internal const val GIT_DELETE_BRANCH_REMOTE_TEST_TAG = "gitDeleteBranchRemote"
internal const val GIT_DELETE_BRANCH_CONFIRM_TEST_TAG = "gitDeleteBranchConfirm"

private val DELETE_BRANCH_DIALOG_WIDTH = 520.dp
private const val DISABLED_OPTION_ALPHA = 0.5f

/**
 * Asks before Delete Branch, which a branch's menu opens with [request]. From a local branch's menu, the local branch
 * is always deleted, with `git branch -D`, and an unchecked checkbox offers the remote branch it tracks too, when that
 * exists; deleting the remote one is optional, and when it fails the local one stays deleted. From a remote branch's
 * menu, only that one is deleted. Delete closes it and deletes them, the local one first; [block] or an operation in
 * progress disables it.
 */
@Composable
internal fun gitDeleteBranchDialog(request: GitBranchDeletion, writes: GitWriteCoordinator, summary: VcsRepoSummary, block: GitWriteBlock?) {
    val local = request.local
    var isRemoteChecked by remember(request) { mutableStateOf(false) }
    val remote = if (local == null) request.remote else request.remote?.takeIf { isRemoteChecked }
    val canDelete = block == null && summary.operation == null && (local != null || remote != null)
    val close = { writes.deleteBranchRequest = null }
    val delete = {
        if (canDelete) {
            close()
            writes.deleteBranch(local?.run { ref.shortName }, remote?.ref)
        }
    }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(DELETE_BRANCH_DIALOG_WIDTH).testTag(GIT_DELETE_BRANCH_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.deleteBranch.dialogTitle", request.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                if (local == null) {
                    Text(stringResource("agents.workspace.gitRepo.deleteBranch.remoteOnlyText", request.name), style = AppTextStyles.body)
                } else {
                    Text(stringResource("agents.workspace.gitRepo.deleteBranch.localText", local.ref.shortName), style = AppTextStyles.body)
                    request.remote?.let { branch ->
                        gitCheckboxOption(
                            label = stringResource("agents.workspace.gitRepo.deleteBranch.remote", branch.ref.shortName),
                            text = stringResource("agents.workspace.gitRepo.deleteBranch.remoteText"),
                            isChecked = isRemoteChecked,
                            onCheckedChange = { isRemoteChecked = it },
                            testTag = GIT_DELETE_BRANCH_REMOTE_TEST_TAG,
                        )
                    }
                }
            }
        },
        confirmButton = {
            dangerButton(
                onClick = delete,
                enabled = canDelete,
                modifier = Modifier.pointerHoverIcon(if (canDelete) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_DELETE_BRANCH_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.deleteBranch.action")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}

/** A checkbox with [label] and below it [text]. While not [isEnabled], it is greyed out and cannot be toggled. */
@Composable
internal fun gitCheckboxOption(
    label: String,
    text: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    isEnabled: Boolean = true,
) {
    val captionColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = Modifier.alpha(if (isEnabled) 1f else DISABLED_OPTION_ALPHA)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = isChecked, enabled = isEnabled, role = Role.Checkbox, onValueChange = onCheckedChange)
                .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
                .padding(vertical = Spacing.micro)
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Checkbox(checked = isChecked, onCheckedChange = null, enabled = isEnabled)
            Text(text = label, style = AppTextStyles.body)
        }
        Text(text = text, style = AppTextStyles.caption, color = captionColor)
    }
}
