/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.model.gitSwitchBranchDetail
import io.askimo.ui.agent.git.model.gitSwitchBranches
import io.askimo.ui.agent.git.model.isValidGitBranchName
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents

internal const val GIT_SWITCH_NEW_BRANCH_TEST_TAG = "gitSwitchNewBranch"
internal const val GIT_SWITCH_KEEP_CHANGES_TEST_TAG = "gitSwitchKeepChanges"
internal const val GIT_SWITCH_STASH_TEST_TAG = "gitSwitchStash"
internal const val GIT_NEW_BRANCH_NAME_TEST_TAG = "gitNewBranchName"
internal const val GIT_NEW_BRANCH_CREATE_TEST_TAG = "gitNewBranchCreate"

private const val LOCAL_BRANCH_PREFIX = "refs/heads/"

/** A branch picked while the working tree may have changes; the confirmation asks how to switch to it (§4.7). */
private data class GitSwitchChoice(val target: VcsSwitchTarget, val label: String, val isCountKnown: Boolean)

/**
 * **Switch Branch ▾** (§4.7): a filterable dropdown of the local branches, with their last commit's time and ↑/↓, and
 * of the remote branches that no local branch tracks, which `switch --track` creates. At the bottom, **New branch
 * from `<current>`…** asks for a name. While [GitWriteCoordinator.needsSwitchConfirmation] says so, picking a branch
 * asks whether to keep the changes or stash them first. [block] disables the button and the dialogs' actions (R11).
 */
@Composable
internal fun gitSwitchBranchButton(
    writes: GitWriteCoordinator,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    uncommitted: VcsRepoResult<Int>?,
    block: GitWriteBlock?,
) {
    var choice by remember { mutableStateOf<GitSwitchChoice?>(null) }
    // The commit the new branch starts at, taken when its dialog opens; null while the dialog is closed.
    var newBranchStart by remember { mutableStateOf<String?>(null) }
    val branches = state.branches
    val shouldLoadBranches = writes.isSwitchPickerOpen || newBranchStart != null
    LaunchedEffect(shouldLoadBranches, branches) { if (shouldLoadBranches && branches == null) state.loadBranches() }
    LaunchedEffect(block != null) { if (block != null) writes.isSwitchPickerOpen = false }
    // Hidden while an operation is in progress (§4.2); the dropdown does not open again by itself when it ends.
    DisposableEffect(writes) { onDispose { writes.isSwitchPickerOpen = false } }
    val shown = remember(branches) { if (branches is VcsRepoResult.Ok) VcsRepoResult.Ok(gitSwitchBranches(branches.value)) else branches }
    val current = gitBranchLogLabel(summary)
    Box {
        gitWriteButton(
            label = stringResource(GitWriteAction.SWITCH.labelKey),
            icon = Icons.AutoMirrored.Filled.AltRoute,
            isRunning = writes.running == GitWriteAction.SWITCH,
            block = block,
            hasMenu = true,
            onClick = { writes.isSwitchPickerOpen = true },
        )
        gitBranchPicker(
            expanded = writes.isSwitchPickerOpen,
            branches = shown,
            selectedRef = summary.branch?.let { LOCAL_BRANCH_PREFIX + it },
            detectedRef = null,
            onPick = { branch ->
                writes.isSwitchPickerOpen = false
                if (!branch.isCurrent) {
                    val target = gitSwitchTarget(branch)
                    if (writes.needsSwitchConfirmation(uncommitted)) {
                        choice = GitSwitchChoice(target, branch.ref.shortName, isCountKnown = uncommitted is VcsRepoResult.Ok)
                    } else {
                        writes.switchBranch(target, stashFirst = false)
                    }
                }
            },
            onRetry = state::loadBranches,
            onDismiss = { writes.isSwitchPickerOpen = false },
            branchDetail = ::gitSwitchBranchDetail,
            bottomItems = summary.headOid?.let { head ->
                {
                    AppComponents.menuItem(
                        text = { Text(stringResource("agents.workspace.gitRepo.switch.newBranch", current)) },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        onClick = {
                            writes.isSwitchPickerOpen = false
                            newBranchStart = head
                        },
                        modifier = Modifier.testTag(GIT_SWITCH_NEW_BRANCH_TEST_TAG),
                    )
                }
            },
        )
    }
    choice?.let { picked ->
        gitSwitchConfirmation(
            choice = picked,
            isEnabled = block == null,
            onSwitch = { stashFirst ->
                choice = null
                writes.switchBranch(picked.target, stashFirst)
            },
            onDismiss = { choice = null },
        )
    }
    newBranchStart?.let { start ->
        val localNames = remember(branches) {
            (branches as? VcsRepoResult.Ok)?.value.orEmpty().filterNot { it.isRemote }.mapTo(HashSet()) { it.ref.shortName }
        }
        gitNewBranchDialog(
            from = current,
            localNames = localNames,
            isEnabled = block == null,
            onCreate = { name ->
                newBranchStart = null
                writes.switchBranch(VcsSwitchTarget.New(name, start), stashFirst = false)
            },
            onDismiss = { newBranchStart = null },
        )
    }
}

/** Asks how to switch to [choice] with changes: keep them (git's default, which refuses to overwrite one) or stash them. */
@Composable
private fun gitSwitchConfirmation(choice: GitSwitchChoice, isEnabled: Boolean, onSwitch: (stashFirst: Boolean) -> Unit, onDismiss: () -> Unit) {
    val hoverIcon = if (isEnabled) PointerIcon.Hand else PointerIcon.Default
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("agents.workspace.gitRepo.switch.confirm.title", choice.label)) },
        // Without a count there may be no changes at all, so it does not claim any.
        text = if (choice.isCountKnown) {
            { Text(stringResource("agents.workspace.gitRepo.switch.uncommitted")) }
        } else {
            null
        },
        // The first button is the rightmost one.
        confirmButton = {
            TextButton(
                onClick = { onSwitch(false) },
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(hoverIcon).testTag(GIT_SWITCH_KEEP_CHANGES_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.switch.keepChanges")) }
            TextButton(
                onClick = { onSwitch(true) },
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(hoverIcon).testTag(GIT_SWITCH_STASH_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.switch.stashAndSwitch")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}

/**
 * Asks for the name of a new branch from [from]. The name is trimmed; Create is enabled once it is a valid branch name
 * that is not in [localNames], and Enter creates it too.
 */
@Composable
private fun gitNewBranchDialog(from: String, localNames: Set<String>, isEnabled: Boolean, onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val trimmed = name.trim()
    val error = when {
        trimmed.isEmpty() -> null
        !isValidGitBranchName(trimmed) -> stringResource("agents.workspace.gitRepo.switch.invalidName")
        trimmed in localNames -> stringResource("agents.workspace.gitRepo.switch.exists", trimmed)
        else -> null
    }
    val canCreate = isEnabled && trimmed.isNotEmpty() && error == null
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource("agents.workspace.gitRepo.switch.newBranch.title", from)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource("agents.workspace.gitRepo.switch.branchName")) },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { message -> { Text(message) } },
                colors = AppColors.outlinedTextFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { event ->
                        val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
                        if (isEnter && canCreate) onCreate(trimmed)
                        isEnter
                    }
                    .testTag(GIT_NEW_BRANCH_NAME_TEST_TAG),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(trimmed) },
                enabled = canCreate,
                modifier = Modifier.pointerHoverIcon(if (canCreate) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_NEW_BRANCH_CREATE_TEST_TAG),
            ) { Text(stringResource("action.create")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

/** Where picking [branch] switches to: the local branch itself, or a new one tracking the remote [branch]. */
private fun gitSwitchTarget(branch: VcsBranch): VcsSwitchTarget = if (branch.isRemote) VcsSwitchTarget.Remote(branch.ref.fullName) else VcsSwitchTarget.Local(branch.ref.shortName)
