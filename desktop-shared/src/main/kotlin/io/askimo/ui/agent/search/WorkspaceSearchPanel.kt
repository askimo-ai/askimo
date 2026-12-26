/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.search.workspace.SearchBackend
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.core.search.workspace.WorkspaceSearchFailure
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import java.nio.file.Path

private const val MAX_WARNINGS_IN_TOOLTIP = 20

/** Width of the replace toggle, so the replacement field lines up under the query. */
private val REPLACE_TOGGLE_SIZE = 14.dp

private sealed interface SearchResultRow {
    val key: String
}

private class SearchFileRow(val result: WorkspaceSearchFileResult) : SearchResultRow {
    override val key: String get() = "f:${result.path}"
}

private class SearchMatchRow(val result: WorkspaceSearchFileResult, val match: SearchMatch, val index: Int) : SearchResultRow {
    override val key: String get() = "m:${result.path}:${match.id}"
}

/**
 * The Search mode of the workspace panel: query and options, status and notices, and the lazy
 * list of results grouped by file. [onOpenMatch] opens the file and reveals the match.
 */
@Composable
internal fun workspaceSearchPanel(
    controller: WorkspaceSearchController,
    onOpenMatch: (WorkspaceSearchFileResult, SearchMatch) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(controller) { controller.ensureSearched() }
    Column(modifier = modifier.fillMaxSize()) {
        searchQueryRow(controller)
        if (controller.isReplaceMode) searchReplaceRow(controller)
        if (controller.isDetailsVisible) searchDetails(controller)
        if (controller.scopeFolder != null) searchScopeChip(controller)
        searchStatusRow(controller)
        searchNotices(controller)
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            searchResults(controller, onOpenMatch)
        }
    }
    controller.diff?.let { diff ->
        workspaceReplaceDiffDialog(
            diff = diff,
            replacement = controller.replacementText,
            onDismiss = controller::closeDiff,
        )
    }
}

@Composable
private fun searchQueryRow(controller: WorkspaceSearchController) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(controller.focusRequestKey) {
        if (controller.focusRequestKey != controller.handledFocusRequestKey) {
            controller.handledFocusRequestKey = controller.focusRequestKey
            runCatching { focusRequester.requestFocus() }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        searchIconAction(
            icon = if (controller.isReplaceMode) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            description = stringResource("agents.search.replace.toggle"),
            onClick = controller::toggleReplaceMode,
            iconSize = REPLACE_TOGGLE_SIZE,
            modifier = Modifier.testTag("workspace-search-replace-toggle"),
        )
        searchTextField(
            value = controller.queryField,
            onValueChange = controller::onQueryChange,
            placeholder = stringResource("agents.search.query.placeholder"),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .testTag("workspace-search-query")
                .onPreviewKeyEvent { event ->
                    val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                    if (isEnter && event.type == KeyEventType.KeyDown) {
                        controller.searchNow()
                        true
                    } else {
                        false
                    }
                },
        ) {
            searchOptionToggle(
                label = "Aa",
                description = stringResource("agents.search.option.caseSensitive"),
                isSelected = controller.isCaseSensitive,
                onToggle = controller::toggleCaseSensitive,
            )
            searchOptionToggle(
                label = "ab",
                description = stringResource("agents.search.option.wholeWord"),
                isSelected = controller.isWholeWord,
                onToggle = controller::toggleWholeWord,
                textDecoration = TextDecoration.Underline,
            )
            searchOptionToggle(
                label = ".*",
                description = stringResource("agents.search.option.regex"),
                isSelected = controller.isRegex,
                onToggle = controller::toggleRegex,
            )
        }
        searchIconAction(
            icon = Icons.Default.MoreHoriz,
            description = stringResource("agents.search.details.toggle"),
            onClick = controller::toggleDetails,
            isSelected = controller.isDetailsVisible,
        )
    }
}

@Composable
private fun searchReplaceRow(controller: WorkspaceSearchController) {
    val blocker = controller.replaceBlocker
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        Spacer(modifier = Modifier.width(REPLACE_TOGGLE_SIZE + 10.dp))
        searchTextField(
            value = controller.replacementText,
            onValueChange = controller::onReplacementChange,
            placeholder = stringResource("agents.search.replace.placeholder"),
            modifier = Modifier.weight(1f).testTag("workspace-search-replacement"),
        )
        searchIconAction(
            icon = Icons.Default.FindReplace,
            description = when (blocker) {
                null -> stringResource("agents.search.replace.all")
                WorkspaceReplaceBlocker.BUSY -> stringResource("agents.search.replace.blocked.busy")
                WorkspaceReplaceBlocker.SEARCHING -> stringResource("agents.search.replace.blocked.searching")
                WorkspaceReplaceBlocker.NO_RESULTS -> stringResource("agents.search.replace.blocked.noResults")
                WorkspaceReplaceBlocker.TRUNCATED -> stringResource("agents.search.replace.truncated")
                WorkspaceReplaceBlocker.INVALID_PATTERN -> stringResource("agents.search.replace.invalidPattern")
                WorkspaceReplaceBlocker.PREPARING -> stringResource("agents.search.replace.blocked.preparing")
                WorkspaceReplaceBlocker.NOTHING_SELECTED -> stringResource("agents.search.replace.blocked.nothingSelected")
            },
            onClick = controller::replaceAll,
            isEnabled = blocker == null,
            modifier = Modifier.testTag("workspace-search-replace-all"),
        )
    }
}

@Composable
private fun searchDetails(controller: WorkspaceSearchController) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.small, top = Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        Text(stringResource("agents.search.include.label"), style = AppTextStyles.caption, color = AppColors.secondaryIconColor())
        searchTextField(
            value = controller.includeText,
            onValueChange = controller::onIncludeChange,
            placeholder = stringResource("agents.search.include.placeholder"),
            modifier = Modifier.fillMaxWidth().testTag("workspace-search-include"),
        )
        Text(
            stringResource("agents.search.exclude.label"),
            style = AppTextStyles.caption,
            color = AppColors.secondaryIconColor(),
            modifier = Modifier.padding(top = Spacing.extraSmall),
        )
        searchTextField(
            value = controller.excludeText,
            onValueChange = controller::onExcludeChange,
            placeholder = stringResource("agents.search.exclude.placeholder"),
            modifier = Modifier.fillMaxWidth().testTag("workspace-search-exclude"),
        )
    }
}

@Composable
private fun searchScopeChip(controller: WorkspaceSearchController) {
    val scope = controller.scopeFolder ?: return
    val relative = remember(scope, controller.root) { controller.root.relativize(scope).joinToString("/") }
    Row(
        modifier = Modifier
            .padding(start = Spacing.small, end = Spacing.small, top = Spacing.extraSmall)
            .background(AppColors.surfaceColor(AppColors.Elevation.RAISED), RoundedCornerShape(4.dp))
            .border(1.dp, AppColors.codeBlockBorderColor(), RoundedCornerShape(4.dp))
            .padding(start = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Icon(Icons.Default.Folder, contentDescription = null, tint = AppColors.secondaryIconColor(), modifier = Modifier.size(12.dp))
        themedTooltip(text = scope.toString(), placement = TooltipPlacement.BOTTOM) {
            Text(
                text = stringResource("agents.search.scope.label", relative),
                style = AppTextStyles.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        searchIconAction(
            icon = Icons.Default.Close,
            description = stringResource("agents.search.scope.clear"),
            onClick = controller::clearScope,
            iconSize = 12.dp,
        )
    }
}

@Composable
private fun searchStatusRow(controller: WorkspaceSearchController) {
    val isSearching = controller.status == WorkspaceSearchStatus.SEARCHING
    val isBusy = isSearching || controller.isReplacing || controller.previewStatus == WorkspaceReplacePreviewStatus.PREPARING
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        if (isBusy) {
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
        }
        Text(
            text = searchStatusText(controller),
            style = AppTextStyles.caption,
            color = AppColors.secondaryIconColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("workspace-search-status"),
        )
        if (isSearching) {
            searchIconAction(Icons.Default.Stop, stringResource("agents.search.action.stop"), controller::stop)
        }
        if (controller.undoTransaction != null) {
            searchIconAction(
                icon = Icons.AutoMirrored.Filled.Undo,
                description = stringResource("agents.search.replace.undo"),
                onClick = controller::undoReplace,
                isEnabled = !controller.isReplacing,
                modifier = Modifier.testTag("workspace-search-undo-replace"),
            )
        }
        searchIconAction(
            icon = Icons.Default.Refresh,
            description = stringResource("action.refresh"),
            onClick = controller::searchNow,
            isEnabled = controller.query.isNotEmpty(),
        )
        val areAllCollapsed = controller.results.isNotEmpty() && controller.collapsedPaths.size >= controller.results.size
        searchIconAction(
            icon = if (areAllCollapsed) Icons.Default.UnfoldMore else Icons.Default.UnfoldLess,
            description = stringResource(if (areAllCollapsed) "agents.search.action.expandAll" else "agents.search.action.collapseAll"),
            onClick = { if (areAllCollapsed) controller.expandAll() else controller.collapseAll() },
            isEnabled = controller.results.isNotEmpty(),
        )
        searchIconAction(
            icon = Icons.Outlined.ClearAll,
            description = stringResource("agents.search.action.clear"),
            onClick = controller::clear,
            isEnabled = controller.query.isNotEmpty() || controller.results.isNotEmpty(),
        )
    }
}

@Composable
private fun searchStatusText(controller: WorkspaceSearchController): String {
    val files = controller.results.size
    val matches = controller.matchCount
    return when {
        files > 0 && matches == 1 -> stringResource("agents.search.summary.one")

        files == 1 -> stringResource("agents.search.summary.oneFile", matches)

        files > 1 -> stringResource("agents.search.summary", matches, files)

        controller.status == WorkspaceSearchStatus.SEARCHING && controller.filesScanned > 0 ->
            stringResource("agents.search.status.scanned", controller.filesScanned)

        controller.status == WorkspaceSearchStatus.SEARCHING -> stringResource("agents.search.status.searching")

        else -> ""
    }
}

@Composable
private fun searchNotices(controller: WorkspaceSearchController) {
    val completion = controller.completion
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        if (controller.backend == SearchBackend.JVM_FALLBACK) {
            val reason = controller.fallbackReason ?: "-"
            searchNotice(
                text = stringResource("agents.search.fallback"),
                kind = SearchNoticeKind.INFO,
                tooltip = stringResource("agents.search.fallback.details", reason),
            )
        }
        controller.failure?.let { failure ->
            val text = when (failure.reason) {
                WorkspaceSearchFailure.INVALID_PATTERN -> stringResource("agents.search.failed.invalidPattern", failure.message)
                WorkspaceSearchFailure.MULTILINE_NOT_SUPPORTED -> stringResource("agents.search.failed.multiline")
                WorkspaceSearchFailure.INVALID_SCOPE -> stringResource("agents.search.failed.invalidScope", failure.message)
                WorkspaceSearchFailure.ERROR -> stringResource("agents.search.failed.error", failure.message)
            }
            searchNotice(text = text, kind = SearchNoticeKind.ERROR)
        }
        if (controller.status == WorkspaceSearchStatus.STOPPED) {
            searchNotice(text = stringResource("agents.search.status.stopped"), kind = SearchNoticeKind.INFO)
        }
        if (completion?.isTruncated == true) {
            val key = if (controller.isReplaceMode) "agents.search.replace.truncated" else "agents.search.truncated"
            searchNotice(text = stringResource(key), kind = SearchNoticeKind.WARNING)
        }
        if (controller.isReplaceMode && controller.previewStatus == WorkspaceReplacePreviewStatus.INVALID_PATTERN) {
            searchNotice(text = stringResource("agents.search.replace.invalidPattern"), kind = SearchNoticeKind.WARNING)
        }
        controller.replaceNotice?.let { replaceNotices(controller, it) }
        val regexTimeouts = completion?.regexTimeouts ?: 0
        if (regexTimeouts > 0) {
            searchNotice(text = stringResource("agents.search.regexTimeouts", regexTimeouts), kind = SearchNoticeKind.WARNING)
        }
        if (completion?.areOpenBuffersSkipped == true) {
            searchNotice(text = stringResource("agents.search.openBuffersSkipped"), kind = SearchNoticeKind.INFO)
        }
        val warnings = completion?.warnings.orEmpty()
        if (warnings.isNotEmpty()) {
            searchNotice(
                text = stringResource("agents.search.warnings", warnings.size),
                kind = SearchNoticeKind.WARNING,
                tooltip = warnings.take(MAX_WARNINGS_IN_TOOLTIP).joinToString("\n"),
            )
        }
        if (controller.hasStaleResults) {
            searchNotice(
                text = stringResource("agents.search.stale"),
                kind = SearchNoticeKind.WARNING,
                actionLabel = stringResource("action.refresh"),
                onAction = controller::searchNow,
            )
        }
    }
}

@Composable
private fun replaceNotices(controller: WorkspaceSearchController, notice: WorkspaceReplaceNotice) {
    when (notice) {
        is WorkspaceReplaceNotice.Replaced -> if (notice.files > 0) {
            val text = when {
                notice.matches == 1 -> stringResource("agents.search.replace.done.one")
                notice.files == 1 -> stringResource("agents.search.replace.done.oneFile", notice.matches)
                else -> stringResource("agents.search.replace.done", notice.matches, notice.files)
            }
            searchNotice(
                text = text,
                kind = SearchNoticeKind.INFO,
                actionLabel = stringResource("agents.search.replace.undo.action").takeIf { controller.undoTransaction != null && !controller.isReplacing },
                onAction = controller::undoReplace,
            )
        }

        is WorkspaceReplaceNotice.Undone -> if (notice.files > 0) {
            val text = if (notice.files == 1) {
                stringResource("agents.search.replace.undone.one")
            } else {
                stringResource("agents.search.replace.undone", notice.files)
            }
            searchNotice(text = text, kind = SearchNoticeKind.INFO)
        }
    }
    val issues = notice.issues
    if (issues.isEmpty()) return
    val prefix = if (notice is WorkspaceReplaceNotice.Replaced) "agents.search.replace.conflicts" else "agents.search.replace.undoSkipped"
    val text = if (issues.size == 1) stringResource("$prefix.one") else stringResource(prefix, issues.size)
    val lines = issues.entries.take(MAX_WARNINGS_IN_TOOLTIP).map { (path, issue) ->
        val relative = runCatching { controller.root.relativize(Path.of(path)).joinToString("/") }.getOrDefault(path)
        "$relative: ${replaceIssueText(issue)}"
    }
    searchNotice(text = text, kind = SearchNoticeKind.WARNING, tooltip = lines.joinToString("\n"))
}

@Composable
internal fun replaceIssueText(issue: WorkspaceReplaceIssue): String = when (issue.problem) {
    WorkspaceReplaceProblem.OUT_OF_DATE -> stringResource("agents.search.replace.issue.outOfDate")
    WorkspaceReplaceProblem.CHANGED -> stringResource("agents.search.replace.issue.changed")
    WorkspaceReplaceProblem.CHANGED_SINCE_REPLACE -> stringResource("agents.search.replace.issue.changedSinceReplace")
    WorkspaceReplaceProblem.EXTERNAL_CHANGES -> stringResource("agents.search.replace.issue.externalChanges")
    WorkspaceReplaceProblem.UNREADABLE -> stringResource("agents.search.replace.issue.unreadable", issue.detail ?: "-")
    WorkspaceReplaceProblem.WRITE_FAILED -> stringResource("agents.search.replace.issue.writeFailed", issue.detail ?: "-")
}

internal enum class SearchNoticeKind { INFO, WARNING, ERROR }

/** One line of the panel's notices, with an optional [tooltip] and link-style action. */
@Composable
internal fun searchNotice(
    text: String,
    kind: SearchNoticeKind,
    tooltip: String = "",
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    val (icon, tint) = when (kind) {
        SearchNoticeKind.INFO -> Icons.Outlined.Info to AppColors.secondaryIconColor()
        SearchNoticeKind.WARNING -> Icons.Outlined.WarningAmber to AppColors.warningColor()
        SearchNoticeKind.ERROR -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
    }
    themedTooltip(text = tooltip, placement = TooltipPlacement.BOTTOM) {
        Row(
            modifier = Modifier.fillMaxWidth().testTag("workspace-search-notice"),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 1.dp).size(13.dp))
            Text(
                text = text,
                style = AppTextStyles.caption,
                color = if (kind == SearchNoticeKind.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = actionLabel == null),
            )
            if (actionLabel != null) {
                Text(
                    text = actionLabel,
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .clickable(role = Role.Button, onClick = onAction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = Spacing.micro),
                )
            }
        }
    }
}

@Composable
private fun searchResults(
    controller: WorkspaceSearchController,
    onOpenMatch: (WorkspaceSearchFileResult, SearchMatch) -> Unit,
) {
    val results = controller.results
    val collapsed = controller.collapsedPaths
    val isReplaceMode = controller.isReplaceMode
    val rows = remember(results, collapsed) {
        buildList {
            results.forEach { result ->
                add(SearchFileRow(result))
                if (result.path !in collapsed) result.matches.forEachIndexed { index, match -> add(SearchMatchRow(result, match, index)) }
            }
        }
    }
    val listState = controller.listState
    LaunchedEffect(controller.searchCount) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) listState.scrollToItem(0)
    }

    if (rows.isEmpty()) {
        val hint = when {
            controller.query.isEmpty() -> stringResource("agents.search.empty.hint")
            controller.status == WorkspaceSearchStatus.COMPLETED -> stringResource("agents.search.noResults")
            else -> null
        }
        if (hint != null) {
            Text(
                text = hint,
                style = AppTextStyles.caption,
                color = AppColors.tertiaryIconColor(),
                modifier = Modifier.padding(Spacing.small).testTag("workspace-search-hint"),
            )
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(vertical = Spacing.extraSmall)) {
            items(rows, key = { it.key }, contentType = { it::class }) { row ->
                when (row) {
                    is SearchFileRow -> {
                        val path = row.result.path
                        val issue = if (isReplaceMode) controller.replaceIssue(path) else null
                        searchFileRow(
                            result = row.result,
                            isCollapsed = path in collapsed,
                            isStale = path in controller.stalePaths,
                            isSelected = controller.selectedRowKey == row.key,
                            onClick = {
                                controller.selectedRowKey = row.key
                                // In replace mode a file row shows its diff; the chevron still collapses it.
                                if (isReplaceMode) controller.showDiff(row.result) else controller.toggleCollapsed(path)
                            },
                            onToggleCollapsed = {
                                controller.selectedRowKey = row.key
                                controller.toggleCollapsed(path)
                            },
                            replaceState = if (isReplaceMode) {
                                FileReplaceState(
                                    isIncluded = path !in controller.excludedPaths && issue == null,
                                    issue = issue?.let { replaceIssueText(it) },
                                    onToggleIncluded = { controller.toggleIncluded(path) },
                                )
                            } else {
                                null
                            },
                        )
                    }

                    is SearchMatchRow -> {
                        val path = row.result.path
                        val willReplace = isReplaceMode && path !in controller.excludedPaths && controller.replaceIssue(path) == null
                        searchMatchRow(
                            relativePath = row.result.relativePath,
                            match = row.match,
                            replacement = if (willReplace) controller.replacementFor(row.result, row.index) else null,
                            isSelected = controller.selectedRowKey == row.key,
                            onClick = {
                                controller.selectedRowKey = row.key
                                onOpenMatch(row.result, row.match)
                            },
                        )
                    }
                }
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

/** A file row's Replace checkbox and the reason it can't be replaced, if any. */
internal class FileReplaceState(
    val isIncluded: Boolean,
    val issue: String?,
    val onToggleIncluded: () -> Unit,
)

/** A collapsible file header of the results; also used by the Usages panel. */
@Composable
internal fun searchFileRow(
    result: WorkspaceSearchFileResult,
    isCollapsed: Boolean,
    isStale: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onToggleCollapsed: () -> Unit,
    replaceState: FileReplaceState?,
) {
    val name = result.relativePath.substringAfterLast('/')
    val folder = result.relativePath.substringBeforeLast('/', missingDelimiterValue = "")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .searchRowBackground(isSelected)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(start = Spacing.extraSmall, end = Spacing.small, top = Spacing.micro, bottom = Spacing.micro)
            .testTag("workspace-search-file:${result.relativePath}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        val toggleDescription = stringResource(if (isCollapsed) "agents.search.file.expand" else "agents.search.file.collapse")
        Icon(
            if (isCollapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
            contentDescription = toggleDescription,
            tint = AppColors.secondaryIconColor(),
            modifier = Modifier
                .size(14.dp)
                .clip(RoundedCornerShape(3.dp))
                .clickable(role = Role.Button, onClick = onToggleCollapsed)
                .testTag("workspace-search-collapse:${result.relativePath}"),
        )
        if (replaceState != null) {
            val description = stringResource("agents.search.replace.include")
            themedTooltip(text = description, placement = TooltipPlacement.BOTTOM) {
                Icon(
                    if (replaceState.isIncluded) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = description,
                    tint = if (replaceState.isIncluded) MaterialTheme.colorScheme.primary else AppColors.secondaryIconColor(),
                    modifier = Modifier
                        .size(14.dp)
                        .toggleable(
                            value = replaceState.isIncluded,
                            enabled = replaceState.issue == null,
                            role = Role.Checkbox,
                            onValueChange = { replaceState.onToggleIncluded() },
                        )
                        .testTag("workspace-search-include:${result.relativePath}"),
                )
            }
        }
        fileTypeIcon(fileName = name, size = 14.dp)
        Text(
            text = name,
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (replaceState?.isIncluded == false) 0.6f else 1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = folder,
            style = AppTextStyles.caption,
            color = AppColors.tertiaryIconColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        replaceState?.issue?.let { issue ->
            themedTooltip(text = issue) {
                Icon(
                    Icons.Outlined.ErrorOutline,
                    contentDescription = issue,
                    tint = AppColors.warningColor(),
                    modifier = Modifier.size(12.dp).testTag("workspace-search-issue:${result.relativePath}"),
                )
            }
        }
        if (isStale) {
            themedTooltip(text = stringResource("agents.search.stale.file")) {
                Icon(
                    Icons.Outlined.WarningAmber,
                    contentDescription = stringResource("agents.search.stale.file"),
                    tint = AppColors.warningColor(),
                    modifier = Modifier.size(12.dp),
                )
            }
        }
        Text(
            text = result.matches.size.toString(),
            style = AppTextStyles.badge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .background(AppColors.surfaceColor(AppColors.Elevation.EMPHASIS), RoundedCornerShape(8.dp))
                .padding(horizontal = Spacing.extraSmall),
        )
    }
}

/** A match under its file row: line number and preview, plus an optional trailing [badge]. */
@Composable
internal fun searchMatchRow(
    relativePath: String,
    match: SearchMatch,
    replacement: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    badge: String? = null,
) {
    val highlight = SearchHighlightColors(
        match = AppColors.searchMatchHighlightColor(),
        removed = AppColors.diffRemovedColor(),
        added = AppColors.diffAddedColor(),
    )
    val preview = remember(match.preview, replacement, highlight) { previewText(match.preview, highlight, replacement) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .searchRowBackground(isSelected)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(start = 22.dp, end = Spacing.small, top = Spacing.micro, bottom = Spacing.micro)
            .testTag("workspace-search-match:$relativePath:${match.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Text(
            text = match.line.toString(),
            style = AppTextStyles.codeStyle(AppTextStyles.caption),
            color = AppColors.tertiaryIconColor(),
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 24.dp),
        )
        Text(
            text = preview,
            style = AppTextStyles.codeStyle(AppTextStyles.caption),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (badge != null) {
            Text(
                text = badge,
                style = AppTextStyles.badge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                    .padding(horizontal = Spacing.extraSmall),
            )
        }
    }
}

@Composable
private fun Modifier.searchRowBackground(isSelected: Boolean): Modifier = background(
    if (isSelected) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent,
    RoundedCornerShape(4.dp),
)

/** Theme-resolved highlight colours, so the non-composable text builders can use them. */
private data class SearchHighlightColors(val match: Color, val removed: Color, val added: Color)

/**
 * The preview with the match highlighted, ellipses where the line was cut, and tabs shown as
 * spaces. With a [replacement], the match is struck through and followed by its replacement.
 */
private fun previewText(preview: SearchPreview, colors: SearchHighlightColors, replacement: String? = null): AnnotatedString = buildAnnotatedString {
    val text = preview.text.replace('\t', ' ')
    val start = preview.matchStart.coerceIn(0, text.length)
    val end = preview.matchEnd.coerceIn(start, text.length)
    if (preview.isCutAtStart) append('…')
    append(text, 0, start)
    if (replacement == null) {
        withStyle(SpanStyle(background = colors.match)) { append(text, start, end) }
    } else {
        withStyle(SpanStyle(background = colors.removed, textDecoration = TextDecoration.LineThrough)) { append(text, start, end) }
        withStyle(SpanStyle(background = colors.added)) { append(replacement.singleLine()) }
    }
    append(text, end, text.length)
    if (preview.isCutAtEnd) append('…')
}

/** Shows line breaks as ⏎ and tabs as spaces, so a replacement stays on one row. */
internal fun String.singleLine(): String = replace("\r\n", "⏎").replace('\n', '⏎').replace('\r', '⏎').replace('\t', ' ')

@Composable
private fun searchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = AppTextStyles.caption.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        interactionSource = interactionSource,
        modifier = modifier,
        decorationBox = { inner ->
            searchFieldDecoration(value.isEmpty(), placeholder, interactionSource, inner) {}
        },
    )
}

@Composable
private fun searchTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = AppTextStyles.caption.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        interactionSource = interactionSource,
        modifier = modifier,
        decorationBox = { inner ->
            searchFieldDecoration(value.text.isEmpty(), placeholder, interactionSource, inner, trailing)
        },
    )
}

@Composable
private fun searchFieldDecoration(
    isEmpty: Boolean,
    placeholder: String,
    interactionSource: MutableInteractionSource,
    innerTextField: @Composable () -> Unit,
    trailing: @Composable RowScope.() -> Unit,
) {
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surfaceColor(AppColors.Elevation.RAISED), shape)
            .border(1.dp, if (isFocused) MaterialTheme.colorScheme.primary else AppColors.codeBlockBorderColor(), shape)
            .padding(start = Spacing.small, end = Spacing.micro, top = Spacing.micro, bottom = Spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        Box(modifier = Modifier.weight(1f).padding(vertical = Spacing.micro), contentAlignment = Alignment.CenterStart) {
            if (isEmpty) {
                Text(placeholder, style = AppTextStyles.caption, color = AppColors.tertiaryIconColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            innerTextField()
        }
        trailing()
    }
}

@Composable
private fun searchOptionToggle(
    label: String,
    description: String,
    isSelected: Boolean,
    onToggle: () -> Unit,
    textDecoration: TextDecoration? = null,
) {
    val shape = RoundedCornerShape(3.dp)
    themedTooltip(text = description, placement = TooltipPlacement.BOTTOM) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(shape)
                .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .border(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onToggle() })
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = AppTextStyles.codeStyle(AppTextStyles.caption),
                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = textDecoration,
                maxLines = 1,
            )
        }
    }
}

/** A small icon button with a tooltip and a rounded, not circular, highlight. */
@Composable
internal fun searchIconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
    isSelected: Boolean = false,
    iconSize: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    themedTooltip(text = description, placement = TooltipPlacement.BOTTOM) {
        // A plain Box instead of IconButton, which draws a circular press/focus highlight.
        Box(
            modifier = modifier
                .size(iconSize + 10.dp)
                .clip(shape)
                .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .clickable(enabled = isEnabled, role = Role.Button, onClick = onClick)
                .pointerHoverIcon(if (isEnabled) PointerIcon.Hand else PointerIcon.Default),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = description,
                modifier = Modifier.size(iconSize),
                tint = if (isEnabled) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.disabledContentColor(),
            )
        }
    }
}
