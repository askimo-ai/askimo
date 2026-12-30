/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip

internal const val GIT_BRANCH_FILTER_TEST_TAG = "gitBranchFilter"

/** Each section shows this many matches; typing narrows the rest down. */
internal const val GIT_BRANCH_SECTION_LIMIT = 50

private val GIT_BRANCH_PICKER_WIDTH = 360.dp

/**
 * A dropdown of [branches] in Local and Remote sections, in the order given (newest commit first),
 * with a filter field that has focus while it is open. Each section shows its first
 * [GIT_BRANCH_SECTION_LIMIT] matches, and Enter picks the first match. A name too long for its row shows whole in a
 * tooltip to the right of the menu. Plain menu items, not a lazy list: the menu content already scrolls.
 *
 * @param expanded Whether the dropdown is open.
 * @param branches The branches; null while they load.
 * @param selectedRef Full ref of the branch marked with a check.
 * @param detectedRef Full ref of the branch marked "(detected)".
 * @param onPick Called with the branch the user picks.
 * @param onRetry Loads the branches again after a failure.
 * @param onDismiss Called when the dropdown closes without a pick.
 * @param topItems Items above the filter field, such as "Reset to detected".
 * @param branchDetail A short text at the end of a branch's row, such as its ↑/↓; null for none.
 * @param bottomItems Items below the branches, such as "New branch from…"; they show while the branches load too.
 */
@Composable
internal fun gitBranchPicker(
    expanded: Boolean,
    branches: VcsRepoResult<List<VcsBranch>>?,
    selectedRef: String?,
    detectedRef: String?,
    onPick: (VcsBranch) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    topItems: (@Composable ColumnScope.() -> Unit)? = null,
    branchDetail: ((VcsBranch) -> String?)? = null,
    bottomItems: (@Composable ColumnScope.() -> Unit)? = null,
) {
    AppComponents.dropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(GIT_BRANCH_PICKER_WIDTH),
    ) {
        var filter by remember { mutableStateOf("") }
        val focusRequester = remember { FocusRequester() }
        val all = (branches as? VcsRepoResult.Ok)?.value.orEmpty()
        val (local, remote) = remember(all, filter) {
            val query = filter.trim()
            all.filter { query.isEmpty() || it.ref.shortName.contains(query, ignoreCase = true) }.partition { !it.isRemote }
        }
        if (topItems != null) {
            topItems()
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
        }
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            placeholder = { Text(stringResource("agents.workspace.gitRepo.branches.filter")) },
            colors = AppColors.outlinedTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall)
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    val isEnter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
                    if (isEnter) (local.firstOrNull() ?: remote.firstOrNull())?.let(onPick)
                    isEnter
                }
                .testTag(GIT_BRANCH_FILTER_TEST_TAG),
        )
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        when (branches) {
            null -> gitBranchPickerMessage(stringResource("agents.workspace.gitRepo.branches.loading"), isLoading = true)

            is VcsRepoResult.Failed -> {
                gitBranchPickerMessage(stringResource("agents.workspace.gitRepo.failed", branches.message))
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.padding(horizontal = Spacing.small).pointerHoverIcon(PointerIcon.Hand),
                ) { Text(stringResource("action.retry")) }
            }

            VcsRepoResult.Unavailable -> gitBranchPickerMessage(stringResource("agents.workspace.gitRepo.unavailable"))

            is VcsRepoResult.Ok -> if (local.isEmpty() && remote.isEmpty()) {
                gitBranchPickerMessage(stringResource("agents.workspace.gitRepo.branches.empty"))
            } else {
                gitBranchSection("agents.workspace.gitRepo.branches.local", local, selectedRef, detectedRef, branchDetail, onPick)
                gitBranchSection("agents.workspace.gitRepo.branches.remote", remote, selectedRef, detectedRef, branchDetail, onPick)
            }
        }
        if (bottomItems != null) {
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
            bottomItems()
        }
    }
}

@Composable
private fun gitBranchSection(
    titleKey: String,
    branches: List<VcsBranch>,
    selectedRef: String?,
    detectedRef: String?,
    branchDetail: ((VcsBranch) -> String?)?,
    onPick: (VcsBranch) -> Unit,
) {
    if (branches.isEmpty()) return
    Text(
        text = stringResource(titleKey),
        style = AppTextStyles.hint,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
    )
    branches.take(GIT_BRANCH_SECTION_LIMIT).forEach { branch ->
        gitBranchItem(branch, selectedRef, detectedRef, branchDetail?.invoke(branch), onPick)
    }
    if (branches.size > GIT_BRANCH_SECTION_LIMIT) {
        gitBranchPickerMessage(stringResource("agents.workspace.gitRepo.branches.more"))
    }
}

/**
 * A branch's row. While its name is cut, hovering the row shows the whole name to the right of the menu, where it
 * covers no other branch and not the row's [detail].
 */
@Composable
private fun gitBranchItem(branch: VcsBranch, selectedRef: String?, detectedRef: String?, detail: String?, onPick: (VcsBranch) -> Unit) {
    val name = branch.ref.shortName
    var isNameCut by remember(name) { mutableStateOf(false) }
    themedTooltip(text = if (isNameCut) name else "", placement = TooltipPlacement.RIGHT) {
        AppComponents.menuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    Text(
                        text = name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { isNameCut = it.hasVisualOverflow },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (branch.ref.fullName == detectedRef) {
                        Text(
                            text = stringResource("agents.workspace.gitRepo.base.detected"),
                            style = AppTextStyles.hint,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            },
            leadingIcon = {
                if (branch.ref.fullName == selectedRef) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                } else {
                    Spacer(modifier = Modifier.size(16.dp))
                }
            },
            trailingIcon = detail?.let { text ->
                {
                    Text(
                        text = text,
                        style = AppTextStyles.hint,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            },
            onClick = { onPick(branch) },
        )
    }
}

@Composable
private fun gitBranchPickerMessage(text: String, isLoading: Boolean = false) {
    Row(
        modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        if (isLoading) AppComponents.loadingSpinner(size = 14.dp)
        Text(text = text, style = AppTextStyles.bodySecondary)
    }
}
