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
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.core.vcs.VcsOperationStep
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_OPERATION_BANNER_TEST_TAG = "gitOperationBanner"

/** The tags of the banner's steps and of their confirmations' buttons end with the step, as in `gitOperationStep-ABORT`. */
internal const val GIT_OPERATION_STEP_TEST_TAG = "gitOperationStep"
internal const val GIT_OPERATION_CONFIRM_TEST_TAG = "gitOperationConfirm"

/**
 * The banner of the [operation] in progress, which replaces the write actions. A rebase says which step
 * it is at, and that put-aside changes come back when it ends; a merge, a cherry-pick and a revert say to resolve the
 * conflicts. All four get **Continue** and **Abort**, and all but a merge **Skip**, unless the rebase is run by
 * `git am`; Continue waits until the loaded list has no [conflicts] (null while it loads, when git decides), and Skip
 * and Abort ask first. [block] disables them. **Open in Terminal** is always there, for the other operations too.
 */
@Composable
internal fun gitRepoOperationBanner(
    operation: VcsRepoOperation,
    summary: VcsRepoSummary,
    writes: GitWriteCoordinator,
    block: GitWriteBlock?,
    conflicts: Int?,
    onOpenTerminal: () -> Unit,
) {
    val progress = summary.rebase.takeIf { operation == VcsRepoOperation.REBASE }
    val branch = progress?.branch ?: gitBranchLogLabel(summary)
    val isRebase = operation == VcsRepoOperation.REBASE && progress?.isApplyingPatches != true
    val isCherryPick = operation == VcsRepoOperation.CHERRY_PICK
    val isRevert = operation == VcsRepoOperation.REVERT
    val hasSteps = isRebase || isCherryPick || isRevert || operation == VcsRepoOperation.MERGE
    var confirming by remember { mutableStateOf<VcsOperationStep?>(null) }
    Card(modifier = Modifier.fillMaxWidth().testTag(GIT_OPERATION_BANNER_TEST_TAG), colors = AppColors.cardColors(AppColors.Elevation.RAISED)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = AppColors.eventSeverityAccentColor(EventSeverity.WARNING),
                modifier = Modifier.size(18.dp),
            )
            gitOperationDetails(operation, summary, branch, isRebase, Modifier.weight(1f))
            if (hasSteps) {
                gitOperationActions(writes, block, conflicts, isRebase || isCherryPick || isRevert) { confirming = it }
            }
            TextButton(onClick = onOpenTerminal, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(stringResource("agents.workspace.gitRepo.openInTerminal"))
            }
        }
    }
    confirming?.let { step ->
        gitOperationStepConfirmation(
            step = step,
            operation = operation,
            summary = summary,
            branch = branch,
            isEnabled = block == null,
            onConfirm = {
                confirming = null
                writes.operationStep(step)
            },
            onDismiss = { confirming = null },
        )
    }
}

@Composable
private fun gitOperationDetails(
    operation: VcsRepoOperation,
    summary: VcsRepoSummary,
    branch: String,
    isRebase: Boolean,
    modifier: Modifier,
) {
    val progress = summary.rebase.takeIf { operation == VcsRepoOperation.REBASE }
    Column(modifier = modifier) {
        val step = progress?.step
        val total = progress?.total
        Text(
            text = if (isRebase && step != null && total != null) {
                stringResource("agents.workspace.gitRepo.operation.rebase.progress", branch, step.toString(), total.toString())
            } else {
                stringResource(operation.messageKey())
            },
            style = AppTextStyles.body,
        )
        val detail = when {
            isRebase && progress?.hasAutostash == true -> stringResource("agents.workspace.gitRepo.operation.rebase.autostash")
            operation == VcsRepoOperation.MERGE -> stringResource("agents.workspace.gitRepo.operation.merge.resolve")
            operation == VcsRepoOperation.CHERRY_PICK -> stringResource("agents.workspace.gitRepo.operation.cherryPick.resolve")
            operation == VcsRepoOperation.REVERT -> stringResource("agents.workspace.gitRepo.operation.revert.resolve")
            else -> null
        }
        if (detail != null) Text(text = detail, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun gitOperationActions(
    writes: GitWriteCoordinator,
    block: GitWriteBlock?,
    conflicts: Int?,
    canSkip: Boolean,
    onConfirmStep: (VcsOperationStep) -> Unit,
) {
    gitOperationStepButton(
        step = VcsOperationStep.CONTINUE,
        writes = writes,
        block = block,
        disabledReason = conflicts?.takeIf { it > 0 }?.let { count ->
            if (count == 1) {
                stringResource("agents.workspace.gitRepo.operation.continue.conflicts.one")
            } else {
                stringResource("agents.workspace.gitRepo.operation.continue.conflicts", count.toString())
            }
        },
        onClick = { writes.operationStep(VcsOperationStep.CONTINUE) },
    )
    if (canSkip) gitOperationStepButton(VcsOperationStep.SKIP, writes, block, onClick = { onConfirmStep(VcsOperationStep.SKIP) })
    gitOperationStepButton(VcsOperationStep.ABORT, writes, block, onClick = { onConfirmStep(VcsOperationStep.ABORT) })
}

@Composable
private fun gitOperationStepButton(
    step: VcsOperationStep,
    writes: GitWriteCoordinator,
    block: GitWriteBlock?,
    onClick: () -> Unit,
    disabledReason: String? = null,
) {
    val (action, icon, hue) = when (step) {
        VcsOperationStep.CONTINUE -> Triple(GitWriteAction.CONTINUE, Icons.Default.PlayArrow, AppColors.CategoricalHue.GREEN)
        VcsOperationStep.SKIP -> Triple(GitWriteAction.SKIP, Icons.Default.SkipNext, AppColors.CategoricalHue.INDIGO)
        VcsOperationStep.ABORT -> Triple(GitWriteAction.ABORT, Icons.Default.Close, AppColors.CategoricalHue.ROSE)
    }
    gitWriteButton(
        label = stringResource(action.labelKey),
        icon = icon,
        hue = hue,
        isRunning = writes.running == action,
        block = block,
        onClick = onClick,
        disabledReason = disabledReason,
        testTag = "$GIT_OPERATION_STEP_TEST_TAG-${step.name}",
    )
}

/**
 * Asks before Skip, which leaves the commit git stopped at out of [branch] with its changes, and before Abort, which
 * puts [branch] back as it was before the rebase, merge, cherry-pick or revert; both lose the conflicts resolved so far. Abort
 * is in the danger style.
 */
@Composable
private fun gitOperationStepConfirmation(
    step: VcsOperationStep,
    operation: VcsRepoOperation,
    summary: VcsRepoSummary,
    branch: String,
    isEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val progress = summary.rebase
    val title: String
    val lines: List<String>
    val action: String
    if (step == VcsOperationStep.SKIP) {
        val subject = progress?.subject
        val oid = progress?.stoppedOid
        title = stringResource("agents.workspace.gitRepo.operation.skip.confirm")
        lines = listOf(
            when {
                operation == VcsRepoOperation.CHERRY_PICK -> stringResource("agents.workspace.gitRepo.operation.cherryPick.skip.text", branch)
                operation == VcsRepoOperation.REVERT -> stringResource("agents.workspace.gitRepo.operation.revert.skip.text", branch)
                subject != null && oid != null -> stringResource("agents.workspace.gitRepo.operation.skip.text", subject, oid.take(GIT_SHORT_ID_LENGTH), branch)
                else -> stringResource("agents.workspace.gitRepo.operation.skip.textNoCommit", branch)
            },
        )
        action = stringResource("agents.workspace.gitRepo.operation.skip.action")
    } else {
        val prefix = when (operation) {
            VcsRepoOperation.MERGE -> "agents.workspace.gitRepo.operation.merge"

            VcsRepoOperation.CHERRY_PICK -> "agents.workspace.gitRepo.operation.cherryPick"

            VcsRepoOperation.REVERT -> "agents.workspace.gitRepo.operation.revert"

            // A bisect has no steps, so no confirmation opens for it.
            VcsRepoOperation.REBASE, VcsRepoOperation.BISECT -> "agents.workspace.gitRepo.operation.rebase"
        }
        title = stringResource("$prefix.abort.confirm")
        lines = listOfNotNull(
            stringResource("$prefix.abort.text", branch),
            stringResource("agents.workspace.gitRepo.operation.rebase.abort.autostash").takeIf { operation == VcsRepoOperation.REBASE && progress?.hasAutostash == true },
        )
        action = stringResource("$prefix.abort.action")
    }
    val modifier = Modifier
        .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default)
        .testTag("$GIT_OPERATION_CONFIRM_TEST_TAG-${step.name}")
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                lines.forEach { Text(text = it, style = AppTextStyles.body) }
            }
        },
        confirmButton = {
            if (step == VcsOperationStep.ABORT) {
                dangerButton(onClick = onConfirm, enabled = isEnabled, modifier = modifier) { Text(action) }
            } else {
                primaryButton(onClick = onConfirm, enabled = isEnabled, modifier = modifier) { Text(action) }
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
}
