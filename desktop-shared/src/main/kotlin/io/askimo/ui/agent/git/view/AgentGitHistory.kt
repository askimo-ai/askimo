/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.diff.GitDiffTruncation
import io.askimo.ui.agent.git.model.historyDateFormat
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.model.isBinaryGitPatch
import io.askimo.ui.agent.git.state.GitHistoryState
import io.askimo.ui.agent.git.state.GitHistoryStatus
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Cursor
import java.text.NumberFormat
import java.time.Instant

internal const val GIT_HISTORY_LIST_TEST_TAG = "agentGitHistoryList"
internal const val GIT_HISTORY_DETAILS_TEST_TAG = "agentGitHistoryDetails"

private val HISTORY_LIST_MIN_WIDTH = 220.dp
private val HISTORY_DETAILS_MIN_WIDTH = 320.dp
private val HISTORY_LIST_DEFAULT_WIDTH = 340.dp
private val HISTORY_DIVIDER_WIDTH = 4.dp
private val HISTORY_BODY_MAX_HEIGHT = 160.dp
private const val SHORT_HASH_LENGTH = 7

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
    gitSplitPane(
        modifier = modifier,
        list = { listModifier -> gitHistoryList(state, onOpenHistoryInTerminal, listModifier) },
        details = { detailsModifier -> gitCommitDetails(state, onOpenCommitInTerminal, detailsModifier) },
    )
}

/** [list] on the left and [details] on the right, split by a draggable divider. Each gets the modifier that sizes it. */
@Composable
internal fun gitSplitPane(
    modifier: Modifier = Modifier,
    list: @Composable (Modifier) -> Unit,
    details: @Composable (Modifier) -> Unit,
) {
    var listWidth by rememberSaveable(stateSaver = DpSaver) { mutableStateOf(HISTORY_LIST_DEFAULT_WIDTH) }
    BoxWithConstraints(modifier = modifier) {
        val maxList = (maxWidth - HISTORY_DETAILS_MIN_WIDTH - HISTORY_DIVIDER_WIDTH).coerceAtLeast(0.dp)
        val shownListWidth = listWidth.coerceIn(minOf(HISTORY_LIST_MIN_WIDTH, maxList), maxList)
        Row(modifier = Modifier.fillMaxSize()) {
            list(Modifier.width(shownListWidth).fillMaxHeight())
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
            details(Modifier.weight(1f).fillMaxHeight().padding(start = Spacing.medium))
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

            else -> gitCommitList(
                commits = state.commits,
                selectedId = state.selectedId,
                onSelect = state::select,
                onMoveSelection = state::moveSelection,
                modifier = Modifier.fillMaxWidth().weight(1f),
                testTag = GIT_HISTORY_LIST_TEST_TAG,
                footer = {
                    gitHistoryStatusRow(
                        status = state.status,
                        found = state.commits.size,
                        isShallow = state.isShallow,
                        onStop = state::stop,
                        onLoadMore = state::loadMore,
                    )
                },
            )
        }
    }
}

/** A commit list for the keyboard too: Up and Down move the selection. [footer] follows the last commit. */
@Composable
internal fun gitCommitList(
    commits: List<VcsCommit>,
    selectedId: String?,
    onSelect: (VcsCommit) -> Unit,
    onMoveSelection: (Int) -> Unit,
    modifier: Modifier,
    testTag: String,
    footer: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val selectedIndex = commits.indexOfFirst { it.id == selectedId }
    LaunchedEffect(selectedIndex) { listState.reveal(selectedIndex) }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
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
            items(commits, key = { it.id }) { commit ->
                gitCommitRow(
                    commit = commit,
                    selected = commit.id == selectedId,
                    onClick = {
                        focusRequester.requestFocus()
                        onSelect(commit)
                    },
                )
            }
            item(key = "status") { footer() }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

internal suspend fun LazyListState.reveal(index: Int) {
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
            if (commit.parentIds.size > 1) {
                Text(
                    text = stringResource("agents.editor.gitHistory.merge"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.extraSmall)
                        .padding(horizontal = Spacing.extraSmall),
                )
            }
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

/** The row after the last commit: progress with Stop, Load more, Retry, or the end-of-list notes. [found] is the number of commits listed. */
@Composable
internal fun gitHistoryStatusRow(
    status: GitHistoryStatus,
    found: Int,
    isShallow: Boolean,
    onStop: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val format = remember { NumberFormat.getIntegerInstance() }
    val foundText = format.format(found)
    val (text, action) = when (status) {
        GitHistoryStatus.SEARCHING ->
            stringResource("agents.editor.gitHistory.searching", foundText) to (stringResource("agents.editor.gitHistory.stop") to onStop)

        GitHistoryStatus.PAUSED ->
            stringResource("agents.editor.gitHistory.limitReached", foundText) to (stringResource("agents.editor.gitHistory.loadMore") to onLoadMore)

        GitHistoryStatus.TIMED_OUT ->
            stringResource("agents.editor.gitHistory.timeout") to (stringResource("agents.editor.gitHistory.retry") to onLoadMore)

        GitHistoryStatus.UNAVAILABLE ->
            stringResource("agents.editor.gitHistory.unavailable") to (stringResource("agents.editor.gitHistory.retry") to onLoadMore)

        GitHistoryStatus.IDLE, GitHistoryStatus.COMPLETE, GitHistoryStatus.NOT_TRACKED ->
            (if (isShallow) stringResource("agents.editor.gitHistory.shallow") else null) to null
    }
    if (text == null) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        if (status == GitHistoryStatus.SEARCHING) AppComponents.loadingSpinner(size = 14.dp)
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
internal fun gitHistoryMessage(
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

/** The commit's subject, id with Copy, author, date and parent, the full message on demand, and Open in Terminal. */
@Composable
internal fun gitCommitHeader(commit: VcsCommit, onOpenInTerminal: () -> Unit) {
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
