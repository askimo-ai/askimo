/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.action.GitWriteFailure
import io.askimo.ui.agent.git.action.GitWriteSuccess
import io.askimo.ui.agent.git.model.GIT_REMOTE_REF_PREFIX
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.components.warningIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip

/**
 * The write actions in the Repository dialog's header (Fetch, Pull, Push, Stash and Commit: the remote actions, then
 * the local ones), disabled with the reason in a tooltip while [GitWriteCoordinator.blockFor] gives one, and the
 * result of the last one. The branches column switches branches. The caller hides them while an operation is in
 * progress. The Commit dialog shows a failure itself, and passes Run in Terminal's command and title to
 * [onRunInTerminal].
 */
@Composable
internal fun gitRepoWriteActions(
    writes: GitWriteCoordinator,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    isAgentRunning: Boolean,
    onRunInTerminal: (command: String, title: String) -> Unit,
) {
    val block = writes.blockFor(isAgentRunning)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        gitWriteButton(
            label = stringResource(GitWriteAction.FETCH.labelKey),
            icon = Icons.Default.CloudDownload,
            hue = AppColors.CategoricalHue.INDIGO,
            isRunning = writes.running == GitWriteAction.FETCH,
            block = block,
            onClick = { writes.fetch() },
        )
        gitPullButton(writes, state, summary, block)
        gitPushButton(writes, summary, block)
        gitStashButton(writes, state, block)
        gitCommitButton(writes, state, summary, block, onRunInTerminal)
        writes.done?.let { gitWriteDoneCaption(it, summary) }
    }
}

/**
 * What the last write action did, with git's own report, such as the branches a fetch updated or the output of a
 * commit's hooks, in its tooltip. Amber when git kept the put-aside changes in the stash list ([GitWriteSuccess.hasStashConflict]).
 */
@Composable
internal fun gitWriteDoneCaption(success: GitWriteSuccess, summary: VcsRepoSummary) {
    themedTooltip(text = success.message.orEmpty()) {
        Text(
            text = gitWriteDoneText(success, summary),
            style = AppTextStyles.caption,
            color = if (success.hasStashConflict) {
                AppColors.categoricalColors(AppColors.CategoricalHue.AMBER).fill
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.testTag(GIT_WRITE_DONE_TEST_TAG),
        )
    }
}

/**
 * A rebase that stopped at a conflict: an amber caption with what to do next, and git's output in its tooltip.
 * The banner's steps go on from there.
 */
@Composable
internal fun gitWriteStoppedCaption(failure: GitWriteFailure.Stopped) {
    val output = failure.output.ifEmpty { listOf(failure.message) }.joinToString("\n")
    themedTooltip(text = output) {
        Row(
            modifier = Modifier.testTag(GIT_WRITE_STOPPED_TEST_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            warningIcon(size = 16.dp)
            Text(
                text = gitWriteStoppedText(failure),
                style = AppTextStyles.body,
                color = AppColors.categoricalColors(AppColors.CategoricalHue.AMBER).fill,
            )
        }
    }
}

@Composable
private fun gitWriteStoppedText(failure: GitWriteFailure.Stopped): String {
    if (failure.operation == VcsRepoOperation.CHERRY_PICK) return stringResource("agents.workspace.gitRepo.cherryPick.stopped")
    if (failure.operation == VcsRepoOperation.REVERT) return stringResource("agents.workspace.gitRepo.revert.stopped")
    val step = failure.step
    val total = failure.total
    return if (step != null && total != null) {
        stringResource("agents.workspace.gitRepo.rebase.stopped", step.toString(), total.toString())
    } else {
        stringResource("agents.workspace.gitRepo.rebase.stoppedNoStep")
    }
}

/**
 * A write button whose icon has the action's [hue]; the label keeps the button's primary color. While [isRunning], a
 * spinner in the same hue replaces the icon and the tooltip gives no reason. It is disabled, and gray, while [block]
 * or the action's own [disabledReason] applies; the tooltip gives that reason, else [tooltip].
 */
@Composable
internal fun gitWriteButton(
    label: String,
    icon: ImageVector,
    hue: AppColors.CategoricalHue,
    isRunning: Boolean,
    block: GitWriteBlock?,
    onClick: () -> Unit,
    disabledReason: String? = null,
    tooltip: String? = null,
    testTag: String? = null,
) {
    val isEnabled = block == null && disabledReason == null
    val text = when {
        isRunning -> null
        block != null -> stringResource(block.messageKey)
        else -> disabledReason ?: tooltip
    }
    val accent = AppColors.categoricalColors(hue).fill
    themedTooltip(text = text.orEmpty()) {
        TextButton(
            onClick = onClick,
            enabled = isEnabled,
            modifier = Modifier
                .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        ) {
            if (isRunning) {
                AppComponents.loadingSpinner(size = 16.dp, color = accent)
            } else {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (isEnabled) accent else LocalContentColor.current,
                )
            }
            Spacer(modifier = Modifier.width(Spacing.small))
            Text(label)
        }
    }
}

/**
 * Whether Push can run, besides the [GitWriteBlock] that disables every write: on a branch with a commit, and with
 * commits to push or no upstream yet.
 */
internal fun gitCanPush(summary: VcsRepoSummary): Boolean = summary.branch != null && summary.headOid != null && (summary.upstream == null || summary.aheadOfUpstream != 0)

/**
 * **Push**: pushes the branch to its upstream, or publishes it on `origin` and tracks it. Disabled with the
 * reason on a detached `HEAD`, before the first commit, or with nothing to push (↑0, as of the last fetch); else the
 * tooltip says where it pushes. No Cancel, like Fetch. It also shows the Push dialog the branch menu opens.
 */
@Composable
private fun gitPushButton(writes: GitWriteCoordinator, summary: VcsRepoSummary, block: GitWriteBlock?) {
    val branch = summary.branch
    val upstream = summary.upstream?.shortName
    val reason = when {
        branch == null -> stringResource("agents.workspace.gitRepo.push.detached")
        summary.headOid == null -> stringResource("agents.workspace.gitRepo.noCommits")
        upstream != null && summary.aheadOfUpstream == 0 -> stringResource("agents.workspace.gitRepo.push.upToDate", branch, upstream)
        else -> null
    }
    val tooltip = when {
        branch == null -> null
        upstream == null -> stringResource("agents.workspace.gitRepo.push.publish", branch)
        else -> stringResource("agents.workspace.gitRepo.push.tooltip", summary.aheadOfUpstream?.toString() ?: "?", upstream)
    }
    gitWriteButton(
        label = stringResource("agents.workspace.git.menu.push"),
        icon = Icons.Default.Upload,
        hue = AppColors.CategoricalHue.GREEN,
        isRunning = writes.running == GitWriteAction.PUSH,
        block = block,
        onClick = { writes.push() },
        disabledReason = reason,
        tooltip = tooltip,
    )
    // The branch menu's Push… opens the dialog; like Pull's, it closes while an operation hides this button.
    DisposableEffect(writes) { onDispose { writes.isPushDialogOpen = false } }
    if (writes.isPushDialogOpen && branch != null && summary.headOid != null) {
        gitPushDialog(writes, summary, branch, isEnabled = block == null)
    }
}

/** The done text of Switch ("Switched to main") and Checkout ("Checked out abc1234 (detached HEAD)"), after a stash or not. */
@Composable
private fun gitSwitchDoneText(success: GitWriteSuccess, summary: VcsRepoSummary): String {
    val isCheckout = success.action == GitWriteAction.CHECKOUT
    val target = if (isCheckout) success.commit.orEmpty() else gitBranchLogLabel(summary)
    val key = when {
        isCheckout && success.hasStashedChanges -> "agents.workspace.gitRepo.checkout.doneStashed"
        isCheckout -> "agents.workspace.gitRepo.checkout.done"
        success.hasStashedChanges -> "agents.workspace.gitRepo.switch.doneStashed"
        else -> "agents.workspace.gitRepo.switch.done"
    }
    return stringResource(key, target)
}

/**
 * Fetch: "Fetched · ↓3", how far the branch is now behind its upstream, or without one, behind a remote base.
 * Pull: "Pulled from origin/main", with "and restored your changes" after a stash, or "Already up to date with
 * origin/main" when `HEAD` did not move.
 * Switch: "Switched to main", the branch the reloaded summary shows, or `HEAD`'s short id when it is detached.
 * Checkout: "Checked out abc1234 (detached HEAD)", with "Stashed changes and" before it after a stash.
 * The stash actions say what happened to the stash. Commit: "Committed to main", named like Switch. Push: "Pushed to
 * origin/main", the upstream the reloaded summary shows; after a commit, "Committed and pushed to origin/main". Delete
 * Branch: "Deleted topic and origin/topic", or the one it deleted. Cherry-pick: "Cherry-picked abc1234 onto main", or,
 * without committing, that the commit's changes are in the working tree. Revert: "Reverted abc1234 on main", or,
 * without committing, that the commit's changes are undone in the working tree. Reset: "Reset main to abc1234. It was at
 * def5678.", which names the tip the branch left so that it can be found again.
 */
@Composable
private fun gitWriteDoneText(success: GitWriteSuccess, summary: VcsRepoSummary): String = when (success.action) {
    GitWriteAction.SWITCH, GitWriteAction.CHECKOUT -> gitSwitchDoneText(success, summary)

    GitWriteAction.FETCH -> gitFetchDoneText(summary)

    GitWriteAction.PULL -> gitPullDoneText(success, summary)

    GitWriteAction.STASH -> stringResource("agents.workspace.gitRepo.stash.done")

    GitWriteAction.APPLY_STASH -> stringResource("agents.workspace.gitRepo.stash.applied")

    GitWriteAction.POP_STASH -> stringResource("agents.workspace.gitRepo.stash.popped")

    GitWriteAction.DROP_STASH -> stringResource("agents.workspace.gitRepo.stash.dropped")

    GitWriteAction.COMMIT -> stringResource("agents.workspace.gitRepo.commit.done", gitBranchLogLabel(summary))

    GitWriteAction.PUSH -> {
        val upstream = summary.upstream?.shortName ?: gitBranchLogLabel(summary)
        stringResource(if (success.hasCommitted) "agents.workspace.gitRepo.commit.pushed" else "agents.workspace.gitRepo.push.done", upstream)
    }

    GitWriteAction.FORCE_PUSH -> stringResource("agents.workspace.gitRepo.push.forceDone", summary.upstream?.shortName ?: gitBranchLogLabel(summary))

    GitWriteAction.REBASE -> gitRebaseDoneText(success, summary)

    GitWriteAction.CHERRY_PICK -> {
        val commit = success.commit.orEmpty()
        if (success.isUncommitted) {
            stringResource("agents.workspace.gitRepo.cherryPick.doneNoCommit", commit)
        } else {
            stringResource("agents.workspace.gitRepo.cherryPick.done", commit, success.branch ?: gitBranchLogLabel(summary))
        }
    }

    GitWriteAction.REVERT -> {
        val commit = success.commit.orEmpty()
        if (success.isUncommitted) {
            stringResource("agents.workspace.gitRepo.revert.doneNoCommit", commit)
        } else {
            stringResource("agents.workspace.gitRepo.revert.done", commit, success.branch ?: gitBranchLogLabel(summary))
        }
    }

    GitWriteAction.RESET -> gitResetDoneText(success, summary)

    GitWriteAction.CONTINUE, GitWriteAction.SKIP -> gitOperationStepDoneText(success, summary)

    GitWriteAction.ABORT -> gitOperationAbortedText(success, summary)

    GitWriteAction.MARK_RESOLVED -> stringResource("agents.workspace.gitRepo.markResolved.done", success.path.orEmpty())

    GitWriteAction.DISCARD -> stringResource("agents.workspace.gitRepo.discard.done", success.path.orEmpty())

    GitWriteAction.REMOVE -> stringResource("agents.workspace.gitRepo.remove.done", success.path.orEmpty())

    GitWriteAction.DELETE_BRANCH -> {
        val local = success.branch
        val remote = success.remoteBranch
        if (local != null && remote != null) {
            stringResource("agents.workspace.gitRepo.deleteBranch.doneBoth", local, remote)
        } else {
            stringResource("agents.workspace.gitRepo.deleteBranch.done", local ?: remote.orEmpty())
        }
    }

    GitWriteAction.PUSH_TAG -> stringResource("agents.workspace.gitRepo.pushTag.done", success.tag.orEmpty(), success.remote.orEmpty())

    GitWriteAction.RENAME_BRANCH -> stringResource("agents.workspace.gitRepo.renameBranch.done", success.previous.orEmpty(), success.branch.orEmpty())

    GitWriteAction.DELETE_TAG -> gitDeleteTagDoneText(success)

    GitWriteAction.CREATE_TAG -> gitCreateTagDoneText(success)
}

@Composable
private fun gitFetchDoneText(summary: VcsRepoSummary): String {
    val behind = if (summary.upstream != null) {
        summary.behindUpstream
    } else {
        summary.target?.takeIf { it.ref.fullName.startsWith(GIT_REMOTE_REF_PREFIX) }?.behind
    }
    return if (behind != null) {
        stringResource("agents.workspace.gitRepo.fetch.done", behind.toString())
    } else {
        stringResource("agents.workspace.gitRepo.fetch.doneNoCount")
    }
}

@Composable
private fun gitPullDoneText(success: GitWriteSuccess, summary: VcsRepoSummary): String {
    val upstream = summary.upstream?.shortName ?: gitBranchLogLabel(summary)
    return when {
        success.hasStashConflict -> stringResource("agents.workspace.gitRepo.pull.stashConflict", upstream)
        success.isUpToDate -> stringResource("agents.workspace.gitRepo.pull.upToDate", upstream)
        success.hasStashedChanges -> stringResource("agents.workspace.gitRepo.pull.doneRestored", upstream)
        else -> stringResource("agents.workspace.gitRepo.pull.done", upstream)
    }
}

@Composable
private fun gitRebaseDoneText(success: GitWriteSuccess, summary: VcsRepoSummary): String {
    val branch = success.branch ?: gitBranchLogLabel(summary)
    val onto = success.onto.orEmpty()
    return when {
        success.hasStashConflict -> stringResource("agents.workspace.gitRepo.rebase.stashConflict")
        success.isUpToDate -> stringResource("agents.workspace.gitRepo.rebase.upToDate", branch, onto)
        else -> stringResource("agents.workspace.gitRepo.rebase.done", branch, onto)
    }
}

/** Reset's caption: the branch and the commit it stands at now, and the tip it left when that is known. */
@Composable
private fun gitResetDoneText(success: GitWriteSuccess, summary: VcsRepoSummary): String {
    val branch = success.branch ?: gitBranchLogLabel(summary)
    val commit = success.commit.orEmpty()
    val previous = success.previous
    return if (previous == null) {
        stringResource("agents.workspace.gitRepo.reset.done", branch, commit)
    } else {
        stringResource("agents.workspace.gitRepo.reset.doneWas", branch, commit, previous)
    }
}

/** Create Tag's caption: the tag created, and the remote it was published to when it was. */
@Composable
private fun gitCreateTagDoneText(success: GitWriteSuccess): String {
    val tag = success.tag.orEmpty()
    val remote = success.remote
    return if (remote == null) {
        stringResource("agents.workspace.gitRepo.createTag.done", tag)
    } else {
        stringResource("agents.workspace.gitRepo.createTag.doneAndPublished", tag, remote)
    }
}

/** Delete Tag's caption: the local tag, the remote one, or both. */
@Composable
private fun gitDeleteTagDoneText(success: GitWriteSuccess): String {
    val tag = success.tag.orEmpty()
    val remote = success.remote
    return when {
        remote == null -> stringResource("agents.workspace.gitRepo.deleteTag.done", tag)
        success.hasDeletedRemote -> stringResource("agents.workspace.gitRepo.deleteTag.doneBoth", tag, remote)
        else -> stringResource("agents.workspace.gitRepo.deleteTag.doneRemote", tag, remote)
    }
}

/** Abort that git finished: "Rebase aborted. main is back where it was.", or the same for a merge, a cherry-pick or a revert. */
@Composable
private fun gitOperationAbortedText(success: GitWriteSuccess, summary: VcsRepoSummary): String {
    val branch = success.branch ?: gitBranchLogLabel(summary)
    return when {
        success.hasStashConflict -> stringResource("agents.workspace.gitRepo.operation.abortedStashConflict")
        success.operation == VcsRepoOperation.MERGE -> stringResource("agents.workspace.gitRepo.operation.merge.aborted", branch)
        success.operation == VcsRepoOperation.CHERRY_PICK -> stringResource("agents.workspace.gitRepo.operation.cherryPick.aborted", branch)
        success.operation == VcsRepoOperation.REVERT -> stringResource("agents.workspace.gitRepo.operation.revert.aborted", branch)
        else -> stringResource("agents.workspace.gitRepo.operation.rebase.aborted", branch)
    }
}

/**
 * Continue or Skip that git finished: "Rebase finished", "Merge finished", "Cherry-pick finished" or "Revert finished"
 * once the operation has ended, else, when it goes on (an interactive rebase's next `edit`), "Continued" or "Skipped the
 * commit". Skipping the commit a cherry-pick or a revert stopped at says so too, as it has no other commit to go on
 * with.
 */
@Composable
private fun gitOperationStepDoneText(success: GitWriteSuccess, summary: VcsRepoSummary): String = when {
    success.hasStashConflict -> stringResource("agents.workspace.gitRepo.operation.finishedStashConflict")
    summary.operation != null && success.action == GitWriteAction.SKIP -> stringResource("agents.workspace.gitRepo.operation.skipped")
    summary.operation != null -> stringResource("agents.workspace.gitRepo.operation.continued")
    success.operation == VcsRepoOperation.MERGE -> stringResource("agents.workspace.gitRepo.operation.merge.finished")
    success.operation == VcsRepoOperation.CHERRY_PICK && success.action == GitWriteAction.SKIP -> stringResource("agents.workspace.gitRepo.operation.skipped")
    success.operation == VcsRepoOperation.CHERRY_PICK -> stringResource("agents.workspace.gitRepo.operation.cherryPick.finished")
    success.operation == VcsRepoOperation.REVERT && success.action == GitWriteAction.SKIP -> stringResource("agents.workspace.gitRepo.operation.skipped")
    success.operation == VcsRepoOperation.REVERT -> stringResource("agents.workspace.gitRepo.operation.revert.finished")
    else -> stringResource("agents.workspace.gitRepo.operation.rebase.finished")
}

/**
 * What to try after [failure], from what the reloaded [summary] and the failure say rather than git's text, which may
 * be translated; null when there is nothing to add. A Fast-forward only pull failed and both sides have new commits;
 * a pull failed without stashing while the working tree [mayHaveChanges] and left no operation in progress, so a
 * change may have been in the way; a push failed and the upstream has commits the branch doesn't, and when the branch
 * has its own too, it may have been rebased; a force push failed, which it does when the upstream has commits the
 * user hasn't fetched; Delete Branch could not delete the remote branch, which may be gone already or have new
 * commits; Cherry-pick without committing failed, where git may have stopped at a conflict that left no operation to
 * continue, or a Cherry-pick failed while the working tree [mayHaveChanges], which may have been in the way; the same
 * for Revert.
 */
@Composable
internal fun gitWriteFailureHint(failure: GitWriteFailure, summary: VcsRepoSummary, mayHaveChanges: Boolean): String? {
    if (failure !is GitWriteFailure.Git) return null
    val behind = summary.behindUpstream ?: 0
    val upstream = summary.upstream?.shortName
    val remoteBranch = failure.remoteBranch
    return when {
        failure.action == GitWriteAction.PULL && failure.pullMode == VcsPullMode.FAST_FORWARD_ONLY && (summary.aheadOfUpstream ?: 0) > 0 && behind > 0 ->
            stringResource("agents.workspace.gitRepo.pull.divergedHint")

        failure.action == GitWriteAction.PULL && !failure.hasStashedChanges && !failure.hasPulled && mayHaveChanges && summary.operation == null ->
            stringResource("agents.workspace.gitRepo.pull.stashHint")

        failure.action == GitWriteAction.PUSH && upstream != null && behind > 0 && (summary.aheadOfUpstream ?: 0) > 0 ->
            stringResource("agents.workspace.gitRepo.push.divergedHint", upstream, gitBranchLogLabel(summary))

        failure.action == GitWriteAction.PUSH && upstream != null && behind > 0 ->
            stringResource("agents.workspace.gitRepo.push.pullFirst", upstream, gitBranchLogLabel(summary))

        failure.action == GitWriteAction.FORCE_PUSH && upstream != null ->
            stringResource("agents.workspace.gitRepo.push.forceHint", upstream)

        failure.action == GitWriteAction.DELETE_BRANCH && remoteBranch != null ->
            stringResource("agents.workspace.gitRepo.deleteBranch.fetchHint", remoteBranch)

        failure.action == GitWriteAction.CHERRY_PICK && failure.isUncommitted ->
            stringResource("agents.workspace.gitRepo.cherryPick.noCommitHint")

        failure.action == GitWriteAction.CHERRY_PICK && mayHaveChanges && summary.operation == null ->
            stringResource("agents.workspace.gitRepo.cherryPick.hint")

        failure.action == GitWriteAction.REVERT && failure.isUncommitted ->
            stringResource("agents.workspace.gitRepo.revert.noCommitHint")

        failure.action == GitWriteAction.REVERT && mayHaveChanges && summary.operation == null ->
            stringResource("agents.workspace.gitRepo.revert.hint")

        else -> null
    }
}

/**
 * Why the last write action failed: git's message with **Run in Terminal**, which passes the same command and the
 * action's name to [onRunInTerminal]; or why git did not run. After a stash, it says that the changes are in the
 * stash, and after a commit that added files, that they stay staged; then the [hint], what to try next.
 */
@Composable
internal fun gitWriteFailurePanel(
    failure: GitWriteFailure,
    onRunInTerminal: (command: String, title: String) -> Unit,
    onDismiss: () -> Unit,
    hint: String? = null,
) {
    val contentColor = MaterialTheme.colorScheme.onErrorContainer
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(GIT_WRITE_FAILURE_TEST_TAG),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(modifier = Modifier.padding(start = Spacing.medium, end = Spacing.extraSmall)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                warningIcon(size = 18.dp)
                Text(text = gitWriteFailureTitle(failure), style = AppTextStyles.body, modifier = Modifier.weight(1f))
                if (failure is GitWriteFailure.Git && failure.terminalCommand != null) {
                    val title = stringResource(failure.action.labelKey)
                    TextButton(
                        onClick = { onRunInTerminal(failure.terminalCommand, title) },
                        colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(stringResource("agents.workspace.gitRepo.write.runInTerminal"))
                    }
                }
                val close = stringResource("action.close")
                themedTooltip(text = close) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(Icons.Default.Close, contentDescription = close, modifier = Modifier.size(16.dp))
                    }
                }
            }
            gitWriteFailureDetails(failure, hint)
        }
    }
}

/** The lines under the failure's title: where the changes are, what to try next, then git's output. */
@Composable
private fun gitWriteFailureDetails(failure: GitWriteFailure, hint: String?) {
    if (failure.hasStashedChanges) gitWriteFailureNote(stringResource("agents.workspace.gitRepo.switch.stashKept"))
    if (failure.hasAddedFiles) gitWriteFailureNote(stringResource("agents.workspace.gitRepo.commit.addedKept"))
    hint?.let { gitWriteFailureNote(it) }
    if (failure is GitWriteFailure.Git) {
        // The whole output when the action reported it (Commit, Fetch, Pull and Push), else git's bounded message.
        val text = if (failure.output.isEmpty()) failure.message else (failure.output + listOfNotNull(failure.stopReason)).joinToString("\n")
        if (text.isNotBlank()) gitWriteOutputText(text, modifier = Modifier.padding(bottom = Spacing.small))
    }
}

/**
 * What a running action printed so far: Fetch's progress below the write actions, and the hooks' output in the
 * Commit dialog. It follows the end unless the user scrolled up, and can be selected and copied.
 */
@Composable
internal fun gitWriteOutput(lines: List<String>, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().testTag(GIT_WRITE_OUTPUT_TEST_TAG),
        color = AppColors.surfaceColor(AppColors.Elevation.RECESSED),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.small,
    ) {
        gitWriteOutputText(lines.joinToString("\n"), modifier = Modifier.padding(start = Spacing.small, top = Spacing.extraSmall, bottom = Spacing.extraSmall))
    }
}

@Composable
private fun gitWriteFailureNote(text: String) {
    Text(text = text, style = AppTextStyles.body, modifier = Modifier.padding(bottom = Spacing.small))
}

@Composable
private fun gitWriteFailureTitle(failure: GitWriteFailure): String = when (failure) {
    is GitWriteFailure.Git -> when {
        failure.hasPulled -> stringResource("agents.workspace.gitRepo.pull.restoreFailed")

        failure.hasCommitted -> stringResource("agents.workspace.gitRepo.commit.pushFailed")

        failure.hasDeletedRemote && failure.action == GitWriteAction.DELETE_TAG ->
            stringResource("agents.workspace.gitRepo.deleteTag.localFailed", failure.tag.orEmpty(), failure.remote.orEmpty())

        failure.action == GitWriteAction.CREATE_TAG && failure.remote != null ->
            stringResource("agents.workspace.gitRepo.createTag.publishFailed", failure.tag.orEmpty(), failure.remote)

        failure.action == GitWriteAction.DELETE_BRANCH && failure.deletedLocalBranch != null ->
            stringResource("agents.workspace.gitRepo.deleteBranch.remoteFailed", failure.deletedLocalBranch, failure.remoteBranch.orEmpty())

        else -> stringResource("agents.workspace.gitRepo.write.failed")
    }

    is GitWriteFailure.Cancelled -> if (failure.hasCommitted) {
        stringResource("agents.workspace.gitRepo.commit.pushCancelled")
    } else {
        stringResource("agents.workspace.gitRepo.commit.cancelled")
    }

    is GitWriteFailure.Stopped -> gitWriteStoppedText(failure)

    is GitWriteFailure.Unsaved -> stringResource("agents.workspace.gitRepo.write.saveFailed", failure.paths.joinToString(", "))

    is GitWriteFailure.Blocked -> when (failure.reason) {
        VcsWriteBlock.UNAVAILABLE -> stringResource("agents.workspace.gitRepo.unavailable")
        VcsWriteBlock.INVALID_NAME -> stringResource("agents.workspace.gitRepo.switch.invalidName")
        VcsWriteBlock.GIT_TOO_OLD -> stringResource("agents.workspace.gitRepo.switch.tooOld")
        VcsWriteBlock.GIT_TOO_OLD_FOR_RESTORE -> stringResource("agents.workspace.gitRepo.discard.tooOld")
        VcsWriteBlock.NOTHING_TO_STASH -> stringResource("agents.workspace.gitRepo.stash.nothing")
        VcsWriteBlock.STASH_MOVED -> stringResource("agents.workspace.gitRepo.stash.moved")
        VcsWriteBlock.NO_OPERATION -> stringResource("agents.workspace.gitRepo.operation.none")
    }
}

/**
 * Git's output, bounded by the git layer or by [io.askimo.ui.agent.git.action.GitWriteOutput]; it scrolls past a few
 * lines and can be selected and copied. It opens at the end, where git reports what went wrong, and follows the end as
 * the text grows unless the user scrolled up.
 */
@Composable
internal fun gitWriteOutputText(text: String, modifier: Modifier = Modifier) {
    val scrollState = rememberScrollState()
    LaunchedEffect(scrollState) {
        // The maximum is Int.MAX_VALUE until the text is measured.
        var previousMax = Int.MAX_VALUE
        snapshotFlow { scrollState.maxValue }.collect { max ->
            if (previousMax == Int.MAX_VALUE || scrollState.value >= previousMax) scrollState.scrollTo(max)
            previousMax = max
        }
    }
    Box(modifier = modifier.fillMaxWidth().heightIn(max = OUTPUT_MAX_HEIGHT)) {
        SelectionContainer {
            Text(
                text = text,
                style = AppTextStyles.code,
                modifier = Modifier.fillMaxWidth().verticalScroll(scrollState).padding(end = Spacing.medium),
            )
        }
        // As tall as the message, so a short one does not grow to the maximum.
        Box(modifier = Modifier.matchParentSize()) {
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(scrollState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

private val OUTPUT_MAX_HEIGHT = 120.dp

internal const val GIT_WRITE_FAILURE_TEST_TAG = "git-write-failure"
internal const val GIT_WRITE_OUTPUT_TEST_TAG = "git-write-output"
internal const val GIT_WRITE_DONE_TEST_TAG = "git-write-done"
internal const val GIT_WRITE_STOPPED_TEST_TAG = "git-write-stopped"
