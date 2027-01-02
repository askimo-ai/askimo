/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitRebaseRequest
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.components.warningIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_REBASE_DIALOG_TEST_TAG = "gitRebaseDialog"
internal const val GIT_REBASE_CONFIRM_TEST_TAG = "gitRebaseConfirm"

private val REBASE_DIALOG_WIDTH = 520.dp

/**
 * Asks before the rebase of [request], which a branch's menu sets: the checked-out branch onto another, or
 * another branch onto the checked-out one after switching to it. Says what moves; that the uncommitted changes come
 * along or are put aside while the working tree [GitWriteCoordinator.mayHaveChanges] by [uncommitted]; in amber, that
 * a branch with an upstream needs Force push to push again, unless it is rebased onto that upstream, and that the base
 * branch may have others' work on top. Rebase closes it and runs; [block] and an operation in progress disable it.
 */
@Composable
internal fun gitRebaseDialog(
    request: GitRebaseRequest,
    writes: GitWriteCoordinator,
    summary: VcsRepoSummary,
    uncommitted: VcsRepoResult<Int>?,
    block: GitWriteBlock?,
) {
    val switchTo = request.branch
    val rebased = switchTo?.run { ref.shortName } ?: gitBranchLogLabel(summary)
    val onto = request.onto.shortName
    val upstream = if (switchTo != null) switchTo.upstream else summary.upstream?.shortName
    val base = summary.target?.run { ref.shortName }
    val isBase = base != null && (base == rebased || base == upstream)
    val isEnabled = block == null && summary.operation == null
    val close = { writes.rebaseRequest = null }
    val rebase = {
        if (isEnabled) {
            close()
            writes.rebase(request.onto, switchTo)
        }
    }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(REBASE_DIALOG_WIDTH).testTag(GIT_REBASE_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.rebase.dialogTitle", rebased, onto)) },
        text = {
            gitRebaseDetails(rebased, onto, upstream, switchTo != null, isBase, writes, uncommitted)
        },
        confirmButton = {
            primaryButton(
                onClick = rebase,
                enabled = isEnabled,
                modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_REBASE_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.rebase.action")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}

@Composable
private fun gitRebaseDetails(
    rebased: String,
    onto: String,
    upstream: String?,
    switchesBranch: Boolean,
    isBase: Boolean,
    writes: GitWriteCoordinator,
    uncommitted: VcsRepoResult<Int>?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(text = stringResource("agents.workspace.gitRepo.rebase.moves", rebased, onto), style = AppTextStyles.body)
        if (switchesBranch) {
            Text(text = stringResource("agents.workspace.gitRepo.rebase.switchFirst", rebased), style = AppTextStyles.body)
        } else if (writes.mayHaveChanges(uncommitted)) {
            Text(text = stringResource("agents.workspace.gitRepo.rebase.putAside"), style = AppTextStyles.body)
        }
        // Rebased onto its own upstream, the branch only gains commits there, so a plain push works.
        if (upstream != null && upstream != onto) gitAmberLine(stringResource("agents.workspace.gitRepo.rebase.tracks", rebased, upstream))
        if (isBase) gitAmberLine(stringResource("agents.workspace.gitRepo.rebase.base", rebased))
    }
}

/** A warning line in amber with its icon, as in the Pull and Push dialogs. */
@Composable
internal fun gitAmberLine(text: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        warningIcon(size = 16.dp)
        Text(text = text, style = AppTextStyles.body, color = AppColors.categoricalColors(AppColors.CategoricalHue.AMBER).fill)
    }
}
