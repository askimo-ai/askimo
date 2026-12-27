/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.event.EventSeverity
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.action.GitWriteCoordinator
import io.askimo.ui.agent.git.action.GitWriteDocuments
import io.askimo.ui.agent.git.model.GIT_REMOTE_REF_PREFIX
import io.askimo.ui.agent.git.model.GIT_SHORT_ID_LENGTH
import io.askimo.ui.agent.git.model.GitBranchDiffContext
import io.askimo.ui.agent.git.model.GitRepoCompareRange
import io.askimo.ui.agent.git.model.gitRepoFolder
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.state.AgentGitRepoAction
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.state.AgentGitRepoState
import io.askimo.ui.agent.git.state.AgentGitRepoView
import io.askimo.ui.agent.git.state.GitRepoChangesState
import io.askimo.ui.agent.git.state.GitRepoCompareState
import io.askimo.ui.agent.git.state.GitRepoLogState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.nio.file.Path
import java.time.Instant

internal const val GIT_REPO_DIALOG_TEST_TAG = "agentGitRepoDialog"
internal const val GIT_REPO_BASE_PICKER_TEST_TAG = "agentGitRepoBasePicker"

private const val UNKNOWN_COUNT = "?"
private const val LOADING_COUNT = "…"

/**
 * The modal Repository dialog for [request] in the workspace at [workspaceRoot]. The summary sits above the body and
 * reloads when the repository's `HEAD` in [vcs]'s snapshot moves. A write action saves the open [documents] in the
 * repository first and checks them against the disk after. [onOpenTerminal] opens a terminal in the repository
 * root, [onOpenCommitInTerminal] shows a commit there, [onRunInTerminal] runs a failed write's command there with a
 * terminal title, and [onOpenFile] opens a file at an optional line; the caller closes the dialog first. [onAddToAgent]
 * adds the branch diff and closes the dialog; it returns false when the attachment limit is reached. The write actions
 * are disabled while [isAgentRunning] (R11). [onWorkingTreeChanged] gets the repository root after a write that can
 * change its files, such as Switch Branch, so the caller can close the tabs whose files are gone; it runs even when the
 * dialog has closed.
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
        )
    }
    val folder = remember(request.repoRoot, request.folder) { gitRepoFolder(request.repoRoot, request.folder) }
    // Above the view switch, so a view keeps its list while another one is shown.
    val commits = remember(request.repoRoot, vcs) { GitRepoLogState(vcs, request.repoRoot, scope) }
    val compare = remember(request.repoRoot, repository) { GitRepoCompareState(repository, request.repoRoot, scope) }
    val changes = remember(request.repoRoot, repository) { GitRepoChangesState(repository, request.repoRoot, scope) }
    val history = remember(request.repoRoot, folder, vcs) { GitRepoLogState(vcs, request.repoRoot, scope) }
    var view by remember(request) { mutableStateOf(request.view) }
    val snapshot by vcs.snapshot.collectAsState()
    val headOid = snapshot.repos[request.repoRoot]?.headOid
    LaunchedEffect(state, headOid) { state.onHeadChanged(headOid) }
    val loaded = (state.summary as? VcsRepoResult.Ok)?.value
    gitRepoRequestedAction(request, loaded, writes, isAgentRunning)
    // Without commits only Changes has something to show (§4.2). The chosen view comes back after the first commit.
    val hasCommits = loaded?.headOid != null
    val shownView = if (loaded != null && !hasCommits) AgentGitRepoView.CHANGES else view
    AppComponents.scaffoldDialogFixedBody(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(GIT_REPO_DIALOG_TEST_TAG),
        title = { gitRepoTitle(request.repoRoot, isLoading = state.isSummaryLoading, onRefresh = state::refresh) },
        stickyHeader = if (loaded != null) {
            {
                // Once Changes has loaded for this summary, the header counts its paths, so the two agree (S1).
                val uncommitted = changes.uncommittedCount(state.summaryVersion) ?: state.uncommitted
                val runInTerminal = { command: String, title: String -> onRunInTerminal(request.repoRoot, command, title) }
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    gitRepoSummary(state = state, summary = loaded, uncommitted = uncommitted, onOpenTerminal = onOpenTerminal)
                    // The banner of an operation in progress replaces the write actions (§4.2).
                    if (loaded.operation == null) gitRepoWriteActions(writes, state, loaded, uncommitted, isAgentRunning, runInTerminal)
                    // The Commit dialog shows its own failure; once it closes, the failure shows here until it is closed.
                    writes.failure?.takeUnless { writes.isCommitDialogOpen }?.let { failure ->
                        gitWriteFailurePanel(failure = failure, onRunInTerminal = runInTerminal, onDismiss = writes::dismissFailure)
                    }
                    gitRepoViewChips(shownView, hasCommits = hasCommits, folder = folder, onSelect = { view = it })
                }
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

            is VcsRepoResult.Ok -> when (shownView) {
                AgentGitRepoView.COMPARE -> gitRepoCompareBody(
                    state = state,
                    compare = compare,
                    summary = result.value,
                    workspaceRoot = workspaceRoot,
                    onOpenFile = onOpenFile,
                    onAddToAgent = onAddToAgent,
                )

                AgentGitRepoView.CHANGES -> gitRepoChangesBody(state = state, changes = changes, summary = result.value, onOpenFile = onOpenFile)

                AgentGitRepoView.COMMITS -> gitRepoCommitsBody(
                    state = state,
                    commits = commits,
                    summary = result.value,
                    onOpenCommitInTerminal = { commit -> onOpenCommitInTerminal(request.repoRoot, commit) },
                )

                AgentGitRepoView.HISTORY -> gitRepoHistoryBody(
                    state = state,
                    history = history,
                    summary = result.value,
                    folder = folder,
                    onOpenCommitInTerminal = { commit -> onOpenCommitInTerminal(request.repoRoot, commit) },
                )
            }
        }
    }
}

/** The views, in the order of the plan's sketch. */
private val GIT_REPO_VIEWS = listOf(
    AgentGitRepoView.COMMITS to "agents.workspace.gitRepo.view.commits",
    AgentGitRepoView.COMPARE to "agents.workspace.gitRepo.view.compare",
    AgentGitRepoView.CHANGES to "agents.workspace.gitRepo.view.changes",
    AgentGitRepoView.HISTORY to "agents.workspace.gitRepo.view.history",
)

/**
 * The view chips; without commits, only Changes is enabled. History scoped to [folder] shows the folder's name, and
 * its path in a tooltip when the folder is not at the root.
 */
@Composable
private fun gitRepoViewChips(view: AgentGitRepoView, hasCommits: Boolean, folder: String?, onSelect: (AgentGitRepoView) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        GIT_REPO_VIEWS.forEach { (chipView, key) ->
            val chipFolder = folder?.takeIf { chipView == AgentGitRepoView.HISTORY }
            val label = if (chipFolder != null) {
                stringResource("agents.workspace.gitRepo.view.history.folder", chipFolder.substringAfterLast('/'))
            } else {
                stringResource(key)
            }
            themedTooltip(text = chipFolder?.takeIf { '/' in it }.orEmpty()) {
                AppComponents.filterChip(
                    label = label,
                    selected = view == chipView,
                    onClick = { onSelect(chipView) },
                    enabled = hasCommits || chipView == AgentGitRepoView.CHANGES,
                )
            }
        }
    }
}

/**
 * The Commits view: the commits on `HEAD` that are not on the compare target, like `git log <target>..HEAD`. The
 * list reloads after every summary load, so Refresh and a moved `HEAD` reload it too.
 */
@Composable
private fun gitRepoCommitsBody(
    state: AgentGitRepoState,
    commits: GitRepoLogState,
    summary: VcsRepoSummary,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
) {
    val head = summary.headOid
    val target = summary.target
    when {
        head == null -> gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.noCommits"))

        target == null -> gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.base.none"))

        else -> {
            val query = VcsLogQuery(state.repoRoot, include = head, exclude = target.ref.oid, folder = null)
            val version = state.summaryVersion
            LaunchedEffect(commits, query, version) { commits.show(query, version) }
            gitRepoCommitsPane(
                state = commits,
                emptyText = stringResource("agents.workspace.gitRepo.empty.commits", target.ref.shortName),
                onOpenCommitInTerminal = onOpenCommitInTerminal,
                modifier = Modifier.fillMaxSize().padding(bottom = Spacing.small),
            )
        }
    }
}

/**
 * The History view: every commit on `HEAD`, like `git log HEAD`, or only those that changed [folder], like
 * `git log HEAD -- <folder>` (§4.6). It needs no compare target. The list reloads after every summary load.
 */
@Composable
private fun gitRepoHistoryBody(
    state: AgentGitRepoState,
    history: GitRepoLogState,
    summary: VcsRepoSummary,
    folder: String?,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
) {
    val head = summary.headOid
    if (head == null) {
        gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.noCommits"))
        return
    }
    val query = VcsLogQuery(state.repoRoot, include = head, exclude = null, folder = folder)
    val version = state.summaryVersion
    LaunchedEffect(history, query, version) { history.show(query, version) }
    gitRepoCommitsPane(
        state = history,
        emptyText = if (folder != null) {
            stringResource("agents.workspace.gitRepo.empty.history", folder)
        } else {
            stringResource("agents.workspace.gitRepo.noCommits")
        },
        onOpenCommitInTerminal = onOpenCommitInTerminal,
        modifier = Modifier.fillMaxSize().padding(bottom = Spacing.small),
    )
}

/**
 * The Compare view: the changes since the merge base with the compare target, like `git diff <merge base> HEAD`, or
 * up to the working tree when Include uncommitted changes is on (R5). The lists reload after every summary load.
 */
@Composable
private fun gitRepoCompareBody(
    state: AgentGitRepoState,
    compare: GitRepoCompareState,
    summary: VcsRepoSummary,
    workspaceRoot: Path,
    onOpenFile: (Path, line: Int?) -> Unit,
    onAddToAgent: (AgentAttachment) -> Boolean,
) {
    val head = summary.headOid
    val target = summary.target
    val mergeBase = target?.mergeBase
    when {
        head == null -> gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.noCommits"))

        target == null -> gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.base.none"))

        mergeBase == null -> gitHistoryMessage(text = stringResource("agents.workspace.gitRepo.noMergeBase", target.ref.shortName))

        else -> {
            val range = GitRepoCompareRange(mergeBase = mergeBase, head = head)
            val version = state.summaryVersion
            LaunchedEffect(compare, range, version) { compare.show(range, version) }
            val context = GitBranchDiffContext(
                workspaceRoot = workspaceRoot,
                repoRoot = state.repoRoot,
                branch = summary.branch,
                targetName = target.ref.shortName,
                targetOid = target.ref.oid,
                ahead = target.ahead,
            )
            gitRepoComparePane(
                state = compare,
                targetName = target.ref.shortName,
                onOpenFile = onOpenFile,
                onAddToAgent = { compare.addToAgent(context, onAddToAgent) },
                modifier = Modifier.fillMaxSize().padding(bottom = Spacing.small),
            )
        }
    }
}

/**
 * The Changes view: the uncommitted changes, grouped like `git status` (§4.5). The list reloads after every summary
 * load, so Refresh shows changes made since the dialog opened.
 */
@Composable
private fun gitRepoChangesBody(
    state: AgentGitRepoState,
    changes: GitRepoChangesState,
    summary: VcsRepoSummary,
    onOpenFile: (Path, line: Int?) -> Unit,
) {
    val head = summary.headOid
    val version = state.summaryVersion
    LaunchedEffect(changes, head, version) { changes.show(head, version) }
    gitRepoChangesPane(
        state = changes,
        onOpenFile = onOpenFile,
        modifier = Modifier.fillMaxSize().padding(bottom = Spacing.small),
    )
}

@Composable
private fun gitRepoTitle(repoRoot: Path, isLoading: Boolean, onRefresh: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(
            text = stringResource("agents.workspace.gitRepo.title", repoRoot.fileName?.toString() ?: repoRoot.toString()),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isLoading) AppComponents.loadingSpinner(size = 16.dp)
        val refresh = stringResource("action.refresh")
        themedTooltip(text = refresh) {
            IconButton(onClick = onRefresh, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Icon(Icons.Default.Refresh, contentDescription = refresh)
            }
        }
    }
}

/** The summary lines above the view chips. [uncommitted] is the count to show; null while it loads. */
@Composable
private fun gitRepoSummary(
    state: AgentGitRepoState,
    summary: VcsRepoSummary,
    uncommitted: VcsRepoResult<Int>?,
    onOpenTerminal: (Path) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        gitRepoBranchLine(summary)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(text = gitRepoBaseText(summary), style = AppTextStyles.body)
            // A base has nothing to compare with before the first commit.
            if (summary.headOid != null) gitRepoBasePicker(state, summary)
            Spacer(modifier = Modifier.weight(1f))
            gitRepoUncommitted(uncommitted)
            Text(
                text = "· " + stringResource("agents.workspace.gitRepo.stashes", summary.stashCount.toString()),
                style = AppTextStyles.body,
            )
        }
        if (summary.upstream != null || summary.target?.run { ref.fullName.startsWith(GIT_REMOTE_REF_PREFIX) } == true) {
            Text(
                text = summary.lastFetchMillis?.let {
                    stringResource("agents.workspace.gitRepo.fetched", historyDateTimeFormat.format(Instant.ofEpochMilli(it)))
                } ?: stringResource("agents.workspace.gitRepo.fetched.never"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        gitRepoNotes(summary, state.missingSavedBase).forEach { note ->
            Text(text = note, style = AppTextStyles.caption, color = MaterialTheme.colorScheme.error)
        }
        summary.operation?.let { operation ->
            gitRepoOperationBanner(operation, onOpenTerminal = { onOpenTerminal(state.repoRoot) })
        }
    }
}

@Composable
private fun gitRepoBranchLine(summary: VcsRepoSummary) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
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
private fun gitRepoBaseText(summary: VcsRepoSummary): String {
    if (summary.headOid == null) return stringResource("agents.workspace.gitRepo.noCommits")
    val target = summary.target ?: return stringResource("agents.workspace.gitRepo.base.none")
    return if (summary.isOnBase) {
        stringResource("agents.workspace.gitRepo.base.onBase", target.ahead.countText())
    } else {
        stringResource("agents.workspace.gitRepo.base.counts", target.ahead.countText(), target.ref.shortName, target.behind.countText())
    }
}

/** The ▾ button that opens the base picker. Branches load when it opens, and again if a refresh drops them while it is open. */
@Composable
private fun gitRepoBasePicker(state: AgentGitRepoState, summary: VcsRepoSummary) {
    var isOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isOpen, state.branches) { if (isOpen && state.branches == null) state.loadBranches() }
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

@Composable
private fun gitRepoUncommitted(result: VcsRepoResult<Int>?) {
    val (count, reason) = when (result) {
        null -> LOADING_COUNT to null
        is VcsRepoResult.Ok -> result.value.toString() to null
        is VcsRepoResult.Failed -> UNKNOWN_COUNT to stringResource("agents.workspace.gitRepo.uncommitted.failed", result.message)
        VcsRepoResult.Unavailable -> UNKNOWN_COUNT to stringResource("agents.workspace.gitRepo.unavailable")
    }
    themedTooltip(text = reason.orEmpty()) {
        Text(text = stringResource("agents.workspace.gitRepo.uncommitted", count), style = AppTextStyles.body)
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

@Composable
private fun gitRepoOperationBanner(operation: VcsRepoOperation, onOpenTerminal: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), colors = AppColors.cardColors(AppColors.Elevation.RAISED)) {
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
            Text(text = stringResource(operation.messageKey()), style = AppTextStyles.body, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenTerminal, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(stringResource("agents.workspace.gitRepo.openInTerminal"))
            }
        }
    }
}

private fun Int?.countText(): String = this?.toString() ?: UNKNOWN_COUNT

private fun shortRefName(fullRef: String): String = fullRef.removePrefix("refs/heads/").removePrefix(GIT_REMOTE_REF_PREFIX)

private fun VcsRepoOperation.messageKey(): String = when (this) {
    VcsRepoOperation.MERGE -> "agents.workspace.gitRepo.operation.merge"
    VcsRepoOperation.REBASE -> "agents.workspace.gitRepo.operation.rebase"
    VcsRepoOperation.CHERRY_PICK -> "agents.workspace.gitRepo.operation.cherryPick"
    VcsRepoOperation.REVERT -> "agents.workspace.gitRepo.operation.revert"
    VcsRepoOperation.BISECT -> "agents.workspace.gitRepo.operation.bisect"
}

/**
 * Starts the [request]'s action once, when its first [summary] has loaded; Switch Branch opens its dropdown, and Stash
 * and Commit their dialogs. It does not wait: while an operation is in progress or the write guard disables it (R11),
 * the dialog only opens.
 */
@Composable
private fun gitRepoRequestedAction(
    request: AgentGitRepoDialogRequest,
    summary: VcsRepoSummary?,
    writes: GitWriteCoordinator,
    isAgentRunning: Boolean,
) {
    var pendingAction by remember(request) { mutableStateOf(request.action) }
    LaunchedEffect(pendingAction, summary != null) {
        val action = pendingAction
        if (action != null && summary != null) {
            pendingAction = null
            if (summary.operation == null && writes.blockFor(isAgentRunning) == null) writes.startRequested(action)
        }
    }
}

private fun GitWriteCoordinator.startRequested(action: AgentGitRepoAction) {
    when (action) {
        AgentGitRepoAction.FETCH -> fetch()
        AgentGitRepoAction.SWITCH_BRANCH -> isSwitchPickerOpen = true
        AgentGitRepoAction.STASH -> isStashDialogOpen = true
        AgentGitRepoAction.COMMIT -> isCommitDialogOpen = true
    }
}
