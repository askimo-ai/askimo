/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsTag
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.GitBranchDiffContext
import io.askimo.ui.agent.git.model.GitRepoCompareRange
import io.askimo.ui.agent.git.model.gitSwitchBranches
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.agent.git.state.GitRepoBranchSelection
import io.askimo.ui.agent.git.state.GitRepoBrowserState
import io.askimo.ui.agent.git.state.GitRepoChangesState
import io.askimo.ui.agent.git.state.GitRepoColumnFocus
import io.askimo.ui.agent.git.state.GitRepoCompareState
import io.askimo.ui.agent.git.state.GitRepoHistoryItem
import io.askimo.ui.agent.git.state.GitRepoLogState
import io.askimo.ui.agent.git.state.GitRepoUnpushedState
import io.askimo.ui.agent.git.state.asCommit
import io.askimo.ui.agent.git.state.upstreamOnlyCount
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.overflowTooltipText
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.CoroutineScope
import java.nio.file.Path

internal const val GIT_REPO_BASE_PICKER_TEST_TAG = "agentGitRepoBasePicker"
internal const val GIT_REPO_UNCOMMITTED_ROW_TEST_TAG = "agentGitRepoUncommittedRow"
internal const val GIT_REPO_SINCE_BASE_ROW_TEST_TAG = "agentGitRepoSinceBaseRow"
internal const val GIT_REPO_NOT_ON_BASE_FILTER_TEST_TAG = "agentGitRepoNotOnBaseFilter"
internal const val GIT_REPO_FOLDER_FILTER_TEST_TAG = "agentGitRepoFolderFilter"
internal const val GIT_REPO_HISTORY_SWITCH_TEST_TAG = "agentGitRepoHistorySwitch"
internal const val GIT_REPO_STASH_ENTRY_TEST_TAG = "agentGitRepoStashEntry"
internal const val GIT_REPO_UPSTREAM_ONLY_TEST_TAG = "agentGitRepoUpstreamOnly"
internal const val GIT_REPO_UPSTREAM_NOTE_TEST_TAG = "agentGitRepoUpstreamNote"
internal const val GIT_REPO_UPSTREAM_NOTE_SHOW_TEST_TAG = "agentGitRepoUpstreamNoteShow"
internal const val GIT_REPO_UPSTREAM_NOTE_PUSH_TEST_TAG = "agentGitRepoUpstreamNotePush"

private const val UNKNOWN_COUNT = "?"
private const val LOADING_COUNT = "…"

/**
 * The lists the Repository dialog's browser shows: the checked-out branch's commits, the commits only on its upstream
 * and those not pushed yet, another branch's commits, a stash's changes, the changes since the base, and the
 * uncommitted changes. Plain class kept by the dialog, so a summary that fails to reload does not drop them. Loads run
 * in [scope].
 */
@Stable
internal class GitRepoBrowserLists(vcs: WorkspaceVcsStatusProvider, repoRoot: Path, scope: CoroutineScope) {
    val head = GitRepoLogState(vcs, repoRoot, scope)
    val upstreamOnly = GitRepoLogState(vcs, repoRoot, scope)
    val unpushed = GitRepoUnpushedState(vcs.repository, repoRoot, scope)
    val branch = GitRepoLogState(vcs, repoRoot, scope)
    val stash = GitRepoLogState(vcs, repoRoot, scope)
    val compare = GitRepoCompareState(vcs.repository, repoRoot, scope)
    val changes = GitRepoChangesState(vcs.repository, repoRoot, scope)
}

/**
 * The Repository dialog's body for [summary]: four columns, Branches | History | Files | Diff (see [gitRepoColumns]).
 * The branches pick what History lists: the checked-out branch, with its uncommitted changes and its changes since the
 * base pinned above its commits; another branch's commits; or a stash. History picks what Files lists, and Files the
 * file whose diff shows; choosing a file, or Right in a list, opens the diff and collapses the branches, and Left in
 * the commits does the reverse. The lists reload after every summary load, so Refresh and a moved `HEAD` reload them.
 * [folder] is the folder the dialog was opened for, which "Only <folder>" filters the commits to. Switching, New branch
 * and a stash's commands hide while an operation is in progress, like the write actions, and [block] disables
 * them. [onOpenCommitInTerminal] shows a commit in the terminal, [onOpenFile] opens a working-tree file at an
 * optional line, [onAddToAgent] adds the branch diff, and [onRunInTerminal] runs a branch menu's Interactive Rebase
 * in a terminal with its title; the caller closes the dialog first.
 */
@Composable
internal fun gitRepoBrowser(
    browser: GitRepoBrowserState,
    lists: GitRepoBrowserLists,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    writes: GitWriteCoordinator,
    switch: GitSwitchFlow,
    block: GitWriteBlock?,
    folder: String?,
    workspaceRoot: Path,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
    onOpenFile: (Path, line: Int?) -> Unit,
    onAddToAgent: (AgentAttachment) -> Boolean,
    onRunInTerminal: (command: String, title: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val head = summary.headOid
    val version = state.summaryVersion
    // Loaded for the uncommitted count too. Once loaded for this summary, the pinned row counts its paths, so the two agree (S1).
    LaunchedEffect(lists.changes, head, version) { lists.changes.show(head, version) }
    val uncommitted = lists.changes.uncommittedCount(version) ?: state.uncommitted
    val selection = browser.selection
    // A branch, tag or stash stays selected only while its list has it, so the list loads even with branches collapsed.
    LaunchedEffect(browser, state.branches, state.tags, state.stashes) { browser.settle(state.branches, state.tags, state.stashes) }
    if (selection is GitRepoBranchSelection.Branch) LaunchedEffect(state) { state.loadBranches() }
    if (selection is GitRepoBranchSelection.Tag) LaunchedEffect(state) { state.loadTags() }
    if (selection is GitRepoBranchSelection.Stash) LaunchedEffect(state) { state.loadStashList() }
    val canWrite = summary.operation == null
    val scope = rememberCoroutineScope()
    val currentBlock by rememberUpdatedState(block)
    val markResolved = remember(writes) { GitMarkResolvedFlow(writes, scope) { currentBlock } }
    val currentOperation by rememberUpdatedState(summary.operation)
    val discard = remember(writes) { GitDiscardFlow(writes, blockOf = { currentBlock }, operationOf = { currentOperation }) }
    val shownItem = browser.shownItem(head, uncommitted, hasUpstreamOnly = summary.upstreamOnlyCount() > 0)
    gitRepoBrowserLoads(browser, lists, state, summary, shownItem, folder)
    val showDiff = { browser.focus = GitRepoColumnFocus.DIFF }
    gitRepoColumns(
        focus = browser.focus,
        onFocusChange = { browser.focus = it },
        modifier = modifier,
        branches = {
            gitRepoBranches(
                state = state,
                summary = summary,
                browser = browser,
                switch = switch.takeIf { canWrite },
                uncommitted = uncommitted,
                block = block,
                menu = GitBranchMenuContext(
                    summary = summary,
                    writes = writes,
                    switch = switch,
                    uncommitted = uncommitted,
                    block = block,
                    onRunInTerminal = onRunInTerminal,
                    branches = (state.branches as? VcsRepoResult.Ok)?.value.orEmpty(),
                    tagRemote = state.tagRemote,
                ),
            )
        },
        history = {
            Column(modifier = Modifier.fillMaxSize()) {
                gitRepoHistoryColumn(browser, lists, state, summary, shownItem, uncommitted, folder, writes, switch, canWrite, block)
            }
        },
        files = {
            Column(modifier = Modifier.fillMaxSize()) {
                gitRepoFilesColumn(
                    browser = browser,
                    lists = lists,
                    summary = summary,
                    shownItem = shownItem,
                    workspaceRoot = workspaceRoot,
                    onShowDiff = showDiff,
                    onOpenFile = onOpenFile,
                    onOpenCommitInTerminal = onOpenCommitInTerminal,
                    onAddToAgent = onAddToAgent,
                    markResolved = markResolved,
                    discard = discard,
                )
            }
        },
        diff = {
            Column(modifier = Modifier.fillMaxSize()) {
                gitRepoDiffColumn(selection, lists, summary, shownItem, onOpenCommitInTerminal, onOpenFile)
            }
        },
    )
    gitMarkResolvedConfirmation(markResolved)
    gitDiscardConfirmation(discard)
}

/** The History column for the selection. Without [canWrite], while an operation is in progress, it cannot switch or apply. */
@Composable
private fun ColumnScope.gitRepoHistoryColumn(
    browser: GitRepoBrowserState,
    lists: GitRepoBrowserLists,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    shownItem: GitRepoHistoryItem,
    uncommitted: VcsRepoResult<Int>?,
    folder: String?,
    writes: GitWriteCoordinator,
    switch: GitSwitchFlow,
    canWrite: Boolean,
    block: GitWriteBlock?,
) {
    when (val selection = browser.selection) {
        GitRepoBranchSelection.Head -> gitRepoHeadHistory(browser, lists, state, summary, shownItem, uncommitted, folder)

        is GitRepoBranchSelection.Branch -> gitRepoBranchHistory(
            browser = browser,
            log = lists.branch,
            branch = selection.branch,
            branches = state.branches,
            summary = summary,
            folder = folder,
            onSwitch = { switch.switchTo(selection.branch, uncommitted) }.takeIf { canWrite },
            onPush = { writes.isPushDialogOpen = true }.takeIf { canWrite },
            block = block,
        )

        is GitRepoBranchSelection.Tag -> gitRepoTagHistory(
            browser = browser,
            log = lists.branch,
            tag = selection.tag,
            summary = summary,
            folder = folder,
        )

        is GitRepoBranchSelection.Stash -> gitRepoStashHistory(
            stash = selection.stash,
            onCommand = if (canWrite) {
                { command -> writes.stash(command) }
            } else {
                null
            },
            block = block,
        )
    }
}

/** The Diff column for what the Files column shows. */
@Composable
private fun ColumnScope.gitRepoDiffColumn(
    selection: GitRepoBranchSelection,
    lists: GitRepoBrowserLists,
    summary: VcsRepoSummary,
    shownItem: GitRepoHistoryItem,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
    onOpenFile: (Path, line: Int?) -> Unit,
) {
    when (selection) {
        GitRepoBranchSelection.Head -> when (shownItem) {
            GitRepoHistoryItem.UNCOMMITTED -> gitRepoChangeDiff(lists.changes, onOpenFile)
            GitRepoHistoryItem.SINCE_BASE -> if (summary.target?.mergeBase != null) gitRepoCompareDiff(lists.compare, onOpenFile)
            GitRepoHistoryItem.COMMIT -> gitRepoLogDiff(lists.head, onOpenCommitInTerminal)
            GitRepoHistoryItem.UPSTREAM_ONLY -> gitRepoLogDiff(lists.upstreamOnly, onOpenCommitInTerminal)
        }

        is GitRepoBranchSelection.Branch -> gitRepoLogDiff(lists.branch, onOpenCommitInTerminal)

        is GitRepoBranchSelection.Tag -> gitRepoLogDiff(lists.branch, onOpenCommitInTerminal)

        // Git shows a stash with `stash show`, not as a commit.
        is GitRepoBranchSelection.Stash -> gitRepoCommitDiff(lists.stash, onOpenInTerminal = null)
    }
}

/**
 * Loads the lists the selection shows. The checked-out branch's commits and the ids of those not pushed yet load while
 * it is selected; its changes since the base only while they are shown, and its upstream's own commits only while
 * their group is open. A stash shows as one commit: its tracked files against the commit it was saved on.
 */
@Composable
private fun gitRepoBrowserLoads(
    browser: GitRepoBrowserState,
    lists: GitRepoBrowserLists,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    shownItem: GitRepoHistoryItem,
    folder: String?,
) {
    val version = state.summaryVersion
    val folderFilter = folder.takeIf { browser.isFolderOnly }
    when (val selection = browser.selection) {
        is GitRepoBranchSelection.Branch -> {
            val query = VcsLogQuery(state.repoRoot, include = selection.branch.ref.oid, exclude = null, folder = folderFilter)
            LaunchedEffect(lists.branch, query, version) { lists.branch.show(query, version) }
        }

        is GitRepoBranchSelection.Tag -> {
            val query = VcsLogQuery(state.repoRoot, include = selection.tag.oid, exclude = null, folder = folderFilter)
            LaunchedEffect(lists.branch, query, version) { lists.branch.show(query, version) }
        }

        is GitRepoBranchSelection.Stash -> {
            val stash = selection.stash
            LaunchedEffect(lists.stash, stash.oid) { lists.stash.select(stash.asCommit()) }
        }

        GitRepoBranchSelection.Head -> {
            val head = summary.headOid ?: return
            val target = summary.target
            val query = VcsLogQuery(state.repoRoot, include = head, exclude = target?.run { ref.oid.takeIf { browser.isNotOnBase(summary) } }, folder = folderFilter)
            LaunchedEffect(lists.head, query, version) { lists.head.show(query, version) }
            val upstream = summary.upstream
            LaunchedEffect(lists.unpushed, head, upstream?.oid, summary.aheadOfUpstream) {
                lists.unpushed.show(head, upstream?.oid, summary.aheadOfUpstream)
            }
            // The whole of the upstream's own commits, whatever the filters, so the group's count is the ↓ count.
            if (upstream != null && browser.isUpstreamOnlyOpen && summary.upstreamOnlyCount() > 0) {
                val upstreamQuery = VcsLogQuery(state.repoRoot, include = upstream.oid, exclude = head, folder = null)
                LaunchedEffect(lists.upstreamOnly, upstreamQuery, version) { lists.upstreamOnly.show(upstreamQuery, version) }
            }
            val mergeBase = target?.mergeBase
            if (shownItem == GitRepoHistoryItem.SINCE_BASE && mergeBase != null) {
                val range = GitRepoCompareRange(mergeBase = mergeBase, head = head)
                LaunchedEffect(lists.compare, range, version) { lists.compare.show(range, version) }
            }
        }
    }
}

/**
 * The History column for the checked-out branch: its name, the filters, the uncommitted changes and the changes since
 * the base pinned on top, and its commits, those not pushed yet marked ↑. Above them, when its upstream has commits
 * it does not, an "Only on <upstream>" group lists them. Choosing a pinned row or a commit shows it in the Files column.
 */
@Composable
private fun ColumnScope.gitRepoHeadHistory(
    browser: GitRepoBrowserState,
    lists: GitRepoBrowserLists,
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    shownItem: GitRepoHistoryItem,
    uncommitted: VcsRepoResult<Int>?,
    folder: String?,
) {
    val head = summary.headOid
    val target = summary.target
    gitRepoHistoryTitle(
        text = summary.branch ?: stringResource("agents.workspace.gitRepo.detached", head.orEmpty().take(GIT_SHORT_ID_LENGTH)),
        isCurrent = true,
    )
    if (head != null) gitRepoHistoryFilters(browser, summary, notOnBase = target?.run { ref.shortName }, folder = folder)
    gitRepoPinnedRow(
        icon = Icons.Default.EditNote,
        hue = AppColors.CategoricalHue.AMBER,
        title = stringResource("agents.workspace.gitRepo.pinned.uncommitted"),
        caption = null,
        isSelected = shownItem == GitRepoHistoryItem.UNCOMMITTED,
        testTag = GIT_REPO_UNCOMMITTED_ROW_TEST_TAG,
        onClick = { browser.item = GitRepoHistoryItem.UNCOMMITTED },
        trailing = { gitRepoCountBadge(uncommitted, AppColors.CategoricalHue.AMBER) },
    )
    // A base has nothing to compare with before the first commit.
    if (head != null) {
        gitRepoPinnedRow(
            icon = Icons.AutoMirrored.Filled.CompareArrows,
            hue = AppColors.CategoricalHue.VIOLET,
            title = target?.let { stringResource("agents.workspace.gitRepo.pinned.sinceBase", it.ref.shortName) }
                ?: stringResource("agents.workspace.gitRepo.base.none"),
            caption = target?.let { gitRepoBaseText(summary) },
            isSelected = shownItem == GitRepoHistoryItem.SINCE_BASE,
            testTag = GIT_REPO_SINCE_BASE_ROW_TEST_TAG,
            onClick = { browser.item = GitRepoHistoryItem.SINCE_BASE },
            trailing = { gitRepoBasePicker(state, summary) },
        )
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
    if (head == null) {
        gitHistoryMessage(stringResource("agents.workspace.gitRepo.noCommits"))
        return
    }
    val folderFilter = folder.takeIf { browser.isFolderOnly }
    val emptyText = when {
        target != null && browser.isNotOnBase(summary) -> stringResource("agents.workspace.gitRepo.empty.commits", target.ref.shortName)
        folderFilter != null -> stringResource("agents.workspace.gitRepo.empty.history", folderFilter)
        else -> stringResource("agents.workspace.gitRepo.noCommits")
    }
    val log = lists.head
    val upstreamOnly = lists.upstreamOnly
    val upstream = summary.upstream
    val unpushed = lists.unpushed.ids
    val unpushedHint = upstream?.let { stringResource("agents.workspace.gitRepo.unpushed", it.shortName) }
    gitRepoCommits(
        browser = browser,
        log = log,
        emptyText = emptyText,
        isSelectionShown = shownItem == GitRepoHistoryItem.COMMIT,
        onSelect = { commit ->
            browser.item = GitRepoHistoryItem.COMMIT
            log.select(commit)
        },
        onMoveSelection = { delta ->
            when (shownItem) {
                GitRepoHistoryItem.COMMIT -> log.moveSelection(delta)

                GitRepoHistoryItem.UPSTREAM_ONLY -> upstreamOnly.moveSelection(delta)

                // The first key after a pinned row shows the commit selected before it.
                GitRepoHistoryItem.UNCOMMITTED, GitRepoHistoryItem.SINCE_BASE -> browser.item = GitRepoHistoryItem.COMMIT
            }
        },
        leading = upstream?.takeIf { summary.upstreamOnlyCount() > 0 }?.let { ref ->
            gitRepoUpstreamOnlyGroup(browser, upstreamOnly, summary, ref.shortName, isSelectionShown = shownItem == GitRepoHistoryItem.UPSTREAM_ONLY)
        },
        unpushedHint = { commit -> unpushedHint?.takeIf { commit.id in unpushed } },
    )
}

/**
 * The "Only on <upstream>" group: the commits of [upstream] that the checked-out branch does not have, such as those
 * a squash or a rebase replaced, under a header with their count, which opens and closes it. Its caption says how to
 * bring them in, or, when the branch has its own too, to replace them.
 */
@Composable
private fun gitRepoUpstreamOnlyGroup(
    browser: GitRepoBrowserState,
    log: GitRepoLogState,
    summary: VcsRepoSummary,
    upstream: String,
    isSelectionShown: Boolean,
): GitCommitGroup {
    val isOpen = browser.isUpstreamOnlyOpen
    val count = summary.upstreamOnlyCount()
    val title = stringResource("agents.workspace.gitRepo.upstreamOnly.title", upstream)
    val caption = if ((summary.aheadOfUpstream ?: 0) > 0) {
        stringResource("agents.workspace.gitRepo.upstreamOnly.diverged")
    } else {
        stringResource("agents.workspace.gitRepo.upstreamOnly.behind", summary.branch.orEmpty())
    }
    return GitCommitGroup(
        key = "upstream",
        commits = if (isOpen) log.commits else emptyList(),
        selectedId = log.selected?.id.takeIf { isSelectionShown },
        onSelect = { commit ->
            browser.item = GitRepoHistoryItem.UPSTREAM_ONLY
            log.select(commit)
        },
        header = {
            gitRepoPinnedRow(
                icon = Icons.Default.Cloud,
                hue = AppColors.CategoricalHue.INDIGO,
                title = title,
                caption = caption,
                isSelected = false,
                testTag = GIT_REPO_UPSTREAM_ONLY_TEST_TAG,
                onClick = browser::toggleUpstreamOnly,
                trailing = {
                    gitRepoCountBadge(VcsRepoResult.Ok(count), AppColors.CategoricalHue.INDIGO)
                    Icon(
                        if (isOpen) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        },
        footer = {
            if (isOpen) {
                gitHistoryStatusRow(
                    status = log.status,
                    found = log.commits.size,
                    isShallow = false,
                    onStop = log::stop,
                    onLoadMore = log::loadMore,
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
        },
    )
}

/**
 * The History column for a branch that is not checked out: its name with Switch while it can be switched to, the
 * folder filter, and its commits. The checked-out branch's upstream says when the two have diverged. [onSwitch] and
 * [onPush] are null while an operation is in progress.
 */
@Composable
private fun ColumnScope.gitRepoBranchHistory(
    browser: GitRepoBrowserState,
    log: GitRepoLogState,
    branch: VcsBranch,
    branches: VcsRepoResult<List<VcsBranch>>?,
    summary: VcsRepoSummary,
    folder: String?,
    onSwitch: (() -> Unit)?,
    onPush: (() -> Unit)?,
    block: GitWriteBlock?,
) {
    val isSwitchable = remember(branch, branches) {
        (branches as? VcsRepoResult.Ok)?.run { gitSwitchBranches(value).any { it.ref.fullName == branch.ref.fullName } } == true
    }
    gitRepoHistoryTitle(text = branch.ref.shortName, isCurrent = false) {
        if (onSwitch != null && isSwitchable) gitRepoHistorySwitchButton(branch.ref.shortName, block, onSwitch)
    }
    if (branch.ref.fullName == summary.upstream?.fullName) gitRepoUpstreamNote(browser, summary, onPush, block)
    gitRepoHistoryFilters(browser, summary, notOnBase = null, folder = folder)
    HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
    val folderFilter = folder.takeIf { browser.isFolderOnly }
    gitRepoCommits(
        browser = browser,
        log = log,
        emptyText = if (folderFilter != null) {
            stringResource("agents.workspace.gitRepo.empty.history", folderFilter)
        } else {
            stringResource("agents.workspace.gitRepo.noCommits")
        },
        isSelectionShown = true,
        onSelect = log::select,
        onMoveSelection = log::moveSelection,
    )
}

/** The History column for a tag: its name, the folder filter and the commits at its target. */
@Composable
private fun ColumnScope.gitRepoTagHistory(
    browser: GitRepoBrowserState,
    log: GitRepoLogState,
    tag: VcsTag,
    summary: VcsRepoSummary,
    folder: String?,
) {
    gitRepoHistoryTitle(text = tag.name, isCurrent = false)
    gitRepoHistoryFilters(browser, summary, notOnBase = null, folder = folder)
    HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
    val folderFilter = folder.takeIf { browser.isFolderOnly }
    gitRepoCommits(
        browser = browser,
        log = log,
        emptyText = if (folderFilter != null) {
            stringResource("agents.workspace.gitRepo.empty.history", folderFilter)
        } else {
            stringResource("agents.workspace.gitRepo.noCommits")
        },
        isSelectionShown = true,
        onSelect = log::select,
        onMoveSelection = log::moveSelection,
    )
}

/**
 * A commit list in the History column, with [leading] listed first and the ↑ marks [unpushedHint] gives; Left opens
 * the branches and collapses the diff. Without commits of its own, [emptyText] or why it stopped follows the group.
 */
@Composable
private fun ColumnScope.gitRepoCommits(
    browser: GitRepoBrowserState,
    log: GitRepoLogState,
    emptyText: String,
    isSelectionShown: Boolean,
    onSelect: (VcsCommit) -> Unit,
    onMoveSelection: (Int) -> Unit,
    leading: GitCommitGroup? = null,
    unpushedHint: (VcsCommit) -> String? = { null },
) {
    if (log.commits.isEmpty() && leading == null) {
        gitRepoEmptyCommitList(log, emptyText)
        return
    }
    gitCommitList(
        commits = log.commits,
        selectedId = log.selected?.id.takeIf { isSelectionShown },
        onSelect = onSelect,
        onMoveSelection = onMoveSelection,
        modifier = Modifier.fillMaxWidth().weight(1f),
        testTag = GIT_REPO_COMMITS_LIST_TEST_TAG,
        onLeft = { browser.focus = GitRepoColumnFocus.BRANCHES },
        leading = leading,
        unpushedHint = unpushedHint,
        footer = {
            if (log.commits.isEmpty()) {
                gitRepoEmptyCommitList(log, emptyText)
            } else {
                gitHistoryStatusRow(
                    status = log.status,
                    found = log.commits.size,
                    isShallow = false,
                    onStop = log::stop,
                    onLoadMore = log::loadMore,
                )
            }
        },
    )
}

/**
 * Above the commits of the checked-out branch's upstream, when the two have diverged, as after a squash or a rebase of
 * pushed commits: what each has that the other does not, with Show, which shows the branch with these commits apart,
 * and Push…, which opens the Push dialog with its Force push. [onPush] is null while an operation is in progress;
 * [block] disables it.
 */
@Composable
private fun gitRepoUpstreamNote(browser: GitRepoBrowserState, summary: VcsRepoSummary, onPush: (() -> Unit)?, block: GitWriteBlock?) {
    val branch = summary.branch ?: return
    val upstream = summary.upstream ?: return
    val ahead = summary.aheadOfUpstream ?: 0
    val behind = summary.behindUpstream ?: 0
    if (ahead == 0 || behind == 0) return
    Column(
        modifier = Modifier.fillMaxWidth().testTag(GIT_REPO_UPSTREAM_NOTE_TEST_TAG).padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        gitAmberLine(stringResource("agents.workspace.gitRepo.upstreamNote", upstream.shortName, branch, ahead.toString(), behind.toString()))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            TextButton(
                onClick = browser::showUpstreamOnly,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(GIT_REPO_UPSTREAM_NOTE_SHOW_TEST_TAG),
            ) { Text(stringResource("agents.workspace.gitRepo.upstreamNote.show", branch)) }
            if (onPush != null) {
                val isEnabled = block == null
                themedTooltip(text = block?.let { stringResource(it.messageKey) }.orEmpty()) {
                    TextButton(
                        onClick = onPush,
                        enabled = isEnabled,
                        modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_REPO_UPSTREAM_NOTE_PUSH_TEST_TAG),
                    ) {
                        Icon(
                            Icons.Default.Upload,
                            contentDescription = null,
                            tint = if (isEnabled) AppColors.categoricalColors(AppColors.CategoricalHue.GREEN).fill else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(Spacing.small))
                        Text(stringResource("agents.workspace.gitRepo.branchMenu.push"))
                    }
                }
            }
        }
    }
}

/**
 * The History column for a stash: the stash as its one entry, with its message, name and time, and Apply, Pop and
 * Drop, which asks first. [onCommand] is null while an operation is in progress; [block] disables the commands.
 */
@Composable
private fun ColumnScope.gitRepoStashHistory(stash: VcsStash, onCommand: ((VcsStashCommand) -> Unit)?, block: GitWriteBlock?) {
    var dropping by remember(stash.oid) { mutableStateOf<VcsStash?>(null) }
    gitRepoHistoryTitle(text = gitStashName(stash), isCurrent = false)
    HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .testTag(GIT_REPO_STASH_ENTRY_TEST_TAG)
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Icon(
                Icons.Default.Inventory2,
                contentDescription = null,
                tint = AppColors.categoricalColors(AppColors.CategoricalHue.OLIVE).fill,
                modifier = Modifier.padding(top = Spacing.micro).size(16.dp),
            )
            Text(text = stash.message, style = AppTextStyles.body)
        }
        Text(text = gitStashDetail(stash), style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onCommand != null) {
            FlowRow { gitStashCommandButtons(stash, isEnabled = block == null, onCommand = onCommand, onDrop = { dropping = it }) }
        }
    }
    val dropped = dropping
    if (dropped != null && onCommand != null) {
        gitStashDropConfirmation(
            stash = dropped,
            isEnabled = block == null,
            onDrop = {
                dropping = null
                onCommand(VcsStashCommand.Drop(dropped))
            },
            onDismiss = { dropping = null },
        )
    }
}

/** The History column's title: what it lists, in bold when it is checked out, and [trailing] at the end. */
@Composable
private fun gitRepoHistoryTitle(text: String, isCurrent: Boolean, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        overflowTooltipText(
            text = text,
            style = AppTextStyles.itemTitle,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(vertical = Spacing.extraSmall),
        )
        trailing()
    }
}

@Composable
private fun gitRepoHistorySwitchButton(name: String, block: GitWriteBlock?, onSwitch: () -> Unit) {
    val isEnabled = block == null
    themedTooltip(text = block?.let { stringResource(it.messageKey) } ?: stringResource("agents.workspace.gitRepo.branches.switch", name)) {
        TextButton(
            onClick = onSwitch,
            enabled = isEnabled,
            modifier = Modifier.pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default).testTag(GIT_REPO_HISTORY_SWITCH_TEST_TAG),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.AltRoute,
                contentDescription = null,
                tint = if (isEnabled) AppColors.categoricalColors(AppColors.CategoricalHue.MAGENTA).fill else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(Spacing.small))
            Text(stringResource("agents.workspace.gitRepo.history.switch"))
        }
    }
}

/**
 * The commit filters: "Not on <base>", like `git log <base>..HEAD`, when [notOnBase] names the base of [summary], and
 * "Only <folder>" when the dialog was opened for a [folder], with its path in a tooltip. Nothing without either.
 */
@Composable
private fun gitRepoHistoryFilters(browser: GitRepoBrowserState, summary: VcsRepoSummary, notOnBase: String?, folder: String?) {
    if (notOnBase == null && folder == null) return
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        if (notOnBase != null) {
            AppComponents.filterChip(
                label = stringResource("agents.workspace.gitRepo.filter.notOnBase", notOnBase),
                selected = browser.isNotOnBase(summary),
                onClick = { browser.toggleNotOnBase(summary) },
                hue = AppColors.CategoricalHue.BLUE,
                modifier = Modifier.testTag(GIT_REPO_NOT_ON_BASE_FILTER_TEST_TAG),
            )
        }
        if (folder != null) {
            themedTooltip(text = folder.takeIf { '/' in it }.orEmpty()) {
                AppComponents.filterChip(
                    label = stringResource("agents.workspace.gitRepo.filter.folder", folder.substringAfterLast('/')),
                    selected = browser.isFolderOnly,
                    onClick = { browser.isFolderOnly = !browser.isFolderOnly },
                    hue = AppColors.CategoricalHue.TEAL,
                    modifier = Modifier.testTag(GIT_REPO_FOLDER_FILTER_TEST_TAG),
                )
            }
        }
    }
}

/** A row pinned above the commits, in the style of a commit's row, with an icon in [hue] and [trailing] at the end. */
@Composable
private fun gitRepoPinnedRow(
    icon: ImageVector,
    hue: AppColors.CategoricalHue,
    title: String,
    caption: String?,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val background = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .testTag(testTag)
            .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.extraSmall, bottom = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Icon(icon, contentDescription = null, tint = AppColors.categoricalColors(hue).fill, modifier = Modifier.size(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            overflowTooltipText(text = title, style = AppTextStyles.body, fontWeight = FontWeight.SemiBold)
            caption?.let {
                overflowTooltipText(text = it, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing()
    }
}

/** The uncommitted path count in a badge: "…" while it loads, and "?" with the reason in a tooltip when it is unknown. */
@Composable
private fun gitRepoCountBadge(result: VcsRepoResult<Int>?, hue: AppColors.CategoricalHue) {
    val (count, reason) = when (result) {
        null -> LOADING_COUNT to null
        is VcsRepoResult.Ok -> result.value.toString() to null
        is VcsRepoResult.Failed -> UNKNOWN_COUNT to stringResource("agents.workspace.gitRepo.uncommitted.failed", result.message)
        VcsRepoResult.Unavailable -> UNKNOWN_COUNT to stringResource("agents.workspace.gitRepo.unavailable")
    }
    val colors = AppColors.categoricalColors(hue)
    themedTooltip(text = reason.orEmpty(), placement = TooltipPlacement.BOTTOM) {
        Box(
            modifier = Modifier
                .background(colors.softContainer, MaterialTheme.shapes.small)
                .padding(horizontal = Spacing.small, vertical = Spacing.micro),
        ) {
            Text(text = count, style = AppTextStyles.caption, color = colors.onSoftContainer)
        }
    }
}

@Composable
private fun gitRepoBaseText(summary: VcsRepoSummary): String {
    val target = summary.target ?: return stringResource("agents.workspace.gitRepo.base.none")
    return if (summary.isOnBase) {
        stringResource("agents.workspace.gitRepo.base.onBase", target.ahead.countText())
    } else {
        stringResource("agents.workspace.gitRepo.base.counts", target.ahead.countText(), target.ref.shortName, target.behind.countText())
    }
}

/** The ▾ button that opens the base picker. Branches load when it first opens, and again on each refresh. */
@Composable
private fun gitRepoBasePicker(state: AgentGitRepoState, summary: VcsRepoSummary) {
    var isOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isOpen) { if (isOpen) state.loadBranches() }
    val detected = summary.detectedBase
    Box {
        val label = stringResource("agents.workspace.gitRepo.base.change")
        themedTooltip(text = label) {
            IconButton(
                onClick = {
                    isOpen = true
                    state.loadBranches()
                },
                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand).testTag(GIT_REPO_BASE_PICKER_TEST_TAG),
            ) {
                Icon(Icons.Default.ArrowDropDown, contentDescription = label)
            }
        }
        gitBranchPicker(
            expanded = isOpen,
            branches = state.branches,
            selectedRef = state.savedBase ?: detected?.fullName,
            detectedRef = detected?.fullName,
            onPick = { branch ->
                isOpen = false
                state.chooseBase(branch.ref.fullName)
            },
            onRetry = state::loadBranches,
            onDismiss = { isOpen = false },
            topItems = if (state.savedBase != null) {
                {
                    AppComponents.menuItem(
                        text = { Text(stringResource("agents.workspace.gitRepo.base.reset")) },
                        trailingIcon = {
                            detected?.let { ref ->
                                Text(ref.shortName, style = AppTextStyles.hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        onClick = {
                            isOpen = false
                            state.resetBase()
                        },
                    )
                }
            } else {
                null
            },
        )
    }
}

/** The Files column for what History shows. */
@Composable
private fun ColumnScope.gitRepoFilesColumn(
    browser: GitRepoBrowserState,
    lists: GitRepoBrowserLists,
    summary: VcsRepoSummary,
    shownItem: GitRepoHistoryItem,
    workspaceRoot: Path,
    onShowDiff: () -> Unit,
    onOpenFile: (Path, line: Int?) -> Unit,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
    onAddToAgent: (AgentAttachment) -> Boolean,
    markResolved: GitMarkResolvedFlow,
    discard: GitDiscardFlow,
) {
    val openFile: (Path) -> Unit = { path -> onOpenFile(path, null) }
    when (val selection = browser.selection) {
        is GitRepoBranchSelection.Branch -> gitRepoCommitFiles(lists.branch, onShowDiff, openFile) { gitRepoCompactCommitHeader(lists.branch, onOpenCommitInTerminal) }

        is GitRepoBranchSelection.Tag -> gitRepoCommitFiles(lists.branch, onShowDiff, openFile) { gitRepoCompactCommitHeader(lists.branch, onOpenCommitInTerminal) }

        is GitRepoBranchSelection.Stash -> gitRepoCommitFiles(lists.stash, onShowDiff, openFile) { gitRepoStashHeader(selection.stash) }

        GitRepoBranchSelection.Head -> when (shownItem) {
            GitRepoHistoryItem.COMMIT -> gitRepoCommitFiles(lists.head, onShowDiff, openFile) { gitRepoCompactCommitHeader(lists.head, onOpenCommitInTerminal) }

            GitRepoHistoryItem.UPSTREAM_ONLY -> gitRepoCommitFiles(lists.upstreamOnly, onShowDiff, openFile) {
                gitRepoCompactCommitHeader(lists.upstreamOnly, onOpenCommitInTerminal)
            }

            GitRepoHistoryItem.UNCOMMITTED -> gitRepoChangeRows(
                state = lists.changes,
                onOpen = { row -> onOpenFile(lists.changes.repoRoot.resolve(row.path), null) },
                onShowDiff = onShowDiff,
                markResolved = markResolved,
                discard = discard,
            )

            GitRepoHistoryItem.SINCE_BASE -> {
                val target = summary.target
                val mergeBase = target?.mergeBase
                when {
                    target == null -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.base.none"))

                    mergeBase == null -> gitHistoryMessage(stringResource("agents.workspace.gitRepo.noMergeBase", target.ref.shortName))

                    else -> {
                        val context = GitBranchDiffContext(
                            workspaceRoot = workspaceRoot,
                            repoRoot = lists.compare.repoRoot,
                            branch = summary.branch,
                            targetName = target.ref.shortName,
                            targetOid = target.ref.oid,
                            ahead = target.ahead,
                        )
                        gitRepoCompareFiles(
                            state = lists.compare,
                            targetName = target.ref.shortName,
                            onAddToAgent = { lists.compare.addToAgent(context, onAddToAgent) },
                            onShowDiff = onShowDiff,
                            onOpenFile = openFile,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.gitRepoCompactCommitHeader(log: GitRepoLogState, onOpenCommitInTerminal: (VcsCommit) -> Unit) {
    val commit = log.selected ?: return
    gitCommitHeader(commit, onOpenInTerminal = { onOpenCommitInTerminal(commit) }, isCompact = true)
}

/** A stash's message, name and time above its files. */
@Composable
private fun gitRepoStashHeader(stash: VcsStash) {
    Text(text = stash.message, style = AppTextStyles.itemTitle.copy(fontWeight = FontWeight.SemiBold))
    Text(text = gitStashDetail(stash), style = AppTextStyles.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The Diff column for the commit selected in [log], with Open in Terminal. */
@Composable
private fun ColumnScope.gitRepoLogDiff(log: GitRepoLogState, onOpenCommitInTerminal: (VcsCommit) -> Unit) {
    val commit = log.selected
    gitRepoCommitDiff(log, onOpenInTerminal = commit?.let { { onOpenCommitInTerminal(it) } })
}

private fun Int?.countText(): String = this?.toString() ?: UNKNOWN_COUNT
