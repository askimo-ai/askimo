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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.time.Instant

internal const val GIT_PUSH_DIALOG_TEST_TAG = "gitPushDialog"
internal const val GIT_PUSH_FORCE_TEST_TAG = "gitPushForce"
internal const val GIT_PUSH_CONFIRM_TEST_TAG = "gitPushConfirm"

private val PUSH_DIALOG_WIDTH = 520.dp

/**
 * **Push…** from the checked-out branch's menu: where it pushes, the last fetch's counts, and with an upstream,
 * **Force push**, off whenever it opens. Push is rejected when the upstream has commits [branch] doesn't, so that
 * shows in amber; checked, Force push says how many of them it removes and turns the button into the danger-style
 * Force Push (`--force-with-lease`), which runs at ↑0 too when there is something to remove. Push or Force Push closes
 * it and runs like the action row's Push; [isEnabled] is false while an agent run or another write disables the writes.
 */
@Composable
internal fun gitPushDialog(writes: GitWriteCoordinator, summary: VcsRepoSummary, branch: String, isEnabled: Boolean) {
    var isForce by remember { mutableStateOf(false) }
    val upstream = summary.upstream?.shortName
    val ahead = summary.aheadOfUpstream
    val behind = summary.behindUpstream
    val isForcing = isForce && upstream != null
    // Force Push at ↑0 still removes the upstream's own commits; with none of those either, there is nothing to do.
    val isNothing = upstream != null && ahead == 0 && (!isForcing || behind == 0)
    val reason = if (isNothing) stringResource("agents.workspace.gitRepo.push.nothing") else null
    val canPush = isEnabled && reason == null
    val close = { writes.isPushDialogOpen = false }
    val push = {
        if (canPush) {
            close()
            writes.push(force = isForcing)
        }
    }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(PUSH_DIALOG_WIDTH).testTag(GIT_PUSH_DIALOG_TEST_TAG),
        title = {
            Text(
                if (upstream != null) {
                    stringResource("agents.workspace.gitRepo.push.dialogTitle", branch, upstream)
                } else {
                    stringResource("agents.workspace.gitRepo.push.publishTitle", branch)
                },
            )
        },
        text = {
            gitPushDetails(summary, branch, upstream, isForce, onForceChange = { isForce = it })
        },
        confirmButton = {
            gitPushConfirmButton(reason, canPush, isForcing, push)
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}

@Composable
private fun gitPushDetails(
    summary: VcsRepoSummary,
    branch: String,
    upstream: String?,
    isForce: Boolean,
    onForceChange: (Boolean) -> Unit,
) {
    val behind = summary.behindUpstream
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        if (upstream != null) {
            Text(text = gitPushCounts(summary), style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if ((behind ?: 0) > 0 && !isForce) gitAmberLine(stringResource("agents.workspace.gitRepo.push.behind", upstream, branch))
            gitPushForceRow(isChecked = isForce, onCheckedChange = onForceChange)
            Text(
                text = stringResource("agents.workspace.gitRepo.push.force.text", upstream, branch),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isForce && behind != null && behind > 0) {
                val key = if (behind == 1) "agents.workspace.gitRepo.push.force.removes.one" else "agents.workspace.gitRepo.push.force.removes"
                gitAmberLine(stringResource(key, behind.toString(), upstream, branch))
            }
        } else {
            Text(text = stringResource("agents.workspace.gitRepo.push.publish", branch), style = AppTextStyles.body)
        }
    }
}

@Composable
private fun gitPushConfirmButton(reason: String?, canPush: Boolean, isForcing: Boolean, push: () -> Unit) {
    themedTooltip(text = reason.orEmpty()) {
        val modifier = Modifier.pointerHoverIcon(if (canPush) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_PUSH_CONFIRM_TEST_TAG)
        if (isForcing) {
            dangerButton(onClick = push, enabled = canPush, modifier = modifier) {
                Text(stringResource("agents.workspace.gitRepo.push.force.action"))
            }
        } else {
            primaryButton(onClick = push, enabled = canPush, modifier = modifier) {
                Text(stringResource("agents.workspace.gitRepo.push.title"))
            }
        }
    }
}

/** "↑2 to push · ↓1 to pull, as of the last fetch (2026-01-05 14:03)"; "?" for a count that is not known. */
@Composable
private fun gitPushCounts(summary: VcsRepoSummary): String {
    val ahead = summary.aheadOfUpstream?.toString() ?: "?"
    val behind = summary.behindUpstream?.toString() ?: "?"
    return summary.lastFetchMillis?.let {
        stringResource("agents.workspace.gitRepo.push.counts", ahead, behind, historyDateTimeFormat.format(Instant.ofEpochMilli(it)))
    } ?: stringResource("agents.workspace.gitRepo.push.countsNoDate", ahead, behind)
}

@Composable
private fun gitPushForceRow(isChecked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = isChecked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(vertical = Spacing.micro)
            .testTag(GIT_PUSH_FORCE_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Checkbox(checked = isChecked, onCheckedChange = null)
        Text(text = stringResource("agents.workspace.gitRepo.push.force"), style = AppTextStyles.body)
    }
}
