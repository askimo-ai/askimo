/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.ui.agent.git.model.WorkspaceGitDecoration
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip

/** Color for a changed entry's name and badge. Null leaves the name in its normal color. */
@Composable
internal fun gitStatusColor(status: VcsFileStatus?): Color? = when (status) {
    null -> null
    VcsFileStatus.MODIFIED, VcsFileStatus.RENAMED -> AppColors.eventSeverityAccentColor(EventSeverity.WARNING)
    VcsFileStatus.ADDED, VcsFileStatus.UNTRACKED -> AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS)
    VcsFileStatus.DELETED, VcsFileStatus.CONFLICTED -> AppColors.eventSeverityAccentColor(EventSeverity.ERROR)
}

/** Color for a tree entry's name, including folders containing changed files. */
@Composable
internal fun gitNameColor(decoration: WorkspaceGitDecoration): Color? = gitStatusColor(decoration.status)
    ?: if (decoration.hasFolderChanges) gitStatusColor(VcsFileStatus.MODIFIED) else null

/**
 * Keep Git metadata secondary to the file or folder name when the row is narrow. With [onBranchClick],
 * a click on the branch chip calls it with the chip's repository instead of reaching the row.
 */
@Composable
internal fun workspaceGitRowLabel(
    decoration: WorkspaceGitDecoration,
    modifier: Modifier = Modifier,
    onBranchClick: ((VcsRepoInfo) -> Unit)? = null,
    name: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val hasRoomForBranch = maxWidth >= MIN_BRANCH_CHIP_WIDTH_FOR_NAME
        val branchChipMaxWidth = minOf(BRANCH_CHIP_MAX_WIDTH, maxWidth / 2)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            name()
            decoration.repo?.takeIf { hasRoomForBranch }?.let { repo ->
                gitBranchChip(repo, maxWidth = branchChipMaxWidth, onClick = onBranchClick?.let { click -> { click(repo) } })
            }
            when {
                decoration.status != null -> workspaceGitStatusBadge(decoration.status)
                decoration.hasFolderChanges -> workspaceGitFolderChangesBadge()
            }
        }
    }
}

// The folder name has the row's weight, so it shortens first; the chip takes at most half of the label.
private val MIN_BRANCH_CHIP_WIDTH_FOR_NAME = 140.dp
private val BRANCH_CHIP_MAX_WIDTH = 120.dp

@Composable
internal fun workspaceGitStatusBadge(status: VcsFileStatus) {
    val color = gitStatusColor(status) ?: return
    gitBadge(letter = status.gitLetter(), color = color, tooltip = stringResource(status.labelKey()))
}

/** Badge for a folder whose own status is clean but which contains changed files. */
@Composable
private fun workspaceGitFolderChangesBadge() {
    val color = gitStatusColor(VcsFileStatus.MODIFIED) ?: return
    gitBadge(
        letter = VcsFileStatus.MODIFIED.gitLetter(),
        color = color,
        tooltip = stringResource("agents.workspace.git.folder.changes"),
    )
}

@Composable
private fun gitBadge(letter: String, color: Color, tooltip: String) {
    themedTooltip(text = tooltip) {
        Text(
            text = letter,
            style = AppTextStyles.caption,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = Spacing.micro),
        )
    }
}

@Composable
private fun gitBranchChip(repo: VcsRepoInfo, maxWidth: Dp, onClick: (() -> Unit)?) {
    val branch = repo.branch ?: stringResource("agents.workspace.git.detached")
    val colors = repo.branch?.let {
        AppColors.categoricalColors(AppColors.CategoricalHue.forKey(it))
    }
    val label = buildString {
        append(branch)
        if (repo.ahead > 0) append(" ↑").append(repo.ahead)
        if (repo.behind > 0) append(" ↓").append(repo.behind)
    }
    themedTooltip(text = stringResource("agents.workspace.git.branch.tooltip", branch, repo.ahead.toString(), repo.behind.toString())) {
        Text(
            text = label,
            style = AppTextStyles.caption,
            color = colors?.onSoftContainer ?: MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = maxWidth)
                .background(
                    colors?.softContainer ?: MaterialTheme.colorScheme.surfaceVariant,
                    RoundedCornerShape(4.dp),
                )
                .then(if (onClick != null) Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .padding(horizontal = Spacing.extraSmall)
                .testTag(GIT_BRANCH_CHIP_TEST_TAG),
        )
    }
}

internal const val GIT_BRANCH_CHIP_TEST_TAG = "workspaceGitBranchChip"

private fun VcsFileStatus.gitLetter(): String = when (this) {
    VcsFileStatus.MODIFIED -> "M"
    VcsFileStatus.ADDED -> "A"
    VcsFileStatus.DELETED -> "D"
    VcsFileStatus.RENAMED -> "R"
    VcsFileStatus.UNTRACKED -> "U"
    VcsFileStatus.CONFLICTED -> "C"
}

private fun VcsFileStatus.labelKey(): String = "agents.workspace.git.status.${name.lowercase()}"
