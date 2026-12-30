/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.ui.agent.git.action.GitBranchRename
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.isValidGitBranchName
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

internal const val GIT_RENAME_BRANCH_DIALOG_TEST_TAG = "gitRenameBranchDialog"
internal const val GIT_RENAME_BRANCH_NAME_TEST_TAG = "gitRenameBranchName"
internal const val GIT_RENAME_BRANCH_CONFIRM_TEST_TAG = "gitRenameBranchConfirm"

private val RENAME_BRANCH_DIALOG_WIDTH = 520.dp

/**
 * Asks for the new name of the local branch of [request], which a branch's menu opens. The field starts with the current
 * name, selected. Rename is enabled once the name, trimmed, differs from it and is a valid branch name that no local
 * branch has, which this loads; Enter in the field renames too. Rename closes the dialog and runs; [block] and an
 * operation in progress disable it. A branch with an upstream says that the remote branch is not renamed and the branch
 * keeps following it.
 */
@Composable
internal fun gitRenameBranchDialog(request: GitBranchRename, writes: GitWriteCoordinator, state: AgentGitRepoState, summary: VcsRepoSummary, block: GitWriteBlock?) {
    val oldName = request.branch.ref.shortName
    var name by remember(request) { mutableStateOf(TextFieldValue(oldName, TextRange(0, oldName.length))) }
    val focusRequester = remember { FocusRequester() }
    val branches = state.branches
    val localNames = remember(branches) {
        (branches as? VcsRepoResult.Ok)?.value.orEmpty().filterNot { it.isRemote }.mapTo(HashSet()) { it.ref.shortName }
    }
    val trimmed = name.text.trim()
    val error = when {
        trimmed.isEmpty() || trimmed == oldName -> null
        !isValidGitBranchName(trimmed) -> stringResource("agents.workspace.gitRepo.switch.invalidName")
        trimmed in localNames -> stringResource("agents.workspace.gitRepo.switch.exists", trimmed)
        else -> null
    }
    val canRename = block == null && summary.operation == null && trimmed.isNotEmpty() && trimmed != oldName && error == null
    val close = { writes.renameBranchRequest = null }
    val rename = {
        if (canRename) {
            close()
            writes.renameBranch(oldName, trimmed)
        }
    }
    AppComponents.alertDialog(
        onDismissRequest = close,
        modifier = Modifier.width(RENAME_BRANCH_DIALOG_WIDTH).testTag(GIT_RENAME_BRANCH_DIALOG_TEST_TAG),
        title = { Text(stringResource("agents.workspace.gitRepo.renameBranch.dialogTitle", oldName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource("agents.workspace.gitRepo.renameBranch.name")) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { message -> { Text(message) } },
                    colors = AppColors.outlinedTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
                            if (isEnter) rename()
                            isEnter
                        }
                        .testTag(GIT_RENAME_BRANCH_NAME_TEST_TAG),
                )
                request.branch.upstream?.let { upstream ->
                    Text(
                        text = stringResource("agents.workspace.gitRepo.renameBranch.upstreamText", upstream),
                        style = AppTextStyles.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            primaryButton(
                onClick = rename,
                enabled = canRename,
                modifier = Modifier.pointerHoverIcon(if (canRename) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_RENAME_BRANCH_CONFIRM_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.renameBranch.action")) }
        },
        dismissButton = {
            secondaryButton(onClick = close, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(stringResource("action.cancel")) }
        },
    )
    LaunchedEffect(state) { state.loadBranches() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}
