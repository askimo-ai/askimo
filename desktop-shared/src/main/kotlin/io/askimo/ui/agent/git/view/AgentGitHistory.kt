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
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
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
import io.askimo.ui.agent.git.model.historyDateTimeFormat
import io.askimo.ui.agent.git.model.isBinaryGitPatch
import io.askimo.ui.agent.git.state.GitHistoryState
import io.askimo.ui.agent.git.state.GitHistoryStatus
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppContextMenuItem
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Cursor
import java.text.NumberFormat
import java.time.Instant

internal const val GIT_HISTORY_LIST_TEST_TAG = "agentGitHistoryList"
internal const val GIT_HISTORY_DETAILS_TEST_TAG = "agentGitHistoryDetails"
internal const val GIT_HISTORY_DIVIDER_TEST_TAG = "agentGitHistoryDivider"
internal const val GIT_COMMIT_UNPUSHED_TEST_TAG = "agentGitCommitUnpushed"

/** The ⋮ button of a commit's row has this tag, then `-` and the commit's id. */
internal const val GIT_COMMIT_MENU_TEST_TAG = "agentGitCommitMenu"

private val COMMIT_MENU_BUTTON_SIZE = 24.dp
private val HISTORY_LIST_MIN_WIDTH = 220.dp
private val HISTORY_DETAILS_MIN_WIDTH = 320.dp
private val HISTORY_LIST_DEFAULT_WIDTH = 340.dp
private val HISTORY_DIVIDER_WIDTH = 4.dp
private val HISTORY_BODY_MAX_HEIGHT = 160.dp
private val UNPUSHED_BAR_WIDTH = 3.dp
private const val SHORT_HASH_LENGTH = 7
private const val UNPUSHED_MARK = "↑"
private const val DIMMED_ALPHA = 0.6f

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
        dividerTestTag = GIT_HISTORY_DIVIDER_TEST_TAG,
        list = { listModifier -> gitHistoryList(state, onOpenHistoryInTerminal, listModifier) },
        details = { detailsModifier -> gitCommitDetails(state, onOpenCommitInTerminal, detailsModifier) },
    )
}

/**
 * [list] on the left and [details] on the right, split by a draggable divider. Each gets the modifier that sizes it. The
 * list starts at [listDefaultWidth] and stays between [listMinWidth] and the width that leaves [detailsMinWidth]. The
 * list has no margin, so its rows run to the divider and to the left edge; the details keep one on both sides.
 */
@Composable
internal fun gitSplitPane(
    modifier: Modifier = Modifier,
    listDefaultWidth: Dp = HISTORY_LIST_DEFAULT_WIDTH,
    listMinWidth: Dp = HISTORY_LIST_MIN_WIDTH,
    detailsMinWidth: Dp = HISTORY_DETAILS_MIN_WIDTH,
    dividerTestTag: String? = null,
    list: @Composable (Modifier) -> Unit,
    details: @Composable (Modifier) -> Unit,
) {
    var listWidth by rememberSaveable(stateSaver = DpSaver) { mutableStateOf(listDefaultWidth) }
    BoxWithConstraints(modifier = modifier) {
        val maxList = (maxWidth - detailsMinWidth - HISTORY_DIVIDER_WIDTH).coerceAtLeast(0.dp)
        val minList = minOf(listMinWidth, maxList)
        val shownListWidth = listWidth.coerceIn(minList, maxList)
        Row(modifier = Modifier.fillMaxSize()) {
            list(Modifier.width(shownListWidth).fillMaxHeight())
            Box(
                modifier = Modifier
                    .width(HISTORY_DIVIDER_WIDTH)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant)
                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                    .then(if (dividerTestTag != null) Modifier.testTag(dividerTestTag) else Modifier)
                    .pointerInput(minList, maxList) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            // Reads the width each time: this handler outlives the composition that started it.
                            listWidth = (listWidth.coerceIn(minList, maxList) + dragAmount.x.toDp()).coerceIn(minList, maxList)
                        }
                    },
            )
            details(Modifier.weight(1f).fillMaxHeight().padding(horizontal = Spacing.medium))
        }
    }
}

internal val DpSaver = Saver<Dp, Float>(save = { it.value }, restore = { it.dp })

@Composable
private fun gitHistoryList(
    state: GitHistoryState,
    onOpenHistoryInTerminal: (() -> Unit)?,
    modifier: Modifier,
) {
    val format = remember { NumberFormat.getIntegerInstance() }
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.extraSmall, bottom = Spacing.extraSmall),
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

/**
 * Commits listed above a list's own, under [header]: the "Only on <upstream>" group. They are dimmed, since the list's
 * branch does not have them; [commits] is empty while the group is closed. [footer] follows the last of them.
 */
internal class GitCommitGroup(
    val key: String,
    val commits: List<VcsCommit>,
    val selectedId: String?,
    val onSelect: (VcsCommit) -> Unit,
    val header: @Composable () -> Unit,
    val footer: @Composable () -> Unit,
    val menuEntries: (@Composable (VcsCommit) -> List<AppContextMenuItem>)? = null,
)

/**
 * A commit list for the keyboard too: Up and Down move the selection, and Left calls [onLeft] when set. [leading]
 * lists a group first; [unpushedHint] gives the tooltip of a commit's ↑ mark, or null for none. [footer] follows the
 * last commit. With [menuEntries], a right-click on a commit opens its menu, and so does its ⋮ button, which shows on
 * the selected row and on hover; the group has its own.
 */
@Composable
internal fun gitCommitList(
    commits: List<VcsCommit>,
    selectedId: String?,
    onSelect: (VcsCommit) -> Unit,
    onMoveSelection: (Int) -> Unit,
    modifier: Modifier,
    testTag: String,
    onLeft: (() -> Unit)? = null,
    leading: GitCommitGroup? = null,
    unpushedHint: (VcsCommit) -> String? = { null },
    menuEntries: (@Composable (VcsCommit) -> List<AppContextMenuItem>)? = null,
    footer: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    // The group's header, commits and footer come first.
    val leadingCount = if (leading != null) leading.commits.size + 2 else 0
    val leadingIndex = if (leading != null) leading.commits.indexOfFirst { it.id == leading.selectedId } else -1
    val ownIndex = commits.indexOfFirst { it.id == selectedId }
    val selectedIndex = when {
        leadingIndex >= 0 -> leadingIndex + 1
        ownIndex >= 0 -> ownIndex + leadingCount
        else -> -1
    }
    LaunchedEffect(selectedIndex) { listState.reveal(selectedIndex) }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag(testTag)
                .focusRequester(focusRequester)
                .gitListKeys(onMoveSelection, onLeft = onLeft)
                .focusable(),
        ) {
            if (leading != null) {
                // Keys apart from the list's own, which can have the same commits while either reloads.
                item(key = "${leading.key}:header") { leading.header() }
                items(leading.commits, key = { "${leading.key}:${it.id}" }) { commit ->
                    gitCommitRow(
                        commit = commit,
                        selected = commit.id == leading.selectedId,
                        isDimmed = true,
                        onClick = {
                            focusRequester.requestFocus()
                            leading.onSelect(commit)
                        },
                        menuEntries = leading.menuEntries?.let { entries -> { entries(commit) } },
                    )
                }
                item(key = "${leading.key}:footer") { leading.footer() }
            }
            items(commits, key = { it.id }) { commit ->
                gitCommitRow(
                    commit = commit,
                    selected = commit.id == selectedId,
                    unpushedHint = unpushedHint(commit),
                    onClick = {
                        focusRequester.requestFocus()
                        onSelect(commit)
                    },
                    menuEntries = menuEntries?.let { entries -> { entries(commit) } },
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

/**
 * The keys of a list: Up and Down call [onMoveSelection] with -1 and 1, and Left and Right call [onLeft] and [onRight]
 * when they are set. A key the list does not handle goes on to the next handler.
 */
internal fun Modifier.gitListKeys(
    onMoveSelection: (Int) -> Unit,
    onLeft: (() -> Unit)? = null,
    onRight: (() -> Unit)? = null,
): Modifier = onPreviewKeyEvent { event ->
    val action: (() -> Unit)? = when (event.key) {
        Key.DirectionUp -> {
            { onMoveSelection(-1) }
        }

        Key.DirectionDown -> {
            { onMoveSelection(1) }
        }

        Key.DirectionLeft -> onLeft

        Key.DirectionRight -> onRight

        else -> null
    }
    if (action != null && event.type == KeyEventType.KeyDown) action()
    action != null
}

internal suspend fun LazyListState.reveal(index: Int) {
    if (index < 0) return
    val visible = layoutInfo.visibleItemsInfo
    val isFullyVisible = visible.any { it.index == index && it.offset >= 0 && it.offset + it.size <= layoutInfo.viewportEndOffset }
    if (!isFullyVisible) scrollToItem(index)
}

/**
 * A commit's row: its short id, a ↑ mark with [unpushedHint] as its tooltip when it is not pushed yet, the merge badge,
 * the subject, the author and time. A commit not pushed yet also has a green bar on its left edge and, unless
 * [selected], a green tint. [isDimmed] fades it, for a commit the listed branch does not have. With [menuEntries], a
 * right-click opens the row's menu, and so does its ⋮ button, which shows on the selected row and on hover.
 */
@Composable
private fun gitCommitRow(
    commit: VcsCommit,
    selected: Boolean,
    onClick: () -> Unit,
    unpushedHint: String? = null,
    isDimmed: Boolean = false,
    menuEntries: (@Composable () -> List<AppContextMenuItem>)? = null,
) {
    val rowMenu = remember { GitRowMenu() }
    val menu = rowMenu.takeIf { menuEntries != null }
    gitRowWithMenu(menu, entries = { menuEntries?.invoke().orEmpty() }, modifier = Modifier.fillMaxWidth()) {
        gitCommitRowContent(commit, selected, onClick, unpushedHint, isDimmed, menu)
    }
}

@Composable
private fun gitCommitRowContent(
    commit: VcsCommit,
    selected: Boolean,
    onClick: () -> Unit,
    unpushedHint: String?,
    isDimmed: Boolean,
    menu: GitRowMenu?,
) {
    val unpushed = AppColors.categoricalColors(AppColors.CategoricalHue.GREEN)
    val isUnpushed = unpushedHint != null
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val background = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        isUnpushed -> unpushed.softContainer.compositeOver(MaterialTheme.colorScheme.surface)
        else -> MaterialTheme.colorScheme.surface
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .then(if (isUnpushed) Modifier.drawBehind { drawRect(unpushed.fill, size = Size(UNPUSHED_BAR_WIDTH.toPx(), size.height)) } else Modifier)
            .hoverable(interaction)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall)
            .alpha(if (isDimmed) DIMMED_ALPHA else 1f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(
                text = commit.id.take(SHORT_HASH_LENGTH),
                style = AppTextStyles.codeStyle(AppTextStyles.caption),
                color = MaterialTheme.colorScheme.primary,
            )
            unpushedHint?.let { hint ->
                themedTooltip(text = hint) {
                    Text(
                        text = UNPUSHED_MARK,
                        style = AppTextStyles.caption,
                        fontWeight = FontWeight.Bold,
                        color = unpushed.fill,
                        modifier = Modifier.testTag(GIT_COMMIT_UNPUSHED_TEST_TAG),
                    )
                }
            }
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
                style = AppTextStyles.bodyCompact,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // The space stays reserved, so the row doesn't change height when the button shows.
            if (menu != null) {
                Box(modifier = Modifier.size(COMMIT_MENU_BUTTON_SIZE)) {
                    if (selected || isHovered) gitRowMenuButton(menu, testTag = "$GIT_COMMIT_MENU_TEST_TAG-${commit.id}")
                }
            }
        }
        Text(
            text = "${commit.author} · ${historyDateTimeFormat.format(Instant.ofEpochSecond(commit.authorTime))}",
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

/**
 * The commit's subject, id with Copy, author, date and parent, the full message on demand, and Open in Terminal. When
 * [isCompact], for a narrow column, the id is shortened; Copy still copies all of it.
 */
@Composable
internal fun gitCommitHeader(commit: VcsCommit, onOpenInTerminal: () -> Unit, isCompact: Boolean = false) {
    val clipboard = LocalClipboardManager.current
    var isBodyVisible by remember(commit.id) { mutableStateOf(false) }
    val meta = AppTextStyles.caption
    val metaColor = MaterialTheme.colorScheme.onSurfaceVariant
    SelectionContainer {
        Text(text = commit.subject, style = AppTextStyles.itemTitle.copy(fontWeight = FontWeight.SemiBold))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer {
            Text(text = if (isCompact) commit.id.take(SHORT_HASH_LENGTH) else commit.id, style = AppTextStyles.codeStyle(meta), color = metaColor)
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
