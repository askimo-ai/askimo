/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.time.Instant

internal const val GIT_STASH_DIALOG_TEST_TAG = "gitStashDialog"
internal const val GIT_STASH_MESSAGE_TEST_TAG = "gitStashMessage"
internal const val GIT_STASH_UNTRACKED_TEST_TAG = "gitStashUntracked"
internal const val GIT_STASH_PUSH_TEST_TAG = "gitStashPush"

/** The tags of a stash's row buttons end with `-<index>`, as in `gitStashPop-1`. */
internal const val GIT_STASH_APPLY_TEST_TAG = "gitStashApply"
internal const val GIT_STASH_POP_TEST_TAG = "gitStashPop"
internal const val GIT_STASH_DROP_TEST_TAG = "gitStashDrop"
internal const val GIT_STASH_DROP_CONFIRM_TEST_TAG = "gitStashDropConfirm"

private val STASH_ACTIONS = setOf(GitWriteAction.STASH, GitWriteAction.APPLY_STASH, GitWriteAction.POP_STASH, GitWriteAction.DROP_STASH)

private val STASH_DIALOG_WIDTH = 520.dp
private val STASH_LIST_MAX_HEIGHT = 240.dp

/**
 * **Stash…** (§4.7): opens the Stash dialog, which the menu's Stash Changes… opens too. A command closes the dialog,
 * and its result shows beside the write actions. [block] disables the button and the dialog's commands (R11); the
 * dialog stays open, so a message being typed is not lost.
 */
@Composable
internal fun gitStashButton(writes: GitWriteCoordinator, state: AgentGitRepoState, block: GitWriteBlock?) {
    // Hidden while an operation is in progress (§4.2); the dialog does not open again by itself when it ends.
    DisposableEffect(writes) { onDispose { writes.isStashDialogOpen = false } }
    gitWriteButton(
        label = stringResource("agents.workspace.gitRepo.stash.action"),
        icon = Icons.Default.Inventory2,
        hue = AppColors.CategoricalHue.OLIVE,
        isRunning = writes.running in STASH_ACTIONS,
        block = block,
        onClick = { writes.isStashDialogOpen = true },
    )
    if (writes.isStashDialogOpen) {
        gitStashDialog(
            state = state,
            isEnabled = block == null,
            onCommand = { command ->
                writes.isStashDialogOpen = false
                writes.stash(command)
            },
            onDismiss = { writes.isStashDialogOpen = false },
        )
    }
}

/**
 * Stashes the uncommitted changes, with an optional message and the untracked files unless unchecked; Enter in the
 * message stashes too. Below, the stash list, newest first, read each time the dialog opens, to apply, pop or drop a
 * stash. Drop asks first, in a dialog over this one.
 */
@Composable
private fun gitStashDialog(state: AgentGitRepoState, isEnabled: Boolean, onCommand: (VcsStashCommand) -> Unit, onDismiss: () -> Unit) {
    var message by remember { mutableStateOf("") }
    var isIncludingUntracked by remember { mutableStateOf(true) }
    var dropping by remember { mutableStateOf<VcsStash?>(null) }
    var loads by remember { mutableIntStateOf(0) }
    val stashes by produceState<VcsRepoResult<List<VcsStash>>?>(initialValue = null, loads) {
        value = null
        value = state.loadStashes()
    }
    val focusRequester = remember { FocusRequester() }
    val push = { onCommand(VcsStashCommand.Push(message.trim().ifEmpty { null }, isIncludingUntracked)) }
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(STASH_DIALOG_WIDTH).testTag(GIT_STASH_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.stash.title")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    label = { Text(stringResource("agents.workspace.gitRepo.stash.message")) },
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
                            if (isEnter && isEnabled) push()
                            isEnter
                        }
                        .testTag(GIT_STASH_MESSAGE_TEST_TAG),
                )
                Row(
                    modifier = Modifier
                        .toggleable(value = isIncludingUntracked, role = Role.Checkbox, onValueChange = { isIncludingUntracked = it })
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag(GIT_STASH_UNTRACKED_TEST_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = isIncludingUntracked, onCheckedChange = null)
                    Text(text = stringResource("agents.workspace.gitRepo.stash.includeUntracked"), style = AppTextStyles.body)
                }
                HorizontalDivider()
                gitStashList(stashes, isEnabled, onCommand, onDrop = { dropping = it }, onRetry = { loads++ })
            }
        },
        confirmButton = {
            TextButton(
                onClick = push,
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_STASH_PUSH_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.stash.push")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.close")) }
        },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    dropping?.let { stash ->
        gitStashDropConfirmation(stash, isEnabled, onDrop = { onCommand(VcsStashCommand.Drop(stash)) }, onDismiss = { dropping = null })
    }
}

/** The stash list: loading, why it could not be read (with Try Again), or the stashes, scrolling past a few. */
@Composable
private fun gitStashList(
    stashes: VcsRepoResult<List<VcsStash>>?,
    isEnabled: Boolean,
    onCommand: (VcsStashCommand) -> Unit,
    onDrop: (VcsStash) -> Unit,
    onRetry: () -> Unit,
) {
    when (stashes) {
        null -> gitStashListMessage(stringResource("agents.workspace.gitRepo.stash.loading"), isLoading = true)

        is VcsRepoResult.Failed -> {
            gitStashListMessage(stringResource("agents.workspace.gitRepo.failed", stashes.message))
            TextButton(onClick = onRetry, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.retry")) }
        }

        VcsRepoResult.Unavailable -> gitStashListMessage(stringResource("agents.workspace.gitRepo.unavailable"))

        is VcsRepoResult.Ok -> if (stashes.value.isEmpty()) {
            gitStashListMessage(stringResource("agents.workspace.gitRepo.stash.empty"))
        } else {
            Text(
                text = stringResource("agents.workspace.gitRepo.stashes", stashes.value.size.toString()),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = STASH_LIST_MAX_HEIGHT).verticalScroll(rememberScrollState())) {
                stashes.value.forEach { stash -> gitStashRow(stash, isEnabled, onCommand, onDrop) }
            }
        }
    }
}

@Composable
private fun gitStashListMessage(text: String, isLoading: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        if (isLoading) AppComponents.loadingSpinner(size = 14.dp)
        Text(text = text, style = AppTextStyles.bodySecondary)
    }
}

/** A stash: its message (whole in the tooltip), its name and time, and Apply, Pop and Drop. */
@Composable
private fun gitStashRow(stash: VcsStash, isEnabled: Boolean, onCommand: (VcsStashCommand) -> Unit, onDrop: (VcsStash) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            themedTooltip(text = stash.message) {
                Text(text = stash.message, style = AppTextStyles.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(text = gitStashDetail(stash), style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        gitStashCommandButtons(stash, isEnabled, onCommand, onDrop)
    }
}

/** Apply, Pop and Drop for [stash], side by side; Drop calls [onDrop], which asks first. */
@Composable
internal fun gitStashCommandButtons(stash: VcsStash, isEnabled: Boolean, onCommand: (VcsStashCommand) -> Unit, onDrop: (VcsStash) -> Unit) {
    gitStashRowButton(
        label = stringResource("agents.workspace.gitRepo.stash.apply"),
        tooltip = stringResource("agents.workspace.gitRepo.stash.apply.tooltip"),
        testTag = "$GIT_STASH_APPLY_TEST_TAG-${stash.index}",
        isEnabled = isEnabled,
        onClick = { onCommand(VcsStashCommand.Apply(stash)) },
    )
    gitStashRowButton(
        label = stringResource("agents.workspace.gitRepo.stash.pop"),
        tooltip = stringResource("agents.workspace.gitRepo.stash.pop.tooltip"),
        testTag = "$GIT_STASH_POP_TEST_TAG-${stash.index}",
        isEnabled = isEnabled,
        onClick = { onCommand(VcsStashCommand.Pop(stash)) },
    )
    gitStashRowButton(
        label = stringResource("agents.workspace.gitRepo.stash.drop"),
        tooltip = stringResource("agents.workspace.gitRepo.stash.drop.tooltip"),
        testTag = "$GIT_STASH_DROP_TEST_TAG-${stash.index}",
        isEnabled = isEnabled,
        onClick = { onDrop(stash) },
    )
}

@Composable
private fun gitStashRowButton(label: String, tooltip: String, testTag: String, isEnabled: Boolean, onClick: () -> Unit) {
    themedTooltip(text = tooltip) {
        TextButton(
            onClick = onClick,
            enabled = isEnabled,
            modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(testTag),
        ) { Text(label) }
    }
}

/** Asks before [stash] is dropped, with its message, since its changes go with it. */
@Composable
internal fun gitStashDropConfirmation(stash: VcsStash, isEnabled: Boolean, onDrop: () -> Unit, onDismiss: () -> Unit) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("agents.workspace.gitRepo.stash.drop.confirm", gitStashName(stash))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(text = stash.message, style = AppTextStyles.body)
                Text(text = stringResource("agents.workspace.gitRepo.stash.drop.text"), style = AppTextStyles.body)
            }
        },
        confirmButton = {
            dangerButton(
                onClick = onDrop,
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_STASH_DROP_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.stash.drop")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}

/** "stash@{1} · 2026-01-05 14:03": the name git and a terminal take, and when the stash was made. */
internal fun gitStashDetail(stash: VcsStash): String {
    val time = stash.time.takeIf { it > 0 }?.let { historyDateTimeFormat.format(Instant.ofEpochSecond(it)) }
    return listOfNotNull(gitStashName(stash), time).joinToString(" · ")
}

internal fun gitStashName(stash: VcsStash): String = "stash@{${stash.index}}"
