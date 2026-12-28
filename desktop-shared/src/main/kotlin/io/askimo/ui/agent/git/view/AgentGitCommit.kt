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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsWorktreeEntry
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText

internal const val GIT_COMMIT_DIALOG_TEST_TAG = "gitCommitDialog"
internal const val GIT_COMMIT_MESSAGE_TEST_TAG = "gitCommitMessage"
internal const val GIT_COMMIT_CONFIRM_TEST_TAG = "gitCommitConfirm"
internal const val GIT_COMMIT_CANCEL_TEST_TAG = "gitCommitCancel"
internal const val GIT_COMMIT_PUSH_TEST_TAG = "gitCommitPush"

/** The tag of a file's row ends with `-<path>`, as in `gitCommitFile-src/Main.kt`. */
internal const val GIT_COMMIT_FILE_TEST_TAG = "gitCommitFile"

private val COMMIT_DIALOG_WIDTH = 560.dp
private val COMMIT_FILES_MAX_HEIGHT = 280.dp
private const val COMMIT_MESSAGE_MIN_LINES = 3
private const val COMMIT_MESSAGE_MAX_LINES = 8

/**
 * **Commit…** (§4.7): opens the Commit dialog, which the menu's Commit… opens too. Unlike Stash's, the dialog stays open
 * while git runs and closes when the commit succeeds; its result shows beside the write actions. A failure also shows
 * in the dialog, whose Run in Terminal passes the command and the title to [onRunInTerminal]. [block] disables the
 * button and the dialog's Commit (R11); the dialog stays open, so a message being typed is not lost.
 */
@Composable
internal fun gitCommitButton(
    writes: GitWriteCoordinator,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    block: GitWriteBlock?,
    onRunInTerminal: (command: String, title: String) -> Unit,
) {
    // Hidden while an operation is in progress (§4.2); the dialog does not open again by itself when it ends.
    DisposableEffect(writes) { onDispose { writes.isCommitDialogOpen = false } }
    gitWriteButton(
        label = stringResource("agents.workspace.git.menu.commit"),
        icon = Icons.Default.Check,
        hue = AppColors.CategoricalHue.GREEN,
        isRunning = writes.running == GitWriteAction.COMMIT,
        block = block,
        onClick = { writes.isCommitDialogOpen = true },
    )
    if (writes.isCommitDialogOpen) gitCommitDialog(writes, state, summary, isEnabled = block == null, onRunInTerminal)
}

/**
 * Commits the checked files with the message (R14). The files are read when the dialog opens and after each summary
 * load, all checked, and a file unchecked stays unchecked. A conflicted file cannot be checked, and a file with staged
 * and unstaged changes says that its working-tree version is committed. Commit, or Ctrl+Enter (⌘↩) in the message,
 * needs a message that is not blank and a checked file. While git runs, the dialog says so, and Cancel stops git
 * instead of closing; a failure shows below the files, and the message and the checks are kept. On a branch, a
 * checkbox pushes after the commit, and Commit reads Commit and Push; the dialog closes once the commit is made, so a
 * push that fails shows beside the write actions.
 */
@Composable
private fun gitCommitDialog(
    writes: GitWriteCoordinator,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    isEnabled: Boolean,
    onRunInTerminal: (command: String, title: String) -> Unit,
) {
    var message by remember { mutableStateOf("") }
    var unchecked by remember { mutableStateOf(emptySet<String>()) }
    // An earlier action's failure belongs beside the write actions, not here.
    var hasCommitted by remember { mutableStateOf(false) }
    var loads by remember { mutableIntStateOf(0) }
    val files by produceState<VcsRepoResult<List<VcsWorktreeEntry>>?>(initialValue = null, loads, state.summaryVersion) {
        // A reload keeps the files until the new list arrives, so the rows do not jump.
        if (value !is VcsRepoResult.Ok) value = null
        value = state.loadWorktree()
    }
    val isRunning = writes.running == GitWriteAction.COMMIT
    val checked = (files as? VcsRepoResult.Ok)?.value.orEmpty().filter { it.isCommittable && it.path !in unchecked }
    val canCommit = isEnabled && message.isNotBlank() && checked.isNotEmpty()
    // The branch's upstream, or the one the push sets; null on a detached HEAD, which has no branch to push.
    val pushTarget = summary.branch?.let { summary.upstream?.shortName ?: "origin/$it" }
    val shouldPush = pushTarget != null && writes.shouldPushAfterCommit
    val commit = {
        if (canCommit) {
            hasCommitted = true
            writes.commit(
                message,
                paths = checked.flatMap { it.commitPaths },
                addFirst = checked.filter { it.status == VcsFileStatus.UNTRACKED }.map { it.path },
                shouldPush = shouldPush,
            )
        }
    }
    val close = { writes.isCommitDialogOpen = false }
    val focusRequester = remember { FocusRequester() }
    AppComponents.alertDialog(
        // While git runs, only Cancel ends it, so a running commit always has a way to stop it.
        onDismissRequest = { if (!isRunning) close() },
        onCloseRequest = close.takeUnless { isRunning },
        modifier = Modifier.width(COMMIT_DIALOG_WIDTH).testTag(GIT_COMMIT_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.commit.title", gitBranchLogLabel(summary))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                gitCommitMessageField(
                    message = message,
                    onMessageChange = { message = it },
                    isReadOnly = isRunning,
                    focusRequester = focusRequester,
                    onCommitKey = commit,
                )
                HorizontalDivider()
                gitCommitFiles(
                    files = files,
                    unchecked = unchecked,
                    isEnabled = !isRunning,
                    onCheckedChange = { path, isChecked -> unchecked = unchecked.withChecked(path, isChecked) },
                    onRetry = { loads++ },
                )
                if (pushTarget != null) {
                    gitCommitPushRow(
                        target = pushTarget,
                        isChecked = writes.shouldPushAfterCommit,
                        isEnabled = !isRunning,
                        onCheckedChange = { writes.shouldPushAfterCommit = it },
                    )
                }
                gitCommitStatus(writes, hasCommitted, onRunInTerminal)
            }
        },
        confirmButton = {
            primaryButton(onClick = commit, enabled = canCommit, modifier = Modifier.testTag(GIT_COMMIT_CONFIRM_TEST_TAG)) {
                Text(stringResource(if (shouldPush) "agents.workspace.gitRepo.commit.commitAndPush" else "agents.workspace.gitRepo.commit.commit"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = { if (isRunning) writes.cancel() else close() }, modifier = Modifier.testTag(GIT_COMMIT_CANCEL_TEST_TAG)) {
                Text(stringResource("action.cancel"))
            }
        },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

/** The message: Enter adds a line, and Ctrl+Enter (⌘↩) calls [onCommitKey] instead. */
@Composable
private fun gitCommitMessageField(
    message: String,
    onMessageChange: (String) -> Unit,
    isReadOnly: Boolean,
    focusRequester: FocusRequester,
    onCommitKey: () -> Unit,
) {
    OutlinedTextField(
        value = message,
        onValueChange = onMessageChange,
        label = { Text(stringResource("agents.workspace.gitRepo.commit.message")) },
        readOnly = isReadOnly,
        minLines = COMMIT_MESSAGE_MIN_LINES,
        maxLines = COMMIT_MESSAGE_MAX_LINES,
        colors = AppColors.outlinedTextFieldColors(),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { event ->
                val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
                val isCommitKey = isEnter && (event.isCtrlPressed || event.isMetaPressed)
                if (isCommitKey) onCommitKey()
                isCommitKey
            }
            .testTag(GIT_COMMIT_MESSAGE_TEST_TAG),
    )
}

/**
 * While git runs, that it runs and what `git add`, `git commit`, `git push` and the hooks printed so far; once this
 * dialog has committed, why the commit failed or was canceled.
 */
@Composable
private fun gitCommitStatus(writes: GitWriteCoordinator, hasCommitted: Boolean, onRunInTerminal: (command: String, title: String) -> Unit) {
    val failure = writes.failure
    if (writes.running == GitWriteAction.COMMIT) {
        val note = if (writes.isPushing) "agents.workspace.gitRepo.commit.pushing" else "agents.workspace.gitRepo.commit.running"
        gitCommitNote(stringResource(note), isLoading = true)
        if (writes.output.isNotEmpty()) gitWriteOutput(writes.output)
    } else if (hasCommitted && failure != null) {
        gitWriteFailurePanel(failure, onRunInTerminal, onDismiss = writes::dismissFailure)
    }
}

/** Push after the commit, to [target]: the branch's upstream, or `origin/<branch>`, which the push sets as it. */
@Composable
private fun gitCommitPushRow(target: String, isChecked: Boolean, isEnabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = isChecked, enabled = isEnabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(vertical = Spacing.micro)
            .testTag(GIT_COMMIT_PUSH_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Checkbox(checked = isChecked, onCheckedChange = null, enabled = isEnabled)
        overflowTooltipText(
            text = stringResource("agents.workspace.gitRepo.commit.push", target),
            style = AppTextStyles.body,
            modifier = Modifier.weight(1f),
        )
    }
}

/** The files: loading, why they could not be read (with Try Again), or a row per file, scrolling past a few. */
@Composable
private fun gitCommitFiles(
    files: VcsRepoResult<List<VcsWorktreeEntry>>?,
    unchecked: Set<String>,
    isEnabled: Boolean,
    onCheckedChange: (path: String, isChecked: Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    when (files) {
        null -> gitCommitNote(stringResource("agents.workspace.gitRepo.commit.loading"), isLoading = true)

        is VcsRepoResult.Failed -> {
            gitCommitNote(stringResource("agents.workspace.gitRepo.failed", files.message))
            TextButton(onClick = onRetry, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.retry")) }
        }

        VcsRepoResult.Unavailable -> gitCommitNote(stringResource("agents.workspace.gitRepo.unavailable"))

        is VcsRepoResult.Ok -> if (files.value.isEmpty()) {
            gitCommitNote(stringResource("agents.workspace.gitRepo.empty.changes"))
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = COMMIT_FILES_MAX_HEIGHT)) {
                items(files.value, key = { it.path }) { entry ->
                    gitCommitFileRow(
                        entry = entry,
                        isChecked = entry.isCommittable && entry.path !in unchecked,
                        isEnabled = isEnabled && entry.isCommittable,
                        onCheckedChange = { onCheckedChange(entry.path, it) },
                    )
                }
            }
        }
    }
}

/** A file: its checkbox, its status, its path (both paths of a rename), and the partly staged note when it applies. */
@Composable
private fun gitCommitFileRow(entry: VcsWorktreeEntry, isChecked: Boolean, isEnabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = isChecked, enabled = isEnabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(vertical = Spacing.micro)
            .testTag("$GIT_COMMIT_FILE_TEST_TAG-${entry.path}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Checkbox(checked = isChecked, onCheckedChange = null, enabled = isEnabled)
        workspaceGitStatusBadge(entry.status)
        Column(modifier = Modifier.weight(1f)) {
            overflowTooltipText(text = entry.shownPath, style = AppTextStyles.body, overflow = TextOverflow.MiddleEllipsis)
            if (entry.isPartlyStaged) {
                Text(
                    text = stringResource("agents.workspace.gitRepo.commit.partlyStaged"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun gitCommitNote(text: String, isLoading: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        if (isLoading) AppComponents.loadingSpinner(size = 14.dp)
        Text(text = text, style = AppTextStyles.bodySecondary)
    }
}

/** These unchecked paths once [path] is checked, or unchecked. */
private fun Set<String>.withChecked(path: String, isChecked: Boolean): Set<String> = if (isChecked) this - path else this + path

/** A conflicted file is committed once its conflict is resolved and staged, which the dialog does not do. */
private val VcsWorktreeEntry.isCommittable: Boolean
    get() = status != VcsFileStatus.CONFLICTED

/** Staged and unstaged changes in a tracked file: the commit takes the working-tree version (R14). */
private val VcsWorktreeEntry.isPartlyStaged: Boolean
    get() = isCommittable && status != VcsFileStatus.UNTRACKED && index != UNCHANGED_STATUS && worktree != UNCHANGED_STATUS

/**
 * The paths that commit [this] whole: a rename's old path too, since without it the old path's deletion would stay
 * staged. A copy keeps its source, a file of its own, so only its new path.
 */
private val VcsWorktreeEntry.commitPaths: List<String>
    get() = listOfNotNull(previousPath?.takeIf { index == 'R' || worktree == 'R' }, path)

/** The path, with a `/` after a folder, and after its old path for a rename or copy, as in the Changes view. */
private val VcsWorktreeEntry.shownPath: String
    get() {
        val shown = if (isDirectory) "$path/" else path
        val isMoved = index == 'R' || index == 'C' || worktree == 'R' || worktree == 'C'
        return previousPath?.takeIf { isMoved }?.let { "$it → $shown" } ?: shown
    }

/** The porcelain status letter of a side without changes. */
private const val UNCHANGED_STATUS = '.'
