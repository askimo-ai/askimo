/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.platform.testTag
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.model.isValidGitBranchName
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents

internal const val GIT_SWITCH_NEW_BRANCH_TEST_TAG = "gitSwitchNewBranch"
internal const val GIT_SWITCH_KEEP_CHANGES_TEST_TAG = "gitSwitchKeepChanges"
internal const val GIT_SWITCH_STASH_TEST_TAG = "gitSwitchStash"
internal const val GIT_NEW_BRANCH_NAME_TEST_TAG = "gitNewBranchName"
internal const val GIT_NEW_BRANCH_CREATE_TEST_TAG = "gitNewBranchCreate"

/** A branch picked while the working tree may have changes; the confirmation asks how to switch to it. */
internal data class GitSwitchChoice(val target: VcsSwitchTarget, val label: String, val isCountKnown: Boolean)

/**
 * Switching branches from the Repository dialog's branches. A local branch switches to itself; a remote one
 * creates a local branch that tracks it, with `switch --track`. A commit is checked out with a detached `HEAD`
 * ([checkout]). While [GitWriteCoordinator.mayHaveChanges]
 * says so, switching first asks whether to keep the changes or stash them. New branch asks for a name;
 * [gitSwitchDialogs] shows both questions. Plain class with Compose state, kept by the dialog.
 */
@Stable
internal class GitSwitchFlow(private val writes: GitWriteCoordinator) {
    /** The branch waiting for the confirmation; null while it is closed. */
    var choice by mutableStateOf<GitSwitchChoice?>(null)
        private set

    /** The commit the new branch starts at, taken when its dialog opens; null while the dialog is closed. */
    var newBranchStart by mutableStateOf<String?>(null)
        private set

    /**
     * What the new branch starts from when it is not what is checked out, such as a tag, for the dialog's title; its
     * switch moves `HEAD`, so it asks about the changes first, with this count. Null for New Branch from `HEAD`.
     */
    private var newBranchFrom by mutableStateOf<NewBranchElsewhere?>(null)

    /** The label the New Branch dialog starts from; null when it starts from what is checked out. */
    val newBranchFromLabel: String? get() = newBranchFrom?.label

    private class NewBranchElsewhere(val label: String, val uncommitted: VcsRepoResult<Int>?)

    /** Switches to [branch], asking first when the working tree may have changes; the current branch does nothing. */
    fun switchTo(branch: VcsBranch, uncommitted: VcsRepoResult<Int>?) {
        if (branch.isCurrent) return
        val target = gitSwitchTarget(branch)
        if (writes.mayHaveChanges(uncommitted)) {
            choice = GitSwitchChoice(target, branch.ref.shortName, isCountKnown = uncommitted is VcsRepoResult.Ok)
        } else {
            run(target, stashFirst = false)
        }
    }

    /** Asks for the name of a new branch at [head]. */
    fun startNewBranch(head: String) {
        newBranchStart = head
        newBranchFrom = null
    }

    /**
     * Asks for the name of a new branch at [oid], which [label] names, such as a tag. The switch moves `HEAD` there,
     * so, while the working tree may have changes ([uncommitted]), it then asks how to switch, as [switchTo] does.
     */
    fun startNewBranchAt(oid: String, label: String, uncommitted: VcsRepoResult<Int>?) {
        newBranchStart = oid
        newBranchFrom = NewBranchElsewhere(label, uncommitted)
    }

    fun confirm(stashFirst: Boolean) {
        val picked = choice ?: return
        choice = null
        run(picked.target, stashFirst)
    }

    /**
     * Checks out [commit] with a detached `HEAD`, asking first when the working tree may have changes, as [switchTo]
     * does. A `HEAD` already detached at it does nothing.
     */
    fun checkout(commit: VcsCommit, uncommitted: VcsRepoResult<Int>?) {
        val target = VcsSwitchTarget.Detached(commit.id)
        if (writes.mayHaveChanges(uncommitted)) {
            choice = GitSwitchChoice(target, commit.id.take(GIT_SHORT_ID_LENGTH), isCountKnown = uncommitted is VcsRepoResult.Ok)
        } else {
            run(target, stashFirst = false)
        }
    }

    private fun run(target: VcsSwitchTarget, stashFirst: Boolean) {
        if (target is VcsSwitchTarget.Detached) writes.checkout(target.oid, stashFirst) else writes.switchBranch(target, stashFirst)
    }

    fun create(name: String) {
        val start = newBranchStart ?: return
        val from = newBranchFrom
        newBranchStart = null
        newBranchFrom = null
        val target = VcsSwitchTarget.New(name, start)
        if (from != null && writes.mayHaveChanges(from.uncommitted)) {
            choice = GitSwitchChoice(target, name, isCountKnown = from.uncommitted is VcsRepoResult.Ok)
        } else {
            writes.switchBranch(target, stashFirst = false)
        }
    }

    fun dismiss() {
        choice = null
        newBranchStart = null
        newBranchFrom = null
    }
}

/**
 * The questions of [flow]: how to switch with changes, and the new branch's name, from [summary]'s current branch.
 * [block] disables their actions.
 */
@Composable
internal fun gitSwitchDialogs(flow: GitSwitchFlow, state: AgentGitRepoState, summary: VcsRepoSummary, block: GitWriteBlock?) {
    flow.choice?.let { picked ->
        gitSwitchConfirmation(choice = picked, isEnabled = block == null, onSwitch = flow::confirm, onDismiss = flow::dismiss)
    }
    if (flow.newBranchStart != null) {
        val branches = state.branches
        LaunchedEffect(state) { state.loadBranches() }
        val localNames = remember(branches) {
            (branches as? VcsRepoResult.Ok)?.value.orEmpty().filterNot { it.isRemote }.mapTo(HashSet()) { it.ref.shortName }
        }
        gitNewBranchDialog(
            from = flow.newBranchFromLabel ?: gitBranchLogLabel(summary),
            localNames = localNames,
            isEnabled = block == null,
            onCreate = flow::create,
            onDismiss = flow::dismiss,
        )
    }
}

/** Asks how to switch to [choice] with changes: keep them (git's default, which refuses to overwrite one) or stash them. */
@Composable
private fun gitSwitchConfirmation(choice: GitSwitchChoice, isEnabled: Boolean, onSwitch: (stashFirst: Boolean) -> Unit, onDismiss: () -> Unit) {
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (choice.target is VcsSwitchTarget.Detached) "agents.workspace.gitRepo.checkout.confirm.title" else "agents.workspace.gitRepo.switch.confirm.title", choice.label)) },
        // Without a count there may be no changes at all, so it does not claim any.
        text = if (choice.isCountKnown) {
            { Text(stringResource("agents.workspace.gitRepo.switch.uncommitted")) }
        } else {
            null
        },
        // The first button is the rightmost one.
        confirmButton = {
            primaryButton(
                onClick = { onSwitch(false) },
                enabled = isEnabled,
                modifier = Modifier.testTag(GIT_SWITCH_KEEP_CHANGES_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.switch.keepChanges")) }
            secondaryButton(
                onClick = { onSwitch(true) },
                enabled = isEnabled,
                modifier = Modifier.testTag(GIT_SWITCH_STASH_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.switch.stashAndSwitch")) }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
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
            primaryButton(onClick = { onCreate(trimmed) }, enabled = canCreate, modifier = Modifier.testTag(GIT_NEW_BRANCH_CREATE_TEST_TAG)) {
                Text(stringResource("action.create"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
        },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

/** Where picking [branch] switches to: the local branch itself, or a new one tracking the remote [branch]. */
internal fun gitSwitchTarget(branch: VcsBranch): VcsSwitchTarget = if (branch.isRemote) VcsSwitchTarget.Remote(branch.ref.fullName) else VcsSwitchTarget.Local(branch.ref.shortName)
