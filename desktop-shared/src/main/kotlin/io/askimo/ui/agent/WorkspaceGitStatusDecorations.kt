/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip

/** Git decoration for one file-tree row; all fields null/false means "nothing to show". */
internal data class WorkspaceGitDecoration(
    val status: VcsFileStatus? = null,
    val folderHasChanges: Boolean = false,
    val repo: VcsRepoInfo? = null,
) {
    val isEmpty: Boolean get() = status == null && !folderHasChanges && repo == null

    companion object {
        val NONE = WorkspaceGitDecoration()
    }
}

/** Color for a changed entry's name and badge. Null leaves the name in its normal color. */
@Composable
internal fun gitStatusColor(status: VcsFileStatus?): Color? = when (status) {
    null -> null
    VcsFileStatus.MODIFIED, VcsFileStatus.RENAMED -> AppColors.eventSeverityAccentColor(EventSeverity.WARNING)
    VcsFileStatus.ADDED, VcsFileStatus.UNTRACKED -> AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS)
    VcsFileStatus.DELETED, VcsFileStatus.CONFLICTED -> AppColors.eventSeverityAccentColor(EventSeverity.ERROR)
}

/** Keep Git metadata secondary to the file or folder name when the row is narrow. */
@Composable
internal fun workspaceGitRowLabel(
    decoration: WorkspaceGitDecoration,
    modifier: Modifier = Modifier,
    name: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val hasRoomForBranch = maxWidth >= MIN_BRANCH_CHIP_WIDTH_FOR_NAME
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            name()
            decoration.repo?.takeIf { hasRoomForBranch }?.let { gitBranchChip(it) }
            when {
                decoration.status != null -> workspaceGitStatusBadge(decoration.status)
                decoration.folderHasChanges -> gitChangesDot()
            }
        }
    }
}

private val MIN_BRANCH_CHIP_WIDTH_FOR_NAME = 220.dp

@Composable
internal fun workspaceGitStatusBadge(status: VcsFileStatus) {
    val color = gitStatusColor(status) ?: return
    themedTooltip(text = stringResource(status.labelKey())) {
        Text(
            text = status.gitLetter(),
            style = AppTextStyles.caption,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = Spacing.micro),
        )
    }
}

@Composable
private fun gitChangesDot() {
    themedTooltip(text = stringResource("agents.workspace.git.folder.changes")) {
        Box(
            modifier = Modifier
                .padding(horizontal = Spacing.extraSmall)
                .size(6.dp)
                .background(
                    AppColors.eventSeverityAccentColor(EventSeverity.WARNING).copy(alpha = 0.8f),
                    CircleShape,
                ),
        )
    }
}

@Composable
private fun gitBranchChip(repo: VcsRepoInfo) {
    val branch = repo.branch ?: stringResource("agents.workspace.git.detached")
    val label = buildString {
        append(branch)
        if (repo.ahead > 0) append(" ↑").append(repo.ahead)
        if (repo.behind > 0) append(" ↓").append(repo.behind)
    }
    themedTooltip(text = stringResource("agents.workspace.git.branch.tooltip", branch, repo.ahead.toString(), repo.behind.toString())) {
        Text(
            text = label,
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 120.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
                .padding(horizontal = Spacing.extraSmall),
        )
    }
}

private fun VcsFileStatus.gitLetter(): String = when (this) {
    VcsFileStatus.MODIFIED -> "M"
    VcsFileStatus.ADDED -> "A"
    VcsFileStatus.DELETED -> "D"
    VcsFileStatus.RENAMED -> "R"
    VcsFileStatus.UNTRACKED -> "U"
    VcsFileStatus.CONFLICTED -> "C"
}

private fun VcsFileStatus.labelKey(): String = "agents.workspace.git.status.${name.lowercase()}"
