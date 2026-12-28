/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import io.askimo.ui.agent.git.state.GitRepoColumnFocus
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Cursor

internal const val GIT_REPO_BRANCHES_COLUMN_TEST_TAG = "agentGitRepoBranchesColumn"
internal const val GIT_REPO_HISTORY_COLUMN_TEST_TAG = "agentGitRepoHistoryColumn"
internal const val GIT_REPO_FILES_COLUMN_TEST_TAG = "agentGitRepoFilesColumn"
internal const val GIT_REPO_DIFF_COLUMN_TEST_TAG = "agentGitRepoDiffColumn"
internal const val GIT_REPO_BRANCHES_STRIP_TEST_TAG = "agentGitRepoBranchesStrip"
internal const val GIT_REPO_DIFF_STRIP_TEST_TAG = "agentGitRepoDiffStrip"
internal const val GIT_REPO_BRANCHES_DIVIDER_TEST_TAG = "agentGitRepoBranchesDivider"
internal const val GIT_REPO_HISTORY_DIVIDER_TEST_TAG = "agentGitRepoHistoryDivider"
internal const val GIT_REPO_FILES_DIVIDER_TEST_TAG = "agentGitRepoFilesDivider"

internal val GIT_REPO_COLUMN_STRIP_WIDTH = 28.dp
internal val GIT_REPO_COLUMN_DIVIDER_WIDTH = 4.dp
internal val GIT_REPO_BRANCHES_DEFAULT_WIDTH = 200.dp
internal val GIT_REPO_BRANCHES_MIN_WIDTH = 150.dp
internal val GIT_REPO_HISTORY_DEFAULT_WIDTH = 300.dp
internal val GIT_REPO_HISTORY_MIN_WIDTH = 220.dp
internal val GIT_REPO_FILES_DEFAULT_WIDTH = 260.dp
internal val GIT_REPO_FILES_MIN_WIDTH = 160.dp
internal val GIT_REPO_DIFF_MIN_WIDTH = 160.dp

internal data class GitRepoColumnWidths(val branches: Dp, val history: Dp, val files: Dp, val diff: Dp)

/**
 * The widths of the four columns in [total], after the three dividers, when [focus] names the open outer column and the
 * other is a strip, for the widths the user chose. With the diff open, the files keep the width the user chose, and the
 * diff takes the rest: when the files do not fit, the diff gives way first, down to its minimum, then the history, down
 * to its own. With the branches open, the files take the rest: the history gives way first, then the branches, each
 * down to its minimum, so the files keep theirs. When even the minimums do not fit, the columns shrink below them.
 */
internal fun gitRepoColumnWidths(total: Dp, focus: GitRepoColumnFocus, branches: Dp, history: Dp, files: Dp): GitRepoColumnWidths {
    val strip = GIT_REPO_COLUMN_STRIP_WIDTH
    val rest = total - GIT_REPO_COLUMN_DIVIDER_WIDTH * 3 - strip
    return when (focus) {
        GitRepoColumnFocus.DIFF -> {
            val f = files.fit(GIT_REPO_FILES_MIN_WIDTH, rest - GIT_REPO_HISTORY_MIN_WIDTH - GIT_REPO_DIFF_MIN_WIDTH)
            val h = history.fit(GIT_REPO_HISTORY_MIN_WIDTH, rest - f - GIT_REPO_DIFF_MIN_WIDTH)
            GitRepoColumnWidths(strip, h, f, (rest - h - f).coerceAtLeast(0.dp))
        }

        GitRepoColumnFocus.BRANCHES -> {
            val b = branches.fit(GIT_REPO_BRANCHES_MIN_WIDTH, rest - GIT_REPO_HISTORY_MIN_WIDTH - GIT_REPO_FILES_MIN_WIDTH)
            val h = history.fit(GIT_REPO_HISTORY_MIN_WIDTH, rest - b - GIT_REPO_FILES_MIN_WIDTH)
            GitRepoColumnWidths(b, h, (rest - b - h).coerceAtLeast(0.dp), strip)
        }
    }
}

/** This width between [min] and [max]; [max] wins when they cross, and nothing goes below zero. */
private fun Dp.fit(min: Dp, max: Dp): Dp {
    val upper = max.coerceAtLeast(0.dp)
    return coerceIn(min.coerceAtMost(upper), upper)
}

private fun lerp(start: GitRepoColumnWidths, stop: GitRepoColumnWidths, fraction: Float) = GitRepoColumnWidths(
    branches = lerp(start.branches, stop.branches, fraction),
    history = lerp(start.history, stop.history, fraction),
    files = lerp(start.files, stop.files, fraction),
    diff = lerp(start.diff, stop.diff, fraction),
)

/**
 * The Repository dialog's four columns, [branches], [history], [files] and [diff], split by draggable dividers that run
 * the full height. Of the outer columns only the one [focus] names is open, at any width; the other collapses to a thin
 * strip, which slides it open again when clicked and [onFocusChange] gets the other focus; the columns slide between
 * the two layouts. A divider beside a strip does not drag. The widths the user drags to last until the dialog closes.
 */
@Composable
internal fun gitRepoColumns(
    focus: GitRepoColumnFocus,
    onFocusChange: (GitRepoColumnFocus) -> Unit,
    modifier: Modifier = Modifier,
    branches: @Composable () -> Unit,
    history: @Composable () -> Unit,
    files: @Composable () -> Unit,
    diff: @Composable () -> Unit,
) {
    var branchesWidth by rememberSaveable(stateSaver = DpSaver) { mutableStateOf(GIT_REPO_BRANCHES_DEFAULT_WIDTH) }
    var historyWidth by rememberSaveable(stateSaver = DpSaver) { mutableStateOf(GIT_REPO_HISTORY_DEFAULT_WIDTH) }
    var filesWidth by rememberSaveable(stateSaver = DpSaver) { mutableStateOf(GIT_REPO_FILES_DEFAULT_WIDTH) }
    val progress by animateFloatAsState(targetValue = if (focus == GitRepoColumnFocus.BRANCHES) 1f else 0f, label = "gitRepoColumns")
    BoxWithConstraints(modifier = modifier) {
        fun widths(open: GitRepoColumnFocus) = gitRepoColumnWidths(maxWidth, open, branchesWidth, historyWidth, filesWidth)
        val diffOpen = widths(GitRepoColumnFocus.DIFF)
        val branchesOpen = widths(GitRepoColumnFocus.BRANCHES)
        val shown = lerp(diffOpen, branchesOpen, progress)
        val isBranchesOpen = focus == GitRepoColumnFocus.BRANCHES
        val isDiffOpen = focus == GitRepoColumnFocus.DIFF
        Row(modifier = Modifier.fillMaxSize()) {
            // While a column slides, its content keeps the width it has when open, and the column clips it.
            gitRepoSlidingColumn(
                width = shown.branches,
                contentWidth = branchesOpen.branches,
                isStrip = progress == 0f,
                contentAlignment = Alignment.End,
                modifier = Modifier.testTag(GIT_REPO_BRANCHES_COLUMN_TEST_TAG),
                strip = {
                    gitRepoColumnStrip(
                        label = stringResource("agents.workspace.gitRepo.branches.show"),
                        icon = Icons.Default.AccountTree,
                        chevron = Icons.Default.ChevronRight,
                        testTag = GIT_REPO_BRANCHES_STRIP_TEST_TAG,
                        placement = TooltipPlacement.RIGHT,
                        onClick = { onFocusChange(GitRepoColumnFocus.BRANCHES) },
                    )
                },
                content = { Box(modifier = Modifier.fillMaxSize().padding(end = Spacing.small)) { branches() } },
            )
            gitRepoColumnDivider(
                testTag = GIT_REPO_BRANCHES_DIVIDER_TEST_TAG,
                onDrag = if (isBranchesOpen) { dx -> branchesWidth = (shown.branches + dx).coerceAtLeast(GIT_REPO_BRANCHES_MIN_WIDTH) } else null,
            )
            Box(
                modifier = Modifier
                    .width(shown.history)
                    .fillMaxHeight()
                    .padding(horizontal = Spacing.small)
                    .testTag(GIT_REPO_HISTORY_COLUMN_TEST_TAG),
            ) { history() }
            gitRepoColumnDivider(
                testTag = GIT_REPO_HISTORY_DIVIDER_TEST_TAG,
                onDrag = { dx -> historyWidth = (shown.history + dx).coerceAtLeast(GIT_REPO_HISTORY_MIN_WIDTH) },
            )
            Box(
                modifier = Modifier
                    .width(shown.files)
                    .fillMaxHeight()
                    .padding(horizontal = Spacing.small)
                    .testTag(GIT_REPO_FILES_COLUMN_TEST_TAG),
            ) { files() }
            gitRepoColumnDivider(
                testTag = GIT_REPO_FILES_DIVIDER_TEST_TAG,
                onDrag = if (isDiffOpen) { dx -> filesWidth = (shown.files + dx).coerceAtLeast(GIT_REPO_FILES_MIN_WIDTH) } else null,
            )
            gitRepoSlidingColumn(
                width = shown.diff,
                contentWidth = diffOpen.diff,
                isStrip = progress == 1f,
                contentAlignment = Alignment.Start,
                modifier = Modifier.testTag(GIT_REPO_DIFF_COLUMN_TEST_TAG),
                strip = {
                    gitRepoColumnStrip(
                        label = stringResource("agents.workspace.gitRepo.diff.show"),
                        icon = Icons.Default.Difference,
                        chevron = Icons.Default.ChevronLeft,
                        testTag = GIT_REPO_DIFF_STRIP_TEST_TAG,
                        placement = TooltipPlacement.LEFT,
                        onClick = { onFocusChange(GitRepoColumnFocus.DIFF) },
                    )
                },
                content = { Box(modifier = Modifier.fillMaxSize().padding(start = Spacing.small)) { diff() } },
            )
        }
    }
}

/**
 * An outer column [width] wide: its [strip] once collapsed, or else its [content], laid out [contentWidth] wide and
 * clipped, so it slides under the divider rather than squeezing. [contentAlignment] is the side that stays by the divider.
 */
@Composable
private fun gitRepoSlidingColumn(
    width: Dp,
    contentWidth: Dp,
    isStrip: Boolean,
    contentAlignment: Alignment.Horizontal,
    modifier: Modifier,
    strip: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.width(width).fillMaxHeight().clipToBounds()) {
        if (isStrip) {
            strip()
        } else {
            Box(modifier = Modifier.wrapContentWidth(contentAlignment, unbounded = true).width(contentWidth).fillMaxHeight()) { content() }
        }
    }
}

/** A divider the full height of the columns; it drags only with [onDrag], which gets each move. */
@Composable
private fun gitRepoColumnDivider(testTag: String, onDrag: ((Dp) -> Unit)?) {
    // Read on each move: the drag outlives the composition that started it.
    val currentOnDrag by rememberUpdatedState(onDrag)
    val drag = if (onDrag != null) {
        Modifier
            .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    currentOnDrag?.invoke(dragAmount.x.toDp())
                }
            }
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .width(GIT_REPO_COLUMN_DIVIDER_WIDTH)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant)
            .testTag(testTag)
            .then(drag),
    )
}

/** A collapsed column: its [icon] and a [chevron] toward where it opens, with [label] as its tooltip, on the [placement] side. */
@Composable
private fun gitRepoColumnStrip(
    label: String,
    icon: ImageVector,
    chevron: ImageVector,
    testTag: String,
    placement: TooltipPlacement,
    onClick: () -> Unit,
) {
    themedTooltip(text = label, placement = placement, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(role = Role.Button, onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = label }
                .testTag(testTag)
                .padding(top = Spacing.small),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            val tint = MaterialTheme.colorScheme.onSurfaceVariant
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Icon(chevron, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
    }
}
