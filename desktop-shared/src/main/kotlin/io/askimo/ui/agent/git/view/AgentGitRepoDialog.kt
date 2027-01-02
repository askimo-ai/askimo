/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.action.GitWriteAction
import io.askimo.ui.agent.git.action.GitWriteBlock
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.action.GitWriteDocuments
import io.askimo.ui.agent.git.action.GitWriteFailure
import io.askimo.ui.agent.git.model.GIT_REMOTE_REF_PREFIX
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.gitRepoFolder
import io.askimo.ui.agent.git.model.gitRepoPickerPath
import io.askimo.ui.agent.git.model.gitRepoPickerRoots
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.agent.git.state.GitRepoBrowserState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.nio.file.Path
import java.time.Instant

internal const val GIT_REPO_DIALOG_TEST_TAG = "agentGitRepoDialog"
internal const val GIT_REPO_PICKER_TEST_TAG = "agentGitRepoPicker"

private const val UNKNOWN_COUNT = "?"

/**
 * The write actions whose output shows below the write actions while they run: those that talk to a remote, and the
 * rebase and its steps, which can take a while.
 */
private val OUTPUT_WRITE_ACTIONS = setOf(
    GitWriteAction.FETCH,
    GitWriteAction.PULL,
    GitWriteAction.PUSH,
    GitWriteAction.FORCE_PUSH,
    GitWriteAction.REBASE,
    GitWriteAction.CHERRY_PICK,
    GitWriteAction.REVERT,
    GitWriteAction.CONTINUE,
    GitWriteAction.SKIP,
    GitWriteAction.ABORT,
    GitWriteAction.DELETE_BRANCH,
    GitWriteAction.PUSH_TAG,
    GitWriteAction.DELETE_TAG,
    GitWriteAction.CREATE_TAG,
)

/**
 * The modal Repository dialog for [request] in the workspace at [workspaceRoot]: the checked-out branch and the write
 * actions above one browser of branches, history, files and diff (see [gitRepoBrowser]). The summary reloads when the
 * repository's `HEAD` in [vcs]'s snapshot moves. A write action saves the open [documents] in the repository first and
 * checks them against the disk after. [onOpenTerminal] opens a terminal in the repository root,
 * [onOpenCommitInTerminal] shows a commit there, [onRunInTerminal] runs a failed write's command there with a terminal
 * title, and [onOpenFile] opens a file at an optional line; the caller closes the dialog first. [onAddToAgent] adds the
 * branch diff and closes the dialog; it returns false when the attachment limit is reached. The write actions are
 * disabled while [isAgentRunning]. [onWorkingTreeChanged] gets the repository root after a write that can change
 * its files, such as switching branches, so the caller can close the tabs whose files are gone; it runs even when the
 * dialog has closed. With two or more [repoRoots], the workspace's repositories, the title picks the repository:
 * [onSelectRepo] gets the request for the picked one, on the same view, without the folder and the action.
 */
@Composable
internal fun agentGitRepoDialog(
    request: AgentGitRepoDialogRequest,
    workspaceRoot: Path,
    vcs: WorkspaceVcsStatusProvider,
    documents: GitWriteDocuments,
    isAgentRunning: Boolean,
    onOpenTerminal: (Path) -> Unit,
    onOpenCommitInTerminal: (repoRoot: Path, VcsCommit) -> Unit,
    onRunInTerminal: (repoRoot: Path, command: String, title: String) -> Unit,
    onOpenFile: (Path, line: Int?) -> Unit,
    onAddToAgent: (AgentAttachment) -> Boolean,
    onDismiss: () -> Unit,
    onWorkingTreeChanged: (Path) -> Unit = {},
    repoRoots: List<Path> = emptyList(),
    onSelectRepo: (AgentGitRepoDialogRequest) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val repository = vcs.repository
    val state = remember(request.repoRoot, repository) { AgentGitRepoState(repository, request.repoRoot, scope) }
    val workingTreeChanged by rememberUpdatedState(onWorkingTreeChanged)
    val writes = remember(state, vcs, documents) {
        GitWriteCoordinator(
            vcs,
            request.repoRoot,
            scope,
            reload = state::refresh,
            documents = documents,
            onWorkingTreeChanged = { workingTreeChanged(it) },
            summary = { (state.summary as? VcsRepoResult.Ok)?.value },
        )
    }
    val folder = remember(request.repoRoot, request.folder) { gitRepoFolder(request.repoRoot, request.folder) }
    // Kept above the summary, so a summary that fails to reload does not drop the lists.
    val lists = remember(request.repoRoot, vcs) { GitRepoBrowserLists(vcs, request.repoRoot, scope) }
    val browser = remember(request) { GitRepoBrowserState(request.view, hasFolder = folder != null) }
    val switch = remember(writes) { GitSwitchFlow(writes) }
    val failure = writes.failure
    val done = writes.done
    // A write that left conflicts shows them: the Conflicts group of the uncommitted changes.
    LaunchedEffect(failure, done) {
        if (failure is GitWriteFailure.Stopped || done?.hasStashConflict == true) browser.showUncommitted()
    }
    val snapshot by vcs.snapshot.collectAsState()
    val headOid = snapshot.repos[request.repoRoot]?.headOid
    LaunchedEffect(state, headOid) { state.onHeadChanged(headOid) }
    val loaded = (state.summary as? VcsRepoResult.Ok)?.value
    gitRepoRequestedAction(request, loaded, writes, switch, isAgentRunning)
    AppComponents.scaffoldDialogFixedBody(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(GIT_REPO_DIALOG_TEST_TAG),
        // The columns run to the side and bottom edges.
        bodyBottomPadding = 0.dp,
        bodyHorizontalPadding = 0.dp,
        title = {
            gitRepoTitle(
                repoRoot = request.repoRoot,
                isLoading = state.isSummaryLoading,
                onRefresh = state::refresh,
                picker = GitRepoPicker(
                    roots = gitRepoPickerRoots(repoRoots, request.repoRoot),
                    workspaceRoot = workspaceRoot,
                    // A write belongs to this repository; switching away would hide its progress and result.
                    isEnabled = writes.running == null,
                    onSelect = { root -> onSelectRepo(request.copy(repoRoot = root, folder = null, action = null)) },
                ),
            )
        },
        stickyHeader = if (loaded != null) {
            {
                gitRepoStickyHeader(
                    state = state,
                    summary = loaded,
                    writes = writes,
                    lists = lists,
                    isAgentRunning = isAgentRunning,
                    onOpenTerminal = { onOpenTerminal(request.repoRoot) },
                    onRunInTerminal = { command, title -> onRunInTerminal(request.repoRoot, command, title) },
                )
            }
        } else {
            null
        },
    ) {
        when (val result = state.summary) {
            null -> gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.loading"), loading = true)

            is VcsRepoResult.Failed -> gitHistoryMessage(
                text = stringResource("agents.workspace.gitRepo.failed", result.message),
                action = stringResource("action.retry") to { state.refresh() },
            )

            VcsRepoResult.Unavailable -> gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.unavailable"))

            is VcsRepoResult.Ok -> {
                val block = writes.blockFor(isAgentRunning)
                gitRepoBrowser(
                    browser = browser,
                    lists = lists,
                    state = state,
                    summary = result.value,
                    writes = writes,
                    switch = switch,
                    block = block,
                    folder = folder,
                    workspaceRoot = workspaceRoot,
                    onOpenCommitInTerminal = { commit -> onOpenCommitInTerminal(request.repoRoot, commit) },
                    onOpenFile = onOpenFile,
                    onAddToAgent = onAddToAgent,
                    onRunInTerminal = { command, title -> onRunInTerminal(request.repoRoot, command, title) },
                    modifier = Modifier.fillMaxSize(),
                )
                gitSwitchDialogs(switch, state, result.value, block)
                gitRepoWriteDialogs(writes, state, lists, result.value, block)
                browser.historyFile?.let { file ->
                    gitFileHistoryDialog(
                        file = file,
                        repoRoot = request.repoRoot,
                        vcs = vcs,
                        headOid = headOid,
                        onOpenCommitInTerminal = { commit -> onOpenCommitInTerminal(request.repoRoot, commit) },
                        onRunInTerminal = { command, title -> onRunInTerminal(request.repoRoot, command, title) },
                        onDismiss = browser::closeFileHistory,
                    )
                }
            }
        }
    }
}

@Composable
private fun gitRepoWriteDialogs(
    writes: GitWriteCoordinator,
    state: AgentGitRepoState,
    lists: GitRepoBrowserLists,
    summary: VcsRepoSummary,
    block: GitWriteBlock?,
) {
    writes.rebaseRequest?.let { rebase ->
        val uncommitted = lists.changes.uncommittedCount(state.summaryVersion) ?: state.uncommitted
        gitRebaseDialog(rebase, writes, summary, uncommitted, block)
    }
    writes.cherryPickRequest?.let { cherryPick ->
        val uncommitted = lists.changes.uncommittedCount(state.summaryVersion) ?: state.uncommitted
        gitCherryPickDialog(cherryPick, writes, summary, uncommitted, block)
    }
    writes.revertRequest?.let { revert ->
        val uncommitted = lists.changes.uncommittedCount(state.summaryVersion) ?: state.uncommitted
        gitRevertDialog(revert, writes, summary, uncommitted, block)
    }
    writes.resetRequest?.let { reset ->
        val uncommitted = lists.changes.uncommittedCount(state.summaryVersion) ?: state.uncommitted
        gitResetDialog(reset, writes, summary, uncommitted, block)
    }
    writes.deleteBranchRequest?.let { gitDeleteBranchDialog(it, writes, summary, block) }
    writes.renameBranchRequest?.let { gitRenameBranchDialog(it, writes, state, summary, block) }
    writes.pushTagRequest?.let { gitPushTagDialog(it, writes, summary, block) }
    writes.deleteTagRequest?.let { gitDeleteTagDialog(it, writes, summary, block) }
    writes.createTagRequest?.let { gitCreateTagDialog(it, writes, state, summary, block) }
}

@Composable
private fun gitRepoStickyHeader(
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    writes: GitWriteCoordinator,
    lists: GitRepoBrowserLists,
    isAgentRunning: Boolean,
    onOpenTerminal: () -> Unit,
    onRunInTerminal: (String, String) -> Unit,
) {
    val operation = summary.operation
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        gitRepoSummary(state = state, summary = summary)
        if (operation != null) {
            gitRepoOperationBanner(
                operation = operation,
                summary = summary,
                writes = writes,
                block = writes.blockFor(isAgentRunning),
                conflicts = lists.changes.conflictCount(state.summaryVersion),
                onOpenTerminal = onOpenTerminal,
            )
            writes.done?.let { gitWriteDoneCaption(it, summary) }
        } else {
            gitRepoWriteActions(writes, state, summary, isAgentRunning, onRunInTerminal)
        }
        if (writes.running in OUTPUT_WRITE_ACTIONS && writes.output.isNotEmpty()) gitWriteOutput(writes.output)
        when (val shown = writes.failure?.takeUnless { writes.isCommitDialogOpen }) {
            null -> Unit

            is GitWriteFailure.Stopped -> if (operation != null) gitWriteStoppedCaption(shown)

            else -> gitWriteFailurePanel(
                failure = shown,
                onRunInTerminal = onRunInTerminal,
                onDismiss = writes::dismissFailure,
                hint = gitWriteFailureHint(shown, summary, writes.mayHaveChanges(state.uncommitted)),
            )
        }
    }
}

/** The repositories the dialog's title can switch between, when there are two or more [roots]. */
private class GitRepoPicker(
    val roots: List<Path>,
    val workspaceRoot: Path,
    val isEnabled: Boolean,
    val onSelect: (Path) -> Unit,
)

@Composable
private fun gitRepoTitle(repoRoot: Path, isLoading: Boolean, onRefresh: () -> Unit, picker: GitRepoPicker) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        val title = stringResource("agents.workspace.gitRepo.title", gitRepoName(repoRoot))
        if (picker.roots.size < 2) {
            Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        } else {
            Box(modifier = Modifier.weight(1f)) {
                gitRepoPicker(title, repoRoot, picker)
            }
        }
        if (isLoading) AppComponents.loadingSpinner(size = 16.dp)
        val refresh = stringResource("action.refresh")
        themedTooltip(text = refresh) {
            IconButton(onClick = onRefresh, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Icon(Icons.Default.Refresh, contentDescription = refresh)
            }
        }
    }
}

/**
 * The title as a dropdown of [picker]'s repositories: each shows its folder name, over its path unless that is just the
 * name, with a check mark on [current]. Picking another one reopens the dialog on it.
 */
@Composable
private fun gitRepoPicker(title: String, current: Path, picker: GitRepoPicker) {
    var isExpanded by remember { mutableStateOf(false) }
    val label = stringResource("agents.workspace.gitRepo.picker")
    themedTooltip(text = label) {
        Row(
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(enabled = picker.isEnabled, onClickLabel = label, role = Role.DropdownList) { isExpanded = true }
                .pointerHoverIcon(if (picker.isEnabled) PointerIcon.Hand else PointerIcon.Default)
                .testTag(GIT_REPO_PICKER_TEST_TAG)
                .padding(end = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = null,
                tint = if (picker.isEnabled) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    AppComponents.dropdownMenu(expanded = isExpanded && picker.isEnabled, onDismissRequest = { isExpanded = false }) {
        picker.roots.forEach { root ->
            AppComponents.menuItem(
                text = {
                    Column {
                        Text(text = gitRepoName(root), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        gitRepoPickerPath(root, picker.workspaceRoot)?.let { path ->
                            Text(
                                text = path,
                                style = AppTextStyles.hint,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                leadingIcon = {
                    if (root == current) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    } else {
                        Spacer(modifier = Modifier.size(16.dp))
                    }
                },
                onClick = {
                    isExpanded = false
                    if (root != current) picker.onSelect(root)
                },
            )
        }
    }
}

private fun gitRepoName(repoRoot: Path): String = repoRoot.fileName?.toString() ?: repoRoot.toString()

/** The lines above the write actions: the branch and its upstream, when it was last fetched, and the notes. */
@Composable
private fun gitRepoSummary(state: AgentGitRepoState, summary: VcsRepoSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            gitRepoBranchLine(summary, modifier = Modifier.weight(1f))
            if (summary.upstream != null || summary.target?.run { ref.fullName.startsWith(GIT_REMOTE_REF_PREFIX) } == true) {
                Text(
                    text = summary.lastFetchMillis?.let {
                        stringResource("agents.workspace.gitRepo.fetched", historyDateTimeFormat.format(Instant.ofEpochMilli(it)))
                    } ?: stringResource("agents.workspace.gitRepo.fetched.never"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        gitRepoNotes(summary, state.missingSavedBase).forEach { note ->
            Text(text = note, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun gitRepoBranchLine(summary: VcsRepoSummary, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Icon(
            Icons.AutoMirrored.Filled.CallSplit,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = summary.branch ?: stringResource("agents.workspace.gitRepo.detached", summary.headOid.orEmpty().take(GIT_SHORT_ID_LENGTH)),
            style = AppTextStyles.itemTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        val upstream = summary.upstream
        val isUpstreamGone = VcsSummaryNote.UPSTREAM_GONE in summary.notes
        val upstreamText = when {
            upstream != null -> stringResource(
                "agents.workspace.gitRepo.upstream",
                upstream.shortName,
                summary.aheadOfUpstream.countText(),
                summary.behindUpstream.countText(),
            )

            isUpstreamGone -> stringResource("agents.workspace.gitRepo.upstream.gone")

            summary.branch != null -> stringResource("agents.workspace.gitRepo.upstream.none")

            else -> null
        }
        if (upstreamText != null) {
            Text(
                text = upstreamText,
                style = AppTextStyles.bodySecondary,
                color = if (isUpstreamGone) MaterialTheme.colorScheme.error else Color.Unspecified,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun gitRepoNotes(summary: VcsRepoSummary, missingSavedBase: String?): List<String> = buildList {
    missingSavedBase?.let { add(stringResource("agents.workspace.gitRepo.base.savedMissing", shortRefName(it))) }
    if (VcsSummaryNote.NO_MERGE_BASE in summary.notes) {
        add(stringResource("agents.workspace.gitRepo.noMergeBase", summary.target?.run { ref.shortName }.orEmpty()))
    }
    if (VcsSummaryNote.COUNT_TIMED_OUT in summary.notes) add(stringResource("agents.workspace.gitRepo.countTimedOut"))
    if (VcsSummaryNote.COUNT_FAILED in summary.notes) add(stringResource("agents.workspace.gitRepo.countFailed"))
}

private fun Int?.countText(): String = this?.toString() ?: UNKNOWN_COUNT

private fun shortRefName(fullRef: String): String = fullRef.removePrefix("refs/heads/").removePrefix(GIT_REMOTE_REF_PREFIX)

/** The banner's sentence for the operation, which is also why the write actions are disabled while it is in progress. */
internal fun VcsRepoOperation.messageKey(): String = when (this) {
    VcsRepoOperation.MERGE -> "agents.workspace.gitRepo.operation.merge"
    VcsRepoOperation.REBASE -> "agents.workspace.gitRepo.operation.rebase"
    VcsRepoOperation.CHERRY_PICK -> "agents.workspace.gitRepo.operation.cherryPick"
    VcsRepoOperation.REVERT -> "agents.workspace.gitRepo.operation.revert"
    VcsRepoOperation.BISECT -> "agents.workspace.gitRepo.operation.bisect"
}

/**
 * Starts the [request]'s action once, when its first [summary] has loaded; Stash, Commit and Pull open their dialogs,
 * New Branch asks for the name through [switch] (not before the first commit, which leaves nothing to branch from),
 * Push runs, and Switch Branch has already opened the dialog on the branches (see [GitRepoBrowserState]). It does not
 * wait: while an operation is in progress, the write guard disables it, or Pull or Push can't run on this
 * branch, the dialog only opens and the button's tooltip says why.
 */
@Composable
private fun gitRepoRequestedAction(
    request: AgentGitRepoDialogRequest,
    summary: VcsRepoSummary?,
    writes: GitWriteCoordinator,
    switch: GitSwitchFlow,
    isAgentRunning: Boolean,
) {
    var pendingAction by remember(request) { mutableStateOf(request.action) }
    LaunchedEffect(pendingAction, summary != null) {
        val action = pendingAction
        if (action != null && summary != null) {
            pendingAction = null
            if (summary.operation == null && writes.blockFor(isAgentRunning) == null) writes.startRequested(action, summary, switch)
        }
    }
}

private fun GitWriteCoordinator.startRequested(action: AgentGitRepoAction, summary: VcsRepoSummary, switch: GitSwitchFlow) {
    when (action) {
        AgentGitRepoAction.FETCH -> fetch()
        AgentGitRepoAction.PULL -> if (gitCanPull(summary)) isPullDialogOpen = true
        AgentGitRepoAction.PUSH -> if (gitCanPush(summary)) push()
        AgentGitRepoAction.SWITCH_BRANCH -> Unit
        AgentGitRepoAction.NEW_BRANCH -> summary.headOid?.let(switch::startNewBranch)
        AgentGitRepoAction.STASH -> isStashDialogOpen = true
        AgentGitRepoAction.COMMIT -> isCommitDialogOpen = true
    }
}
