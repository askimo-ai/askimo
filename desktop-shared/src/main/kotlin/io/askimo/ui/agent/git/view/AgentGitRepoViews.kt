/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsChangedFile
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.diff.GitDiffTruncation
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.GitBranchDiffProblem
import io.askimo.ui.agent.git.model.GitChangeGroup
import io.askimo.ui.agent.git.model.GitChangeRow
import io.askimo.ui.agent.git.model.isBinaryGitPatch
import io.askimo.ui.agent.git.state.GitHistoryStatus
import io.askimo.ui.agent.git.state.GitRepoChangesState
import io.askimo.ui.agent.git.state.GitRepoCompareState
import io.askimo.ui.agent.git.state.GitRepoLogState
import io.askimo.ui.agent.git.state.GitUntrackedFilePreview
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import java.io.File
import java.nio.file.Path
import java.text.NumberFormat

internal const val GIT_REPO_COMMITS_LIST_TEST_TAG = "agentGitRepoCommitsList"
internal const val GIT_REPO_COMMIT_FILES_TEST_TAG = "agentGitRepoCommitFiles"
internal const val GIT_REPO_COMPARE_FILES_TEST_TAG = "agentGitRepoCompareFiles"
internal const val GIT_REPO_COMPARE_UNCOMMITTED_TEST_TAG = "agentGitRepoCompareUncommitted"
internal const val GIT_REPO_CHANGES_LIST_TEST_TAG = "agentGitRepoChangesList"

/** Shown for an empty diff outside a single commit, where "this commit" would not fit. */
private const val NO_DIFF_KEY = "agents.workspace.gitRepo.changes.noDiff"

/** The message in place of an empty commit list of [state]: loading, [emptyText] once complete, or why it stopped. */
@Composable
internal fun gitRepoEmptyCommitList(state: GitRepoLogState, emptyText: String) {
    val retry = stringResource("agents.editor.gitHistory.retry") to state::loadMore
    when (state.status) {
        GitHistoryStatus.IDLE, GitHistoryStatus.SEARCHING -> gitHistoryMessage(
            text = stringResource("agents.editor.gitHistory.loading"),
            loading = true,
            action = (stringResource("agents.editor.gitHistory.stop") to state::stop).takeIf { state.status == GitHistoryStatus.SEARCHING },
        )

        GitHistoryStatus.COMPLETE, GitHistoryStatus.NOT_TRACKED -> gitHistoryMessage(emptyText)

        // Stopped before the first commit arrived.
        GitHistoryStatus.PAUSED -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.stopped"), action = retry)

        GitHistoryStatus.TIMED_OUT -> gitHistoryMessage(stringResource("agents.editor.gitHistory.timeout"), action = retry)

        GitHistoryStatus.UNAVAILABLE -> gitHistoryMessage(stringResource("agents.editor.gitHistory.unavailable"), action = retry)
    }
}

/**
 * The Files column for the commit [state] selected: [header], the number of files it changed, the folder toggle and
 * the files. Choosing a file, or Right in the list, calls [onShowDiff]; a file's menu opens it on disk with [onOpenFile]
 * and shows its history with [onShowHistory].
 */
@Composable
internal fun ColumnScope.gitRepoCommitFiles(
    state: GitRepoLogState,
    onShowDiff: () -> Unit,
    onOpenFile: (Path) -> Unit,
    onShowHistory: (Path) -> Unit,
    header: @Composable ColumnScope.() -> Unit,
) {
    if (state.selected == null) return
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small), content = header)
    val folderToggle = gitRepoFolderToggle(state)
    when (val files = state.files) {
        null -> Box(modifier = Modifier.fillMaxWidth().padding(Spacing.small), contentAlignment = Alignment.Center) {
            AppComponents.loadingSpinner(size = 16.dp)
        }

        is VcsRepoResult.Failed -> gitHistoryMessage(
            text = stringResource("agents.workspace.gitRepo.failed", files.message),
            action = stringResource("action.retry") to state::retryFiles,
        )

        VcsRepoResult.Unavailable -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.unavailable"))

        is VcsRepoResult.Ok -> if (files.value.isEmpty()) {
            gitHistoryMessage(stringResource("agents.workspace.gitRepo.files.empty"), action = folderToggle)
        } else {
            val format = remember { NumberFormat.getIntegerInstance() }
            Text(
                text = stringResource("agents.workspace.gitRepo.files.count", format.format(files.value.size)),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            )
            // Under the count, not beside it: the column is narrow and the label would be cut.
            folderToggle?.let { (label, onClick) ->
                TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = Spacing.small).pointerHoverIcon(PointerIcon.Hand)) {
                    Text(text = label, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
            }
            gitRepoFileList(
                files = files.value,
                selected = state.selectedFile,
                onSelect = { file ->
                    state.selectFile(file)
                    onShowDiff()
                },
                onMoveSelection = state::moveFileSelection,
                onRight = onShowDiff,
                repoRoot = state.repoRoot,
                onOpenFile = onOpenFile,
                onShowHistory = onShowHistory,
                modifier = Modifier.fillMaxWidth().weight(1f),
                testTag = GIT_REPO_COMMIT_FILES_TEST_TAG,
            )
        }
    }
}

/**
 * In a folder's History, the action that lists every file the selected commit changed, or only those in the folder
 * again; null for a list without a folder.
 */
@Composable
private fun gitRepoFolderToggle(state: GitRepoLogState): Pair<String, () -> Unit>? {
    val folder = state.query?.folder
    if (folder.isNullOrEmpty()) return null
    return if (state.isShowingAllFiles) {
        stringResource("agents.workspace.gitRepo.history.folderFiles", folder) to { state.showAllFiles(false) }
    } else {
        stringResource("agents.workspace.gitRepo.history.allFiles") to { state.showAllFiles(true) }
    }
}

/**
 * A list of changed files for the keyboard too: Up and Down move the selection, and Right calls [onRight]. A row's
 * right-click menu has the file's actions on disk under [repoRoot], where Open File calls [onOpenFile], and Show File
 * History calls [onShowHistory].
 */
@Composable
private fun gitRepoFileList(
    files: List<VcsChangedFile>,
    selected: VcsChangedFile?,
    onSelect: (VcsChangedFile) -> Unit,
    onMoveSelection: (Int) -> Unit,
    onRight: () -> Unit,
    repoRoot: Path,
    onOpenFile: (Path) -> Unit,
    onShowHistory: (Path) -> Unit,
    modifier: Modifier,
    testTag: String,
) {
    gitKeyboardList(
        items = files,
        selectedIndex = files.indexOf(selected),
        onMoveSelection = onMoveSelection,
        onRight = onRight,
        modifier = modifier,
        testTag = testTag,
    ) { focusRequester ->
        items(files) { file ->
            val path = repoRoot.resolve(file.path)
            gitRepoFileRow(
                file = file,
                selected = file == selected,
                onClick = {
                    focusRequester.requestFocus()
                    onSelect(file)
                },
                menuEntries = { gitFileMenuEntries(path.toFile(), onOpenFile = { onOpenFile(path) }, onShowHistory = { onShowHistory(path) }) },
            )
        }
    }
}

/**
 * A lazy list for the keyboard too: Up and Down call [onMoveSelection], Right calls [onRight], and the list scrolls to
 * the item at [selectedIndex] when the selection or [items] change. A row's click must request focus with the
 * [FocusRequester] that [content] gets, so the keys work after a click.
 */
@Composable
private fun gitKeyboardList(
    items: List<*>,
    selectedIndex: Int,
    onMoveSelection: (Int) -> Unit,
    onRight: () -> Unit,
    modifier: Modifier,
    testTag: String,
    content: LazyListScope.(FocusRequester) -> Unit,
) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(items, selectedIndex) { listState.reveal(selectedIndex) }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
                .focusRequester(focusRequester)
                .gitListKeys(onMoveSelection, onRight = onRight)
                .focusable(),
        ) {
            content(focusRequester)
        }
        // Sized after the list, so a short list does not take the whole height.
        Box(modifier = Modifier.matchParentSize()) {
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
private fun gitRepoFileRow(
    file: VcsChangedFile,
    selected: Boolean,
    onClick: () -> Unit,
    menuEntries: @Composable () -> List<AppContextMenuItem>,
) {
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    val menu = remember { GitRowMenu() }
    gitRowWithMenu(menu, entries = menuEntries, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(background)
                .clickable(onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = Spacing.small, vertical = Spacing.micro),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            overflowTooltipText(
                text = file.previousPath?.let { "$it → ${file.path}" } ?: file.path,
                style = AppTextStyles.body,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f),
            )
            gitFileLineCounts(file)
            workspaceGitStatusBadge(file.status())
        }
    }
}

/** [file]'s added and removed lines, or Binary when git counts none. */
@Composable
private fun gitFileLineCounts(file: VcsChangedFile) {
    val added = file.added
    val removed = file.removed
    if (added != null && removed != null) {
        gitChangeCounts(added, removed)
    } else {
        Text(
            text = stringResource("agents.workspace.gitRepo.files.binary"),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The status the file tree would show for this change, for its letter, color and tooltip. */
private fun VcsChangedFile.status(): VcsFileStatus = when (change) {
    'A', 'C' -> VcsFileStatus.ADDED
    'D' -> VcsFileStatus.DELETED
    'R' -> VcsFileStatus.RENAMED
    else -> VcsFileStatus.MODIFIED
}

/**
 * The Diff column for the file [state] selected in its commit. The line numbers belong to the commit, not to the file
 * on disk, so double-clicking a line does nothing. [onOpenInTerminal] is null for a commit git cannot show by itself.
 */
@Composable
internal fun ColumnScope.gitRepoCommitDiff(state: GitRepoLogState, onOpenInTerminal: (() -> Unit)?) {
    val file = state.selectedFile ?: return
    gitRepoDiffTitle(text = file.previousPath?.let { "$it → ${file.path}" } ?: file.path)
    gitRepoPatch(filePath = file.path, patch = state.patch, onRetry = state::retryPatch, onOpenInTerminal = onOpenInTerminal)
}

/** The path above a diff, with [onOpenFile] as Open File when the file is on disk. */
@Composable
private fun gitRepoDiffTitle(text: String, onOpenFile: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        overflowTooltipText(
            text = text,
            style = AppTextStyles.itemTitle,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
        if (onOpenFile != null) {
            TextButton(onClick = onOpenFile, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(stringResource("agents.workspace.gitRepo.openFile"))
            }
        }
    }
}

/**
 * The diff of one file, filling the rest of the column; [patch] is null while it loads. [blankMessageKey] is shown
 * when the diff is empty.
 */
@Composable
private fun ColumnScope.gitRepoPatch(
    filePath: String,
    patch: VcsCommitPatch?,
    onRetry: () -> Unit,
    onOpenLine: ((Int) -> Unit)? = null,
    onOpenInTerminal: (() -> Unit)? = null,
    blankMessageKey: String = "agents.editor.gitHistory.noChanges",
) {
    Box(modifier = Modifier.fillMaxWidth().weight(1f).padding(top = Spacing.small, bottom = Spacing.small)) {
        when (patch) {
            null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AppComponents.loadingSpinner() }

            is VcsCommitPatch.Text -> when {
                isBinaryGitPatch(patch.patch) -> gitHistoryMessage(stringResource("agents.editor.gitDiff.binaryChanged"))

                patch.patch.isBlank() -> gitHistoryMessage(stringResource(blankMessageKey))

                else -> gitDiffView(
                    filePath = filePath,
                    patch = patch.patch,
                    truncation = if (patch.isTruncated) {
                        GitDiffTruncation(patch.patch.count { it == '\n' }, patch.added ?: 0, patch.removed ?: 0)
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxSize(),
                    onOpenLine = onOpenLine,
                    onOpenInTerminal = onOpenInTerminal,
                )
            }

            VcsCommitPatch.TimedOut -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.timeout"),
                action = stringResource("agents.editor.gitHistory.retry") to onRetry,
            )

            VcsCommitPatch.Unavailable -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.unavailable"),
                action = stringResource("agents.editor.gitHistory.retry") to onRetry,
            )
        }
    }
}

/**
 * The Files column for Changes since the base: the totals of [state]'s range, the Include uncommitted changes toggle
 * and Add Branch Diff to Agent, stacked for the narrow column, then the changed files. Choosing a file, or Right in the
 * list, calls [onShowDiff]; a file's menu opens it on disk with [onOpenFile] and shows its history with [onShowHistory].
 */
@Composable
internal fun ColumnScope.gitRepoCompareFiles(
    state: GitRepoCompareState,
    targetName: String,
    onAddToAgent: () -> Unit,
    onShowDiff: () -> Unit,
    onOpenFile: (Path) -> Unit,
    onShowHistory: (Path) -> Unit,
) {
    gitRepoCompareHeader(state, onAddToAgent)
    val retry = stringResource("action.retry") to state::retryFiles
    when (val files = state.files) {
        null -> gitHistoryMessage(text = stringResource("agents.editor.gitHistory.loading"), loading = true)

        is VcsRepoResult.Failed -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.failed", files.message), action = retry)

        VcsRepoResult.Unavailable -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.unavailable"), action = retry)

        is VcsRepoResult.Ok -> if (files.value.isEmpty()) {
            gitHistoryMessage(stringResource("agents.workspace.gitRepo.empty.compare", targetName))
        } else {
            gitRepoFileList(
                files = files.value,
                selected = state.selectedFile,
                onSelect = { file ->
                    state.selectFile(file)
                    onShowDiff()
                },
                onMoveSelection = state::moveFileSelection,
                onRight = onShowDiff,
                repoRoot = state.repoRoot,
                onOpenFile = onOpenFile,
                onShowHistory = onShowHistory,
                modifier = Modifier.fillMaxWidth().weight(1f),
                testTag = GIT_REPO_COMPARE_FILES_TEST_TAG,
            )
        }
    }
}

@Composable
private fun gitRepoCompareHeader(state: GitRepoCompareState, onAddToAgent: () -> Unit) {
    val files = (state.files as? VcsRepoResult.Ok)?.value
    val canAdd = !files.isNullOrEmpty() && !state.isPreparingAttachment
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small)) {
        files?.let { list ->
            overflowTooltipText(
                text = gitRepoCompareSummary(list, state.range?.mergeBase.orEmpty()),
                style = AppTextStyles.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier
                .toggleable(value = state.isIncludingUncommitted, role = Role.Checkbox, onValueChange = state::includeUncommitted)
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag(GIT_REPO_COMPARE_UNCOMMITTED_TEST_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = state.isIncludingUncommitted, onCheckedChange = null)
            Text(text = stringResource("agents.workspace.gitRepo.compare.includeUncommitted"), style = AppTextStyles.body)
        }
        TextButton(
            onClick = onAddToAgent,
            enabled = canAdd,
            modifier = Modifier.pointerHoverIcon(if (canAdd) PointerIcon.Hand else PointerIcon.Default),
        ) {
            if (state.isPreparingAttachment) {
                AppComponents.loadingSpinner(size = 16.dp)
                Spacer(modifier = Modifier.width(Spacing.small))
            }
            Text(stringResource("agents.workspace.gitRepo.compare.addToAgent"))
        }
        state.attachmentProblem?.let { problem ->
            Text(
                text = stringResource(
                    when (problem) {
                        GitBranchDiffProblem.LIMIT_REACHED -> "agents.editor.gitDiff.attachmentLimit"
                        GitBranchDiffProblem.FAILED -> "agents.workspace.gitRepo.compare.addFailed"
                    },
                ),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** "24 files · +1,203 −310 since e2ca617". Binary files count as files but add no lines. */
@Composable
private fun gitRepoCompareSummary(files: List<VcsChangedFile>, mergeBase: String): String {
    val format = remember { NumberFormat.getIntegerInstance() }
    val added = format.format(files.sumOf { it.added ?: 0 })
    val removed = format.format(files.sumOf { it.removed ?: 0 })
    val base = mergeBase.take(GIT_SHORT_ID_LENGTH)
    return if (files.size == 1) {
        stringResource("agents.workspace.gitRepo.compare.summary.one", added, removed, base)
    } else {
        stringResource("agents.workspace.gitRepo.compare.summary", format.format(files.size), added, removed, base)
    }
}

/**
 * The Diff column for Changes since the base. Double-clicking a diff line opens it in the editor only when the new side
 * is the working tree; otherwise the line numbers belong to `HEAD`, not to the file on disk. [onOpenFile] closes the
 * dialog and opens a working-tree file.
 */
@Composable
internal fun ColumnScope.gitRepoCompareDiff(state: GitRepoCompareState, onOpenFile: (Path, line: Int?) -> Unit) {
    val file = state.selectedFile ?: return
    val path = state.repoRoot.resolve(file.path)
    val isDeleted = file.change == 'D'
    gitRepoDiffTitle(text = file.path, onOpenFile = { onOpenFile(path, null) }.takeUnless { isDeleted })
    gitRepoPatch(
        filePath = file.path,
        patch = state.patch,
        onRetry = state::retryPatch,
        onOpenLine = if (state.isIncludingUncommitted && !isDeleted) { line -> onOpenFile(path, line) } else null,
        blankMessageKey = NO_DIFF_KEY,
    )
}

/**
 * The Files column for the uncommitted changes of [state], in groups. Double-clicking a row whose file is on
 * disk, or its menu's Open File, calls [onOpen]; choosing a row, or Right in the list, calls [onShowDiff]; its menu's
 * Show File History calls [onShowHistory] with the file's path, which for a rename is the old one, the name `HEAD` has.
 * With [markResolved], the Conflicts rows get Mark Resolved; with [discard], every row's menu gets Remove, and the
 * Staged and Not staged rows of a file `HEAD` has Discard Changes.
 */
@Composable
internal fun ColumnScope.gitRepoChangeRows(
    state: GitRepoChangesState,
    onOpen: (GitChangeRow) -> Unit,
    onShowDiff: () -> Unit,
    onShowHistory: (Path) -> Unit,
    markResolved: GitMarkResolvedFlow? = null,
    discard: GitDiscardFlow? = null,
) {
    val retry = stringResource("action.retry") to state::retry
    when (val rows = state.rows) {
        null -> gitHistoryMessage(text = stringResource("agents.editor.gitHistory.loading"), loading = true)

        is VcsRepoResult.Failed -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.failed", rows.message), action = retry)

        VcsRepoResult.Unavailable -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.unavailable"), action = retry)

        is VcsRepoResult.Ok -> if (rows.value.isEmpty()) {
            gitHistoryMessage(stringResource("agents.workspace.gitRepo.empty.changes"))
        } else {
            gitChangeList(
                rows = rows.value,
                selected = state.selected,
                lineCounts = state::lineCounts,
                onSelect = { row ->
                    state.select(row)
                    onShowDiff()
                },
                onMoveSelection = state::moveSelection,
                onRight = onShowDiff,
                onOpen = onOpen,
                onShowHistory = onShowHistory,
                repoRoot = state.repoRoot,
                markResolved = markResolved,
                discard = discard,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}

/**
 * The rows under a header per group, each with the lines it adds and removes once [lineCounts] knows them.
 * Double-clicking a row whose file is on disk opens it. Each row's right-click menu has the file's actions on disk under
 * [repoRoot]; a Conflicts row also gets [markResolved]'s ✓, and Mark Resolved first in its menu. Every row's menu has
 * Show File History, which calls [onShowHistory], unless no commit has the file; it ends
 * with [discard]'s Discard Changes, where the row has it, and Remove.
 */
@Composable
private fun gitChangeList(
    rows: List<GitChangeRow>,
    selected: GitChangeRow?,
    lineCounts: (GitChangeRow) -> VcsChangedFile?,
    onSelect: (GitChangeRow) -> Unit,
    onMoveSelection: (Int) -> Unit,
    onRight: () -> Unit,
    onOpen: (GitChangeRow) -> Unit,
    onShowHistory: (Path) -> Unit,
    repoRoot: Path,
    markResolved: GitMarkResolvedFlow?,
    discard: GitDiscardFlow?,
    modifier: Modifier,
) {
    val groups = remember(rows) { rows.groupBy { it.group } }
    val rowIndex = rows.indexOf(selected)
    // Each group starts with its header, so the list's items before the selected row include one header per group up to its own.
    val selectedIndex = if (rowIndex < 0) -1 else rowIndex + rows.subList(0, rowIndex + 1).distinctBy { it.group }.size
    gitKeyboardList(
        items = rows,
        selectedIndex = selectedIndex,
        onMoveSelection = onMoveSelection,
        onRight = onRight,
        modifier = modifier,
        testTag = GIT_REPO_CHANGES_LIST_TEST_TAG,
    ) { focusRequester ->
        groups.forEach { (group, groupRows) ->
            item { gitChangeGroupHeader(group, groupRows.size) }
            items(groupRows) { row ->
                gitChangeRow(
                    row = row,
                    lineCounts = lineCounts(row),
                    selected = row == selected,
                    onClick = {
                        focusRequester.requestFocus()
                        onSelect(row)
                    },
                    onDoubleClick = { if (row.canOpen) onOpen(row) },
                    onOpenFile = { onOpen(row) }.takeIf { row.canOpen },
                    onShowHistory = { onShowHistory(repoRoot.resolve(row.previousPath ?: row.path)) },
                    file = repoRoot.resolve(row.path).toFile(),
                    markResolved = markResolved.takeIf { row.group == GitChangeGroup.CONFLICTS },
                    discard = discard,
                )
            }
        }
    }
}

@Composable
private fun gitChangeGroupHeader(group: GitChangeGroup, count: Int) {
    val format = remember { NumberFormat.getIntegerInstance() }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, top = Spacing.small, end = Spacing.small, bottom = Spacing.micro),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Text(text = stringResource(group.labelKey()), style = AppTextStyles.caption, color = color)
        Text(text = format.format(count), style = AppTextStyles.caption, color = color)
    }
}

private fun GitChangeGroup.labelKey(): String = when (this) {
    GitChangeGroup.CONFLICTS -> "agents.workspace.gitRepo.changes.conflicts"
    GitChangeGroup.STAGED -> "agents.workspace.gitRepo.changes.staged"
    GitChangeGroup.UNSTAGED -> "agents.workspace.gitRepo.changes.unstaged"
    GitChangeGroup.UNTRACKED -> "agents.workspace.gitRepo.changes.untracked"
}

@Composable
private fun gitChangeRow(
    row: GitChangeRow,
    lineCounts: VcsChangedFile?,
    selected: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onOpenFile: (() -> Unit)?,
    onShowHistory: () -> Unit,
    file: File,
    markResolved: GitMarkResolvedFlow?,
    discard: GitDiscardFlow?,
) {
    val menu = remember { GitRowMenu() }
    val entries: @Composable () -> List<AppContextMenuItem> = {
        markResolved?.let { gitMarkResolvedMenuEntries(it, row.path) }.orEmpty() +
            gitFileMenuEntries(file, onOpenFile, onShowHistory, hasHistory = row.hasHistory) +
            discard?.let { gitDiscardMenuEntries(it, row, file) }.orEmpty()
    }
    gitRowWithMenu(menu, entries = entries, modifier = Modifier.fillMaxWidth()) {
        gitChangeRowContent(row, lineCounts, selected, onClick, onDoubleClick, markResolved)
    }
}

@Composable
private fun gitChangeRowContent(
    row: GitChangeRow,
    lineCounts: VcsChangedFile?,
    selected: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    markResolved: GitMarkResolvedFlow?,
) {
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    // Read when the second press comes, so the detector keeps running while the first click recomposes the row.
    val currentOnDoubleClick by rememberUpdatedState(onDoubleClick)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .hoverable(interaction)
            .pointerInput(Unit) { detectDoubleClick { currentOnDoubleClick() } }
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        overflowTooltipText(
            text = row.previousPath?.let { "$it → ${row.shownPath}" } ?: row.shownPath,
            style = AppTextStyles.body,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
        lineCounts?.let { gitFileLineCounts(it) }
        if (markResolved != null && (selected || isHovered)) gitMarkResolvedButton(markResolved, row.path)
        workspaceGitStatusBadge(row.status)
    }
}

/** The row's path, with a `/` after a folder. */
private val GitChangeRow.shownPath: String
    get() = if (entry.isDirectory) "$path/" else path

/**
 * Calls [onDoubleClick] when a primary press follows a primary click within the double-tap timeout. It only watches
 * the events, so a click handler on the same element still runs at once on the first click, instead of waiting to see
 * whether a second one follows.
 */
internal suspend fun PointerInputScope.detectDoubleClick(onDoubleClick: () -> Unit) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    if (currentEvent.buttons.isPrimaryPressed && waitForUpOrCancellation(PointerEventPass.Initial) != null) {
        val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        }
        if (second != null && currentEvent.buttons.isPrimaryPressed) onDoubleClick()
    }
}

/**
 * The Diff column for the uncommitted change [state] selected. Double-clicking a diff line opens the file at that line
 * only when the diff's new side is the working tree: Not staged, Conflicts and Untracked, not Staged. [onOpenFile]
 * closes the dialog and opens a working-tree file.
 */
@Composable
internal fun ColumnScope.gitRepoChangeDiff(state: GitRepoChangesState, onOpenFile: (Path, line: Int?) -> Unit) {
    val row = state.selected ?: return
    val path = state.repoRoot.resolve(row.path)
    gitRepoDiffTitle(text = row.shownPath, onOpenFile = { onOpenFile(path, null) }.takeIf { row.canOpen })
    if (row.group == GitChangeGroup.UNTRACKED && row.entry.isDirectory) {
        gitHistoryMessage(stringResource("agents.workspace.gitRepo.changes.newFolder"))
    } else if (row.group == GitChangeGroup.UNTRACKED) {
        when (val preview = state.untrackedPreview) {
            null -> gitHistoryMessage(stringResource("agents.editor.gitHistory.loading"), loading = true)

            is GitUntrackedFilePreview.Text -> gitRepoPatch(
                filePath = row.path,
                patch = preview.patch,
                onRetry = state::retryPatch,
                onOpenLine = if (row.canOpen) { line -> onOpenFile(path, line) } else null,
                blankMessageKey = "agents.workspace.gitRepo.changes.newFile",
            )

            GitUntrackedFilePreview.Binary -> gitHistoryMessage(stringResource("file.viewer.binary"))

            GitUntrackedFilePreview.TooLarge -> gitHistoryMessage(
                text = stringResource("chat.attachment.preview.too.large"),
                action = stringResource("agents.editor.gitHistory.retry") to state::retryPatch,
            )

            is GitUntrackedFilePreview.Failed -> gitHistoryMessage(
                text = stringResource("file.viewer.error", preview.reason),
                action = stringResource("agents.editor.gitHistory.retry") to state::retryPatch,
            )
        }
    } else {
        gitRepoPatch(
            filePath = row.path,
            patch = state.patch,
            onRetry = state::retryPatch,
            // A staged diff numbers its lines as in the index, which can differ from the file on disk.
            onOpenLine = if (row.canOpen && row.group != GitChangeGroup.STAGED) { line -> onOpenFile(path, line) } else null,
            blankMessageKey = NO_DIFF_KEY,
        )
    }
}
