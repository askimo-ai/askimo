/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitTagCreation
import io.askimo.ui.agent.git.action.GitTagDeletion
import io.askimo.ui.agent.git.action.GitTagPush
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.action.tagName
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.isValidGitBranchName
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_PUSH_TAG_DIALOG_TEST_TAG = "gitPushTagDialog"
internal const val GIT_PUSH_TAG_CONFIRM_TEST_TAG = "gitPushTagConfirm"
internal const val GIT_DELETE_TAG_DIALOG_TEST_TAG = "gitDeleteTagDialog"
internal const val GIT_DELETE_TAG_LOCAL_TEST_TAG = "gitDeleteTagLocal"
internal const val GIT_DELETE_TAG_REMOTE_TEST_TAG = "gitDeleteTagRemote"
internal const val GIT_DELETE_TAG_CONFIRM_TEST_TAG = "gitDeleteTagConfirm"
internal const val GIT_CREATE_TAG_DIALOG_TEST_TAG = "gitCreateTagDialog"
internal const val GIT_CREATE_TAG_NAME_TEST_TAG = "gitCreateTagName"
internal const val GIT_CREATE_TAG_MESSAGE_TEST_TAG = "gitCreateTagMessage"
internal const val GIT_CREATE_TAG_PUBLISH_TEST_TAG = "gitCreateTagPublish"
internal const val GIT_CREATE_TAG_CONFIRM_TEST_TAG = "gitCreateTagConfirm"

private val TAG_DIALOG_WIDTH = 520.dp
private const val TAG_MESSAGE_MIN_LINES = 2
private const val TAG_MESSAGE_MAX_LINES = 5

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
                gitCheckboxOption(
                    label = stringResource("agents.workspace.gitRepo.deleteTag.local", name),
                    text = stringResource("agents.workspace.gitRepo.deleteTag.localText"),
                    isChecked = isLocalChecked,
                    onCheckedChange = { isLocalChecked = it },
                    testTag = GIT_DELETE_TAG_LOCAL_TEST_TAG,
                )
                request.remote?.let { remoteName ->
                    gitCheckboxOption(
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

/**
 * Asks for the tag at the commit of [request], which a commit's menu opens: a name, an optional message, and, with a
 * remote, a checkbox, unchecked, to publish the tag there. A message makes an annotated tag; without one it is a
 * lightweight tag. Create is enabled once the name, trimmed, is a valid tag name that is not in the tag list, which this
 * loads. Enter in the name creates it; in the message Enter adds a line and Ctrl+Enter (⌘↩) creates it. Create closes the
 * dialog and runs; [block] and an operation in progress disable it.
 */
@Composable
internal fun gitCreateTagDialog(request: GitTagCreation, writes: GitWriteCoordinator, state: AgentGitRepoState, summary: VcsRepoSummary, block: GitWriteBlock?) {
    val commit = request.commit
    var name by remember(request) { mutableStateOf("") }
    var message by remember(request) { mutableStateOf("") }
    var isPublishChecked by remember(request) { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val trimmed = name.trim()
    val existing = (state.tags as? VcsRepoResult.Ok)?.value.orEmpty().mapTo(HashSet()) { it.tagName }
    val error = when {
        trimmed.isEmpty() -> null
        !isValidGitBranchName(trimmed) -> stringResource("agents.workspace.gitRepo.createTag.invalidName")
        trimmed in existing -> stringResource("agents.workspace.gitRepo.createTag.exists", trimmed)
        else -> null
    }
    val remote = state.tagRemote
    val canCreate = block == null && summary.operation == null && trimmed.isNotEmpty() && error == null
    val close = { writes.createTagRequest = null }
    val create = {
        if (canCreate) {
            close()
            writes.createTag(trimmed, commit.id, message.trim().takeIf { it.isNotEmpty() }, remote.takeIf { isPublishChecked })
        }
    }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(TAG_DIALOG_WIDTH).testTag(GIT_CREATE_TAG_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.createTag.dialogTitle", commit.id.take(GIT_SHORT_ID_LENGTH))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(text = commit.subject, style = AppTextStyles.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                gitCreateTagFields(
                    name = name,
                    onNameChange = { name = it },
                    message = message,
                    onMessageChange = { message = it },
                    error = error,
                    focusRequester = focusRequester,
                    onCreate = create,
                    canCreate = canCreate,
                )
                if (remote != null) {
                    gitCheckboxOption(
                        label = stringResource("agents.workspace.gitRepo.createTag.publish", remote),
                        text = stringResource("agents.workspace.gitRepo.createTag.publishText", remote),
                        isChecked = isPublishChecked,
                        onCheckedChange = { isPublishChecked = it },
                        testTag = GIT_CREATE_TAG_PUBLISH_TEST_TAG,
                    )
                }
            }
        },
        confirmButton = {
            primaryButton(
                onClick = create,
                enabled = canCreate,
                modifier = Modifier.pointerHoverIcon(if (canCreate) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_CREATE_TAG_CONFIRM_TEST_TAG),
            ) { Text(stringResource("action.create")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
    LaunchedEffect(state) { state.loadTags() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

/** The tag name field, which Enter creates from, and the optional message below it, which Ctrl+Enter (⌘↩) creates from. */
@Composable
private fun gitCreateTagFields(
    name: String,
    onNameChange: (String) -> Unit,
    message: String,
    onMessageChange: (String) -> Unit,
    error: String?,
    focusRequester: FocusRequester,
    onCreate: () -> Unit,
    canCreate: Boolean,
) {
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text(stringResource("agents.workspace.gitRepo.createTag.name")) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { text -> { Text(text) } },
        colors = AppColors.outlinedTextFieldColors(),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { event ->
                val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
                if (isEnter && canCreate) onCreate()
                isEnter
            }
            .testTag(GIT_CREATE_TAG_NAME_TEST_TAG),
    )
    OutlinedTextField(
        value = message,
        onValueChange = onMessageChange,
        label = { Text(stringResource("agents.workspace.gitRepo.createTag.message")) },
        supportingText = { Text(stringResource("agents.workspace.gitRepo.createTag.messageHint")) },
        minLines = TAG_MESSAGE_MIN_LINES,
        maxLines = TAG_MESSAGE_MAX_LINES,
        colors = AppColors.outlinedTextFieldColors(),
        modifier = Modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event ->
                val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
                val isCreateKey = isEnter && (event.isCtrlPressed || event.isMetaPressed)
                if (isCreateKey && canCreate) onCreate()
                isCreateKey
            }
            .testTag(GIT_CREATE_TAG_MESSAGE_TEST_TAG),
    )
}
