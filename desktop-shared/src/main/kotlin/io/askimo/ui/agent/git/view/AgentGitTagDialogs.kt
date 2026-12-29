/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitTagDeletion
import io.askimo.ui.agent.git.action.GitTagPush
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.action.tagName
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_PUSH_TAG_DIALOG_TEST_TAG = "gitPushTagDialog"
internal const val GIT_PUSH_TAG_CONFIRM_TEST_TAG = "gitPushTagConfirm"
internal const val GIT_DELETE_TAG_DIALOG_TEST_TAG = "gitDeleteTagDialog"
internal const val GIT_DELETE_TAG_LOCAL_TEST_TAG = "gitDeleteTagLocal"
internal const val GIT_DELETE_TAG_REMOTE_TEST_TAG = "gitDeleteTagRemote"
internal const val GIT_DELETE_TAG_CONFIRM_TEST_TAG = "gitDeleteTagConfirm"

private val TAG_DIALOG_WIDTH = 520.dp

/**
 * Asks before Push Tag, which a tag's menu opens with [request]. Push closes it and pushes the tag to the request's
 * remote; [block] or an operation in progress disables it.
 */
@Composable
internal fun gitPushTagDialog(request: GitTagPush, writes: GitWriteCoordinator, summary: VcsRepoSummary, block: GitWriteBlock?) {
    val canPush = block == null && summary.operation == null
    val close = { writes.pushTagRequest = null }
    val push = {
        if (canPush) {
            close()
            writes.pushTag(request.tag.tagName, request.remote)
        }
    }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(TAG_DIALOG_WIDTH).testTag(GIT_PUSH_TAG_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.pushTag.dialogTitle", request.tag.name, request.remote)) },
        text = { Text(stringResource("agents.workspace.gitRepo.pushTag.text", request.tag.name, request.remote), style = AppTextStyles.body) },
        confirmButton = {
            primaryButton(
                onClick = push,
                enabled = canPush,
                modifier = Modifier.pointerHoverIcon(if (canPush) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_PUSH_TAG_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.pushTag.action")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}

/**
 * Asks before Delete Tag, which a tag's menu opens with [request]: a checkbox for the local tag, checked, and, with a
 * remote, one for the tag there, not checked. Delete closes it and deletes the checked ones, the remote one first;
 * nothing checked, [block] or an operation in progress disables it.
 */
@Composable
internal fun gitDeleteTagDialog(request: GitTagDeletion, writes: GitWriteCoordinator, summary: VcsRepoSummary, block: GitWriteBlock?) {
    var isLocalChecked by remember(request) { mutableStateOf(true) }
    var isRemoteChecked by remember(request) { mutableStateOf(false) }
    val remote = request.remote?.takeIf { isRemoteChecked }
    val canDelete = block == null && summary.operation == null && (isLocalChecked || remote != null)
    val close = { writes.deleteTagRequest = null }
    val delete = {
        if (canDelete) {
            close()
            writes.deleteTag(request.tag.tagName, isLocal = isLocalChecked, remote = remote)
        }
    }
    val name = request.tag.name
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(TAG_DIALOG_WIDTH).testTag(GIT_DELETE_TAG_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.deleteTag.dialogTitle", name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                gitDeleteBranchOption(
                    label = stringResource("agents.workspace.gitRepo.deleteTag.local", name),
                    text = stringResource("agents.workspace.gitRepo.deleteTag.localText"),
                    isChecked = isLocalChecked,
                    onCheckedChange = { isLocalChecked = it },
                    testTag = GIT_DELETE_TAG_LOCAL_TEST_TAG,
                )
                request.remote?.let { remoteName ->
                    gitDeleteBranchOption(
                        label = stringResource("agents.workspace.gitRepo.deleteTag.remote", remoteName),
                        text = stringResource("agents.workspace.gitRepo.deleteTag.remoteText"),
                        isChecked = isRemoteChecked,
                        onCheckedChange = { isRemoteChecked = it },
                        testTag = GIT_DELETE_TAG_REMOTE_TEST_TAG,
                    )
                }
            }
        },
        confirmButton = {
            dangerButton(
                onClick = delete,
                enabled = canDelete,
                modifier = Modifier.pointerHoverIcon(if (canDelete) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_DELETE_TAG_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.deleteTag.action")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}
