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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import io.askimo.core.vcs.VcsCommit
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
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import java.nio.file.Path
import java.text.NumberFormat

internal const val GIT_REPO_COMMITS_LIST_TEST_TAG = "agentGitRepoCommitsList"
internal const val GIT_REPO_COMMIT_DETAILS_TEST_TAG = "agentGitRepoCommitDetails"
internal const val GIT_REPO_COMMIT_FILES_TEST_TAG = "agentGitRepoCommitFiles"
internal const val GIT_REPO_COMPARE_FILES_TEST_TAG = "agentGitRepoCompareFiles"
internal const val GIT_REPO_COMPARE_DETAILS_TEST_TAG = "agentGitRepoCompareDetails"
internal const val GIT_REPO_COMPARE_UNCOMMITTED_TEST_TAG = "agentGitRepoCompareUncommitted"
internal const val GIT_REPO_CHANGES_LIST_TEST_TAG = "agentGitRepoChangesList"
internal const val GIT_REPO_CHANGES_DETAILS_TEST_TAG = "agentGitRepoChangesDetails"

/** Shown for an empty diff outside a single commit, where "this commit" would not fit. */
private const val NO_DIFF_KEY = "agents.workspace.gitRepo.changes.noDiff"

private val FILE_LIST_MAX_HEIGHT = 160.dp

/**
 * The commits of [state] on the left; on the right, the selected commit's header, its changed files, and the selected
 * file's diff. The diff's line numbers belong to the commit, not to the file on disk, so double-clicking a line does
 * nothing. [emptyText] is shown when the list is complete and empty. [onOpenCommitInTerminal] closes the dialog and
 * shows the commit in the terminal.
 */
@Composable
internal fun gitRepoCommitsPane(
    state: GitRepoLogState,
    emptyText: String,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
    modifier: Modifier = Modifier,
) {
    gitSplitPane(
        modifier = modifier,
        list = { listModifier ->
            Column(modifier = listModifier.padding(end = Spacing.small)) {
                if (state.commits.isEmpty()) {
                    gitRepoEmptyCommitList(state, emptyText)
                } else {
                    gitCommitList(
                        commits = state.commits,
                        selectedId = state.selected?.id,
                        onSelect = state::select,
                        onMoveSelection = state::moveSelection,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        testTag = GIT_REPO_COMMITS_LIST_TEST_TAG,
                        footer = {
                            gitHistoryStatusRow(
                                status = state.status,
                                found = state.commits.size,
                                isShallow = false,
                                onStop = state::stop,
                                onLoadMore = state::loadMore,
                            )
                        },
                    )
                }
            }
        },
        details = { detailsModifier ->
            Column(
                modifier = detailsModifier.testTag(GIT_REPO_COMMIT_DETAILS_TEST_TAG),
                verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                val commit = state.selected
                if (commit != null) {
                    gitCommitHeader(commit, onOpenInTerminal = { onOpenCommitInTerminal(commit) })
                    gitRepoCommitFiles(state)
                    gitRepoFileDiff(state, onOpenInTerminal = { onOpenCommitInTerminal(commit) })
                } else if (state.commits.isNotEmpty()) {
                    gitHistoryMessage(stringResource("agents.editor.gitHistory.selectCommit"))
                }
            }
        },
    )
}

@Composable
private fun gitRepoEmptyCommitList(state: GitRepoLogState, emptyText: String) {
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

@Composable
private fun gitRepoCommitFiles(state: GitRepoLogState) {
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
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.small),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource("agents.workspace.gitRepo.files.count", format.format(files.value.size)),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                folderToggle?.let { (label, onClick) ->
                    TextButton(
                        onClick = onClick,
                        modifier = Modifier.weight(1f, fill = false).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(text = label, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    }
                }
            }
            gitRepoFileList(
                files = files.value,
                selected = state.selectedFile,
                onSelect = state::selectFile,
                onMoveSelection = state::moveFileSelection,
                modifier = Modifier.fillMaxWidth().heightIn(max = FILE_LIST_MAX_HEIGHT),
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

/** A list of changed files for the keyboard too: Up and Down move the selection. */
@Composable
private fun gitRepoFileList(
    files: List<VcsChangedFile>,
    selected: VcsChangedFile?,
    onSelect: (VcsChangedFile) -> Unit,
    onMoveSelection: (Int) -> Unit,
    modifier: Modifier,
    testTag: String,
) {
    gitKeyboardList(
        items = files,
        selectedIndex = files.indexOf(selected),
        onMoveSelection = onMoveSelection,
        modifier = modifier,
        testTag = testTag,
    ) { focusRequester ->
        items(files) { file ->
            gitRepoFileRow(
                file = file,
                selected = file == selected,
                onClick = {
                    focusRequester.requestFocus()
                    onSelect(file)
                },
            )
        }
    }
}

/**
 * A lazy list for the keyboard too: Up and Down call [onMoveSelection], and the list scrolls to the item at
 * [selectedIndex] when the selection or [items] change. A row's click must request focus with the [FocusRequester]
 * that [content] gets, so the keys work after a click.
 */
@Composable
private fun gitKeyboardList(
    items: List<*>,
    selectedIndex: Int,
    onMoveSelection: (Int) -> Unit,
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
                .onPreviewKeyEvent { event ->
                    val delta = when (event.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> 0
                    }
                    if (event.type == KeyEventType.KeyDown && delta != 0) onMoveSelection(delta)
                    delta != 0
                }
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
private fun gitRepoFileRow(file: VcsChangedFile, selected: Boolean, onClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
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
        workspaceGitStatusBadge(file.status())
        Text(
            text = file.previousPath?.let { "$it → ${file.path}" } ?: file.path,
            style = AppTextStyles.body,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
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
}

/** The status the file tree would show for this change, for its letter, color and tooltip. */
private fun VcsChangedFile.status(): VcsFileStatus = when (change) {
    'A', 'C' -> VcsFileStatus.ADDED
    'D' -> VcsFileStatus.DELETED
    'R' -> VcsFileStatus.RENAMED
    else -> VcsFileStatus.MODIFIED
}

@Composable
private fun ColumnScope.gitRepoFileDiff(state: GitRepoLogState, onOpenInTerminal: () -> Unit) {
    val file = state.selectedFile ?: return
    gitRepoPatch(filePath = file.path, patch = state.patch, onRetry = state::retryPatch, onOpenInTerminal = onOpenInTerminal)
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
 * The Compare view's pane: a header with the totals of [state]'s range, the Include uncommitted changes toggle and Add
 * Branch Diff to Agent; below it, the changed files on the left and the selected file's diff on the right.
 * Double-clicking a diff line opens it in the editor only when the new side is the working tree; otherwise the line
 * numbers belong to `HEAD`, not to the file on disk. [onOpenFile] closes the dialog and opens a working-tree file.
 */
@Composable
internal fun gitRepoComparePane(
    state: GitRepoCompareState,
    targetName: String,
    onOpenFile: (Path, line: Int?) -> Unit,
    onAddToAgent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        gitRepoCompareHeader(state, onAddToAgent)
        gitSplitPane(
            modifier = Modifier.fillMaxWidth().weight(1f),
            list = { listModifier ->
                Column(modifier = listModifier.padding(end = Spacing.small)) { gitRepoCompareFiles(state, targetName) }
            },
            details = { detailsModifier ->
                Column(modifier = detailsModifier.testTag(GIT_REPO_COMPARE_DETAILS_TEST_TAG)) { gitRepoCompareDiff(state, onOpenFile) }
            },
        )
    }
}

@Composable
private fun gitRepoCompareHeader(state: GitRepoCompareState, onAddToAgent: () -> Unit) {
    val files = (state.files as? VcsRepoResult.Ok)?.value
    val canAdd = !files.isNullOrEmpty() && !state.isPreparingAttachment
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(
            text = files?.let { gitRepoCompareSummary(it, state.range?.mergeBase.orEmpty()) }.orEmpty(),
            style = AppTextStyles.body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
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

@Composable
private fun ColumnScope.gitRepoCompareFiles(state: GitRepoCompareState, targetName: String) {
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
                onSelect = state::selectFile,
                onMoveSelection = state::moveFileSelection,
                modifier = Modifier.fillMaxWidth().weight(1f),
                testTag = GIT_REPO_COMPARE_FILES_TEST_TAG,
            )
        }
    }
}

@Composable
private fun ColumnScope.gitRepoCompareDiff(state: GitRepoCompareState, onOpenFile: (Path, line: Int?) -> Unit) {
    val file = state.selectedFile ?: return
    val path = state.repoRoot.resolve(file.path)
    val isDeleted = file.change == 'D'
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(
            text = file.path,
            style = AppTextStyles.itemTitle,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
        if (!isDeleted) {
            TextButton(onClick = { onOpenFile(path, null) }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(stringResource("agents.workspace.gitRepo.openFile"))
            }
        }
    }
    gitRepoPatch(
        filePath = file.path,
        patch = state.patch,
        onRetry = state::retryPatch,
        onOpenLine = if (state.isIncludingUncommitted && !isDeleted) { line -> onOpenFile(path, line) } else null,
        blankMessageKey = NO_DIFF_KEY,
    )
}

/**
 * The Changes view's pane: the uncommitted changes of [state] in groups on the left, and the selected row's diff on the
 * right (§4.5). Double-clicking a row or Open File opens the file. Double-clicking a diff line opens the file at that
 * line only when the diff's new side is the working tree: Not staged and Conflicts, not Staged. [onOpenFile] closes the
 * dialog and opens a working-tree file.
 */
@Composable
internal fun gitRepoChangesPane(
    state: GitRepoChangesState,
    onOpenFile: (Path, line: Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    gitSplitPane(
        modifier = modifier,
        list = { listModifier ->
            Column(modifier = listModifier.padding(end = Spacing.small)) {
                gitRepoChangeRows(state, onOpen = { row -> onOpenFile(state.repoRoot.resolve(row.path), null) })
            }
        },
        details = { detailsModifier ->
            Column(modifier = detailsModifier.testTag(GIT_REPO_CHANGES_DETAILS_TEST_TAG)) { gitRepoChangeDiff(state, onOpenFile) }
        },
    )
}

@Composable
private fun ColumnScope.gitRepoChangeRows(state: GitRepoChangesState, onOpen: (GitChangeRow) -> Unit) {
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
                onSelect = state::select,
                onMoveSelection = state::moveSelection,
                onOpen = onOpen,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}

/** The rows under a header per group. Double-clicking a row whose file is on disk opens it. */
@Composable
private fun gitChangeList(
    rows: List<GitChangeRow>,
    selected: GitChangeRow?,
    onSelect: (GitChangeRow) -> Unit,
    onMoveSelection: (Int) -> Unit,
    onOpen: (GitChangeRow) -> Unit,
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
        modifier = modifier,
        testTag = GIT_REPO_CHANGES_LIST_TEST_TAG,
    ) { focusRequester ->
        groups.forEach { (group, groupRows) ->
            item { gitChangeGroupHeader(group, groupRows.size) }
            items(groupRows) { row ->
                gitChangeRow(
                    row = row,
                    selected = row == selected,
                    onClick = {
                        focusRequester.requestFocus()
                        onSelect(row)
                    },
                    onDoubleClick = { if (row.canOpen) onOpen(row) },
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
private fun gitChangeRow(row: GitChangeRow, selected: Boolean, onClick: () -> Unit, onDoubleClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    // Read when the second press comes, so the detector keeps running while the first click recomposes the row.
    val currentOnDoubleClick by rememberUpdatedState(onDoubleClick)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .pointerInput(Unit) { detectDoubleClick { currentOnDoubleClick() } }
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        workspaceGitStatusBadge(row.status)
        Text(
            text = row.previousPath?.let { "$it → ${row.shownPath}" } ?: row.shownPath,
            style = AppTextStyles.body,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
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
private suspend fun PointerInputScope.detectDoubleClick(onDoubleClick: () -> Unit) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    if (currentEvent.buttons.isPrimaryPressed && waitForUpOrCancellation(PointerEventPass.Initial) != null) {
        val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        }
        if (second != null && currentEvent.buttons.isPrimaryPressed) onDoubleClick()
    }
}

@Composable
private fun ColumnScope.gitRepoChangeDiff(state: GitRepoChangesState, onOpenFile: (Path, line: Int?) -> Unit) {
    val row = state.selected ?: return
    val path = state.repoRoot.resolve(row.path)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(
            text = row.shownPath,
            style = AppTextStyles.itemTitle,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
        if (row.canOpen) {
            TextButton(onClick = { onOpenFile(path, null) }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(stringResource("agents.workspace.gitRepo.openFile"))
            }
        }
    }
    if (row.group == GitChangeGroup.UNTRACKED) {
        val key = if (row.entry.isDirectory) "agents.workspace.gitRepo.changes.newFolder" else "agents.workspace.gitRepo.changes.newFile"
        gitHistoryMessage(stringResource(key))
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
