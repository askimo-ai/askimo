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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoResult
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
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip

/**
 * The write actions above the view chips (Fetch, Switch Branch, Stash and Commit), disabled with the reason in a tooltip
 * while [GitWriteCoordinator.blockFor] gives one, and the result of the last one. The caller hides them while an
 * operation is in progress (§4.2). [uncommitted] is the count the header shows; Switch Branch asks first unless it is
 * zero. The Commit dialog shows a failure itself, and passes Run in Terminal's command and title to [onRunInTerminal].
 */
@Composable
internal fun gitRepoWriteActions(
    writes: GitWriteCoordinator,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    uncommitted: VcsRepoResult<Int>?,
    isAgentRunning: Boolean,
    onRunInTerminal: (command: String, title: String) -> Unit,
) {
    val block = writes.blockFor(isAgentRunning)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        gitWriteButton(
            label = stringResource(GitWriteAction.FETCH.labelKey),
            icon = Icons.Default.CloudDownload,
            isRunning = writes.running == GitWriteAction.FETCH,
            block = block,
            onClick = { writes.fetch() },
        )
        gitSwitchBranchButton(writes, state, summary, uncommitted, block)
        gitStashButton(writes, state, block)
        gitCommitButton(writes, state, summary, block, onRunInTerminal)
        writes.done?.let { success ->
            // Git's own report, such as the branches a fetch updated, or the output of a commit's hooks.
            themedTooltip(text = success.message.orEmpty()) {
                Text(
                    text = gitWriteDoneText(success, summary),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * A write button; while [isRunning], a spinner replaces its icon and the tooltip gives no reason. With [hasMenu], a ▾
 * says that it opens a menu.
 */
@Composable
internal fun gitWriteButton(
    label: String,
    icon: ImageVector,
    isRunning: Boolean,
    block: GitWriteBlock?,
    hasMenu: Boolean = false,
    onClick: () -> Unit,
) {
    val reason = block?.takeUnless { isRunning }?.let { stringResource(it.messageKey) }
    themedTooltip(text = reason.orEmpty()) {
        TextButton(
            onClick = onClick,
            enabled = block == null,
            modifier = Modifier.pointerHoverIcon(if (block == null) PointerIcon.Hand else PointerIcon.Default),
        ) {
            if (isRunning) {
                AppComponents.loadingSpinner(size = 16.dp)
            } else {
                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(Spacing.small))
            Text(label)
            if (hasMenu) Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * Fetch: "Fetched · ↓3", how far the branch is now behind its upstream, or without one, behind a remote base.
 * Switch: "Switched to main", the branch the reloaded summary shows, or `HEAD`'s short id when it is detached.
 * The stash actions say what happened to the stash. Commit: "Committed to main", named like Switch.
 */
@Composable
private fun gitWriteDoneText(success: GitWriteSuccess, summary: VcsRepoSummary): String = when (success.action) {
    GitWriteAction.SWITCH -> {
        val branch = gitBranchLogLabel(summary)
        if (success.hasStashedChanges) {
            stringResource("agents.workspace.gitRepo.switch.doneStashed", branch)
        } else {
            stringResource("agents.workspace.gitRepo.switch.done", branch)
        }
    }

    GitWriteAction.FETCH -> {
        val behind = if (summary.upstream != null) {
            summary.behindUpstream
        } else {
            summary.target?.takeIf { it.ref.fullName.startsWith(GIT_REMOTE_REF_PREFIX) }?.behind
        }
        if (behind != null) {
            stringResource("agents.workspace.gitRepo.fetch.done", behind.toString())
        } else {
            stringResource("agents.workspace.gitRepo.fetch.doneNoCount")
        }
    }

    GitWriteAction.STASH -> stringResource("agents.workspace.gitRepo.stash.done")

    GitWriteAction.APPLY_STASH -> stringResource("agents.workspace.gitRepo.stash.applied")

    GitWriteAction.POP_STASH -> stringResource("agents.workspace.gitRepo.stash.popped")

    GitWriteAction.DROP_STASH -> stringResource("agents.workspace.gitRepo.stash.dropped")

    GitWriteAction.COMMIT -> stringResource("agents.workspace.gitRepo.commit.done", gitBranchLogLabel(summary))
}

/**
 * Why the last write action failed: git's message with **Run in Terminal**, which passes the same command and the
 * action's name to [onRunInTerminal] (R13); or why git did not run. After a stash, it says that the changes are in the
 * stash, and after a commit that added files, that they stay staged.
 */
@Composable
internal fun gitWriteFailurePanel(failure: GitWriteFailure, onRunInTerminal: (command: String, title: String) -> Unit, onDismiss: () -> Unit) {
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
            if (failure.hasStashedChanges) gitWriteFailureNote(stringResource("agents.workspace.gitRepo.switch.stashKept"))
            if (failure.hasAddedFiles) gitWriteFailureNote(stringResource("agents.workspace.gitRepo.commit.addedKept"))
            if (failure is GitWriteFailure.Git && failure.message.isNotBlank()) gitWriteFailureMessage(failure.message)
        }
    }
}

@Composable
private fun gitWriteFailureNote(text: String) {
    Text(text = text, style = AppTextStyles.body, modifier = Modifier.padding(bottom = Spacing.small))
}

@Composable
private fun gitWriteFailureTitle(failure: GitWriteFailure): String = when (failure) {
    is GitWriteFailure.Git -> stringResource("agents.workspace.gitRepo.write.failed")

    is GitWriteFailure.Cancelled -> stringResource("agents.workspace.gitRepo.commit.cancelled")

    is GitWriteFailure.Unsaved -> stringResource("agents.workspace.gitRepo.write.saveFailed", failure.paths.joinToString(", "))

    is GitWriteFailure.Blocked -> when (failure.reason) {
        VcsWriteBlock.UNAVAILABLE -> stringResource("agents.workspace.gitRepo.unavailable")
        VcsWriteBlock.INVALID_NAME -> stringResource("agents.workspace.gitRepo.switch.invalidName")
        VcsWriteBlock.GIT_TOO_OLD -> stringResource("agents.workspace.gitRepo.switch.tooOld")
        VcsWriteBlock.NOTHING_TO_STASH -> stringResource("agents.workspace.gitRepo.stash.nothing")
        VcsWriteBlock.STASH_MOVED -> stringResource("agents.workspace.gitRepo.stash.moved")
    }
}

/** Git's message, already bounded by the git layer; it scrolls past a few lines and can be selected and copied. */
@Composable
private fun gitWriteFailureMessage(message: String) {
    val scrollState = rememberScrollState()
    Box(modifier = Modifier.fillMaxWidth().heightIn(max = FAILURE_MESSAGE_MAX_HEIGHT).padding(bottom = Spacing.small)) {
        SelectionContainer {
            Text(
                text = message,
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

private val FAILURE_MESSAGE_MAX_HEIGHT = 120.dp

internal const val GIT_WRITE_FAILURE_TEST_TAG = "git-write-failure"
