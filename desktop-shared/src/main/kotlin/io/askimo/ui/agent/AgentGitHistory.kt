/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.config.AppConfig
import io.askimo.core.config.GitDiffConfig
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsHistoryCursor
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsHistoryEvent
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import java.awt.Cursor
import java.nio.file.Path
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Where the History list is. `Paused` covers both Stop and the page limit; Load more continues from the cursor. */
internal enum class GitHistoryStatus { IDLE, SEARCHING, PAUSED, COMPLETE, TIMED_OUT, NOT_TRACKED, UNAVAILABLE }

/**
 * The History view's list, selection and patch for one file. Plain class with Compose state, kept by
 * the Git dialog above its view switch, so switching to Changes and back keeps the list and the
 * running stream. Streams and patch loads run in [scope]; when the dialog closes, the scope is
 * cancelled, which stops git.
 */
@Stable
internal class GitHistoryState(
    private val vcs: WorkspaceVcsStatusProvider,
    private val file: Path,
    val repoRoot: Path,
    private val scope: CoroutineScope,
    private val pageSize: Int = WorkspaceVcsStatusProvider.DEFAULT_HISTORY_LIMIT,
    private val limits: () -> GitDiffConfig = { AppConfig.gitDiff },
) {
    var commits by mutableStateOf<List<VcsCommit>>(emptyList())
        private set
    var status by mutableStateOf(GitHistoryStatus.IDLE)
        private set

    /** Where Load more or Retry continues; null when no older commit exists. */
    var cursor by mutableStateOf<VcsHistoryCursor?>(null)
        private set
    var isShallow by mutableStateOf(false)
        private set
    var selected by mutableStateOf<VcsCommit?>(null)
        private set

    /** The selected commit's patch; null while it loads. */
    var patch by mutableStateOf<VcsCommitPatch?>(null)
        private set

    /** A commit opened from a blame click while its details load. Selected, so the list does not auto-select. */
    var opening by mutableStateOf<GitCommitRef?>(null)
        private set

    /** True when the details of [opening] could not be loaded. */
    var hasOpenFailed by mutableStateOf(false)
        private set

    /** The selected commit's id, including one still [opening]. The list highlights it when it arrives. */
    val selectedId: String? get() = selected?.id ?: opening?.commitId

    private var head: String? = null
    private var listJob: Job? = null
    private var patchJob: Job? = null
    private var commitJob: Job? = null
    private var lastPatchRequest: PatchRequest? = null
    private var generation = 0
    private val patches = object : LinkedHashMap<String, VcsCommitPatch.Text>(PATCH_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VcsCommitPatch.Text>) = size > PATCH_CACHE_SIZE
    }

    /**
     * Called with the repository's current `HEAD`: starts the first load, and reloads when `HEAD` moves
     * (a new commit or checkout). The selection stays, and is highlighted again when its commit arrives.
     */
    fun onHeadChanged(headOid: String?) {
        val previous = head
        head = headOid
        val wasMoved = headOid != null && headOid != previous &&
            (previous != null || status == GitHistoryStatus.NOT_TRACKED || status == GitHistoryStatus.UNAVAILABLE)
        if (status == GitHistoryStatus.IDLE || wasMoved) refresh()
    }

    fun refresh() = load(from = null)

    /** Stops the running stream. The commits found so far stay, and Load more continues after them. */
    fun stop() {
        if (status != GitHistoryStatus.SEARCHING) return
        generation++
        listJob?.cancel()
        status = if (cursor != null) GitHistoryStatus.PAUSED else GitHistoryStatus.COMPLETE
    }

    /** Load more after Stop or the page limit, and Retry after a timeout or failure. */
    fun loadMore() {
        val from = cursor
        if (from == null) refresh() else load(from)
    }

    private fun load(from: VcsHistoryCursor?) {
        val current = ++generation
        listJob?.cancel()
        if (from == null) {
            commits = emptyList()
            cursor = null
            isShallow = false
        }
        status = GitHistoryStatus.SEARCHING
        listJob = scope.launch {
            var hasEnded = false
            vcs.fileHistory(file, from, pageSize).takeWhile { current == generation }.collect { event ->
                when (event) {
                    is VcsHistoryEvent.Commits -> {
                        commits = commits + event.commits
                        cursor = event.cursor
                        if (selectedId == null) event.commits.firstOrNull()?.let(::select)
                    }

                    is VcsHistoryEvent.End -> {
                        hasEnded = true
                        cursor = event.cursor
                        isShallow = isShallow || event.isShallow
                        status = event.reason.toStatus(hasCommits = commits.isNotEmpty())
                    }
                }
            }
            if (!hasEnded && current == generation) {
                status = if (cursor != null) GitHistoryStatus.PAUSED else GitHistoryStatus.COMPLETE
            }
        }
    }

    fun select(commit: VcsCommit) {
        commitJob?.cancel()
        val shouldKeepPatch = selectedId == commit.id && (patch is VcsCommitPatch.Text || patchJob?.isActive == true)
        opening = null
        hasOpenFailed = false
        selected = commit
        if (!shouldKeepPatch) loadPatch(PatchRequest.of(commit))
    }

    /**
     * Shows the commit a blame click points at without waiting for the list: its details and its
     * patch load in parallel, using the parent and paths from the blame line.
     */
    fun openCommit(ref: GitCommitRef) {
        commitJob?.cancel()
        selected = null
        opening = ref
        hasOpenFailed = false
        loadPatch(PatchRequest(ref.commitId, ref.previousCommitId, listOfNotNull(ref.previousPath, ref.path).distinct()))
        commitJob = scope.launch {
            val commit = vcs.commit(ref.repoRoot, ref.commitId, ref.path)
            if (opening == ref) {
                if (commit == null) {
                    hasOpenFailed = true
                } else {
                    // `commit` does not know the previous path; the blame line does.
                    selected = commit.copy(previousPath = ref.previousPath?.takeIf { it != ref.path })
                    opening = null
                }
            }
        }
    }

    /** Retry after the details of a blame-clicked commit failed to load. */
    fun retryOpen() {
        opening?.let(::openCommit)
    }

    /** Moves the selection [delta] rows up or down the list. */
    fun moveSelection(delta: Int) {
        if (commits.isEmpty()) return
        val index = commits.indexOfFirst { it.id == selectedId }
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, commits.lastIndex)
        if (next != index) select(commits[next])
    }

    fun retryPatch() {
        lastPatchRequest?.let(::loadPatch)
    }

    private fun loadPatch(request: PatchRequest) {
        patchJob?.cancel()
        lastPatchRequest = request
        patches[request.commitId]?.let { cachedPatch ->
            patch = cachedPatch
            return
        }
        patch = null
        patchJob = scope.launch {
            val result = vcs.commitPatch(
                repoRoot = repoRoot,
                commitId = request.commitId,
                parentId = request.parentId,
                paths = request.paths,
                limits = limits(),
            )
            if (result is VcsCommitPatch.Text) patches[request.commitId] = result
            if (selectedId == request.commitId) patch = result
        }
    }

    /** One commit's file-scoped patch: against its first parent from the list, or the blame line's parent. */
    private data class PatchRequest(val commitId: String, val parentId: String?, val paths: List<String>) {
        companion object {
            fun of(commit: VcsCommit) = PatchRequest(commit.id, commit.parentIds.firstOrNull(), listOfNotNull(commit.previousPath, commit.path).distinct())
        }
    }

    private fun VcsHistoryEnd.toStatus(hasCommits: Boolean): GitHistoryStatus = when (this) {
        VcsHistoryEnd.COMPLETE -> GitHistoryStatus.COMPLETE
        VcsHistoryEnd.LIMIT -> GitHistoryStatus.PAUSED
        VcsHistoryEnd.IDLE_TIMEOUT -> GitHistoryStatus.TIMED_OUT
        VcsHistoryEnd.NOT_TRACKED -> if (hasCommits) GitHistoryStatus.COMPLETE else GitHistoryStatus.NOT_TRACKED
        VcsHistoryEnd.UNAVAILABLE -> GitHistoryStatus.UNAVAILABLE
    }

    private companion object {
        const val PATCH_CACHE_SIZE = 20
    }
}

internal const val GIT_HISTORY_LIST_TEST_TAG = "agentGitHistoryList"
internal const val GIT_HISTORY_DETAILS_TEST_TAG = "agentGitHistoryDetails"

private val HISTORY_LIST_MIN_WIDTH = 220.dp
private val HISTORY_DETAILS_MIN_WIDTH = 320.dp
private val HISTORY_LIST_DEFAULT_WIDTH = 340.dp
private val HISTORY_DIVIDER_WIDTH = 4.dp
private val HISTORY_BODY_MAX_HEIGHT = 160.dp
private const val SHORT_HASH_LENGTH = 7
private val historyDateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
private val historyDateTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

/**
 * The commit list on the left and the selected commit's details and diff on the right, split by a
 * draggable divider. [onOpenCommitInTerminal] closes the dialog and shows the commit in the terminal;
 * [onOpenHistoryInTerminal], when set, does the same for the file's whole history.
 */
@Composable
internal fun gitHistoryPane(
    state: GitHistoryState,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
    onOpenHistoryInTerminal: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var listWidth by rememberSaveable(stateSaver = DpSaver) { mutableStateOf(HISTORY_LIST_DEFAULT_WIDTH) }
    BoxWithConstraints(modifier = modifier) {
        val maxList = (maxWidth - HISTORY_DETAILS_MIN_WIDTH - HISTORY_DIVIDER_WIDTH).coerceAtLeast(0.dp)
        val shownListWidth = listWidth.coerceIn(minOf(HISTORY_LIST_MIN_WIDTH, maxList), maxList)
        Row(modifier = Modifier.fillMaxSize()) {
            gitHistoryList(state, onOpenHistoryInTerminal, Modifier.width(shownListWidth).fillMaxHeight())
            Box(
                modifier = Modifier
                    .width(HISTORY_DIVIDER_WIDTH)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant)
                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                    .pointerInput(maxList) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            listWidth = (shownListWidth + dragAmount.x.toDp()).coerceIn(minOf(HISTORY_LIST_MIN_WIDTH, maxList), maxList)
                        }
                    },
            )
            gitCommitDetails(
                state = state,
                onOpenCommitInTerminal = onOpenCommitInTerminal,
                modifier = Modifier.weight(1f).fillMaxHeight().padding(start = Spacing.medium),
            )
        }
    }
}

private val DpSaver = Saver<Dp, Float>(save = { it.value }, restore = { it.dp })

@Composable
private fun gitHistoryList(
    state: GitHistoryState,
    onOpenHistoryInTerminal: (() -> Unit)?,
    modifier: Modifier,
) {
    val format = remember { NumberFormat.getIntegerInstance() }
    Column(modifier = modifier.padding(end = Spacing.small)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource("agents.editor.gitHistory.count", format.format(state.commits.size)),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            val refresh = stringResource("agents.editor.gitHistory.refresh")
            themedTooltip(text = refresh) {
                IconButton(onClick = state::refresh, modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.Default.Refresh, contentDescription = refresh, modifier = Modifier.size(16.dp))
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        when {
            state.commits.isEmpty() && state.status == GitHistoryStatus.SEARCHING -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.loading"),
                loading = true,
                action = stringResource("agents.editor.gitHistory.stop") to state::stop,
            )

            state.commits.isEmpty() && state.status in setOf(GitHistoryStatus.COMPLETE, GitHistoryStatus.PAUSED) -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.empty"),
            )

            state.commits.isEmpty() && state.status == GitHistoryStatus.NOT_TRACKED -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.notTracked"),
            )

            state.commits.isEmpty() && state.status == GitHistoryStatus.UNAVAILABLE -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.unavailable"),
                action = onOpenHistoryInTerminal?.let { stringResource("agents.editor.gitHistory.openInTerminal") to it },
            )

            state.commits.isEmpty() && state.status == GitHistoryStatus.TIMED_OUT -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.timeout"),
                action = stringResource("agents.editor.gitHistory.retry") to state::loadMore,
            )

            else -> gitCommitList(state, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun gitCommitList(state: GitHistoryState, modifier: Modifier) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val selectedIndex = state.commits.indexOfFirst { it.id == state.selectedId }
    LaunchedEffect(selectedIndex) { listState.reveal(selectedIndex) }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag(GIT_HISTORY_LIST_TEST_TAG)
                .focusRequester(focusRequester)
                .onPreviewKeyEvent { event ->
                    val delta = when (event.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> 0
                    }
                    if (event.type == KeyEventType.KeyDown && delta != 0) state.moveSelection(delta)
                    delta != 0
                }
                .focusable(),
        ) {
            items(state.commits, key = { it.id }) { commit ->
                gitCommitRow(
                    commit = commit,
                    selected = commit.id == state.selectedId,
                    onClick = {
                        focusRequester.requestFocus()
                        state.select(commit)
                    },
                )
            }
            item(key = "status") { gitHistoryStatusRow(state) }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

private suspend fun LazyListState.reveal(index: Int) {
    if (index < 0) return
    val visible = layoutInfo.visibleItemsInfo
    val isFullyVisible = visible.any { it.index == index && it.offset >= 0 && it.offset + it.size <= layoutInfo.viewportEndOffset }
    if (!isFullyVisible) scrollToItem(index)
}

@Composable
private fun gitCommitRow(commit: VcsCommit, selected: Boolean, onClick: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(
                text = commit.id.take(SHORT_HASH_LENGTH),
                style = AppTextStyles.codeStyle(AppTextStyles.caption),
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = commit.subject,
                style = AppTextStyles.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "${commit.author} · ${historyDateFormat.format(Instant.ofEpochSecond(commit.authorTime))}",
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        commit.previousPath?.let { previousPath ->
            Text(
                text = stringResource("agents.editor.gitHistory.renamedFrom", previousPath),
                style = AppTextStyles.caption,
                color = AppColors.tertiaryIconColor(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The row after the last commit: progress with Stop, Load more, Retry, or the end-of-list notes. */
@Composable
private fun gitHistoryStatusRow(state: GitHistoryState) {
    val format = remember { NumberFormat.getIntegerInstance() }
    val found = format.format(state.commits.size)
    val (text, action) = when (state.status) {
        GitHistoryStatus.SEARCHING ->
            stringResource("agents.editor.gitHistory.searching", found) to (stringResource("agents.editor.gitHistory.stop") to state::stop)

        GitHistoryStatus.PAUSED ->
            stringResource("agents.editor.gitHistory.limitReached", found) to (stringResource("agents.editor.gitHistory.loadMore") to state::loadMore)

        GitHistoryStatus.TIMED_OUT ->
            stringResource("agents.editor.gitHistory.timeout") to (stringResource("agents.editor.gitHistory.retry") to state::loadMore)

        GitHistoryStatus.UNAVAILABLE ->
            stringResource("agents.editor.gitHistory.unavailable") to (stringResource("agents.editor.gitHistory.retry") to state::loadMore)

        GitHistoryStatus.IDLE, GitHistoryStatus.COMPLETE, GitHistoryStatus.NOT_TRACKED ->
            (if (state.isShallow) stringResource("agents.editor.gitHistory.shallow") else null) to null
    }
    if (text == null) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        if (state.status == GitHistoryStatus.SEARCHING) AppComponents.loadingSpinner(size = 14.dp)
        Text(
            text = text,
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        action?.let { (label, onClick) ->
            TextButton(onClick = onClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(label) }
        }
    }
}

@Composable
private fun gitHistoryMessage(
    text: String,
    loading: Boolean = false,
    action: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(Spacing.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        if (loading) AppComponents.loadingSpinner()
        Text(text = text, style = AppTextStyles.bodySecondary)
        action?.let { (label, onClick) ->
            TextButton(onClick = onClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(label) }
        }
    }
}

@Composable
private fun gitCommitDetails(
    state: GitHistoryState,
    onOpenCommitInTerminal: (VcsCommit) -> Unit,
    modifier: Modifier,
) {
    val commit = state.selected
    Column(modifier = modifier.testTag(GIT_HISTORY_DETAILS_TEST_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        when {
            commit != null -> gitCommitDetails(state, commit, onOpenCommitInTerminal)

            state.opening != null && state.hasOpenFailed -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.unavailable"),
                action = stringResource("agents.editor.gitHistory.retry") to state::retryOpen,
            )

            state.opening != null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AppComponents.loadingSpinner()
            }

            state.commits.isNotEmpty() -> gitHistoryMessage(stringResource("agents.editor.gitHistory.selectCommit"))
        }
    }
}

@Composable
private fun ColumnScope.gitCommitDetails(state: GitHistoryState, commit: VcsCommit, onOpenCommitInTerminal: (VcsCommit) -> Unit) {
    gitCommitHeader(commit, onOpenInTerminal = { onOpenCommitInTerminal(commit) })
    Box(modifier = Modifier.fillMaxWidth().weight(1f).padding(top = Spacing.small, bottom = Spacing.small)) {
        when (val patch = state.patch) {
            null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AppComponents.loadingSpinner() }

            is VcsCommitPatch.Text -> when {
                isBinaryGitPatch(patch.patch) -> gitHistoryMessage(stringResource("agents.editor.gitDiff.binaryChanged"))

                patch.patch.isBlank() -> gitHistoryMessage(stringResource("agents.editor.gitHistory.noChanges"))

                else -> gitDiffView(
                    filePath = commit.path,
                    patch = patch.patch,
                    truncation = if (patch.isTruncated) {
                        GitDiffTruncation(patch.patch.count { it == '\n' }, patch.added ?: 0, patch.removed ?: 0)
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxSize(),
                    onOpenInTerminal = { onOpenCommitInTerminal(commit) },
                )
            }

            VcsCommitPatch.TimedOut -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.timeout"),
                action = stringResource("agents.editor.gitHistory.retry") to state::retryPatch,
            )

            VcsCommitPatch.Unavailable -> gitHistoryMessage(
                text = stringResource("agents.editor.gitHistory.unavailable"),
                action = stringResource("agents.editor.gitHistory.retry") to state::retryPatch,
            )
        }
    }
}

@Composable
private fun gitCommitHeader(commit: VcsCommit, onOpenInTerminal: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var isBodyVisible by remember(commit.id) { mutableStateOf(false) }
    val meta = AppTextStyles.caption
    val metaColor = MaterialTheme.colorScheme.onSurfaceVariant
    SelectionContainer {
        Text(text = commit.subject, style = AppTextStyles.itemTitle.copy(fontWeight = FontWeight.SemiBold))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer {
            Text(text = commit.id, style = AppTextStyles.codeStyle(meta), color = metaColor)
        }
        val copy = stringResource("agents.editor.gitHistory.copyHash")
        themedTooltip(text = copy) {
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(commit.id)) },
                modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = copy, modifier = Modifier.size(14.dp))
            }
        }
    }
    SelectionContainer {
        Text(text = "${commit.author} <${commit.authorEmail}>", style = meta, color = metaColor)
    }
    val date = historyDateTimeFormat.format(Instant.ofEpochSecond(commit.authorTime))
    val parent = commit.parentIds.firstOrNull()?.let { stringResource("agents.editor.gitHistory.parent", it.take(SHORT_HASH_LENGTH)) }
    Text(text = listOfNotNull(date, parent).joinToString(" · "), style = meta, color = metaColor)
    commit.previousPath?.let {
        Text(text = stringResource("agents.editor.gitHistory.renamedFrom", it), style = meta, color = metaColor)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (commit.body.isNotBlank()) {
            TextButton(onClick = { isBodyVisible = !isBodyVisible }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(stringResource(if (isBodyVisible) "agents.editor.gitHistory.hideMessage" else "agents.editor.gitHistory.showMessage"))
            }
        }
        TextButton(onClick = onOpenInTerminal, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
            Text(stringResource("agents.editor.gitHistory.openInTerminal"))
        }
    }
    if (isBodyVisible) {
        SelectionContainer(
            modifier = Modifier.fillMaxWidth().heightIn(max = HISTORY_BODY_MAX_HEIGHT).verticalScroll(rememberScrollState()),
        ) {
            Text(text = commit.body.trimEnd(), style = AppTextStyles.body)
        }
    }
}
