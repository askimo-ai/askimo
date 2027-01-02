/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.search.workspace.SearchBackend
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.WorkspaceSearchFailure
import io.askimo.ui.agent.common.model.SearchNoticeKind
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.view.FileReplaceState
import io.askimo.ui.agent.common.view.searchFileRow
import io.askimo.ui.agent.common.view.searchIconAction
import io.askimo.ui.agent.common.view.searchMatchRow
import io.askimo.ui.agent.common.view.searchNotice
import io.askimo.ui.agent.search.model.WorkspaceReplaceBlocker
import io.askimo.ui.agent.search.model.WorkspaceReplaceIssue
import io.askimo.ui.agent.search.model.WorkspaceReplaceNotice
import io.askimo.ui.agent.search.model.WorkspaceReplacePreviewStatus
import io.askimo.ui.agent.search.model.WorkspaceReplaceProblem
import io.askimo.ui.agent.search.model.WorkspaceSearchGlobs
import io.askimo.ui.agent.search.model.WorkspaceSearchStatus
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.common.components.rememberSyncedTextFieldState
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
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

private val SEARCH_FILE_TYPE_PRESETS = listOf(
    "Java" to "*.java",
    "Kotlin" to "*.{kt,kts}",
    "C#" to "*.cs",
    "C/C++" to "*.{c,h,cc,cpp,cxx,hpp}",
    "JavaScript" to "*.{js,jsx,mjs,cjs}",
    "TypeScript" to "*.{ts,tsx}",
    "Python" to "*.py",
    "Go" to "*.go",
    "Rust" to "*.rs",
    "Swift" to "*.swift",
    "Ruby" to "*.rb",
    "PHP" to "*.php",
    "Shell" to "*.{sh,bash,zsh}",
    "Markdown" to "*.{md,markdown}",
    "SQL" to "*.sql",
    "Properties" to "*.properties",
    "JSON" to "*.json",
    "YAML" to "*.{yaml,yml}",
    "XML" to "*.xml",
    "HTML" to "*.{html,htm}",
    "CSS" to "*.css",
    "TOML" to "*.toml",
)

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
            val _ = runCatching { focusRequester.requestFocus() }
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
            state = controller.queryField,
            onTextChange = controller::onQueryChange,
            onEnterPressed = controller::searchNow,
            placeholder = stringResource("agents.search.query.placeholder"),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .testTag("workspace-search-query"),
            leading = { searchHistoryPicker(controller) },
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
private fun searchHistoryPicker(controller: WorkspaceSearchController) {
    var isExpanded by remember(controller) { mutableStateOf(false) }
    Box {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = AppColors.secondaryIconColor(),
                modifier = Modifier.size(16.dp).testTag("workspace-search-icon"),
            )
            searchIconAction(
                icon = Icons.Default.KeyboardArrowDown,
                description = stringResource("agents.editor.gitDialog.history"),
                onClick = {
                    controller.refreshSearchHistory()
                    isExpanded = controller.searchHistory.isNotEmpty()
                },
                showInteractionIndication = false,
                modifier = Modifier.testTag("workspace-search-history-dropdown"),
            )
        }
        AppComponents.dropdownMenu(
            expanded = isExpanded,
            onDismissRequest = { isExpanded = false },
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            controller.searchHistory.forEachIndexed { index, query ->
                AppComponents.themedDropdownMenuItem(
                    text = {
                        themedTooltip(text = query, placement = TooltipPlacement.RIGHT) {
                            AppComponents.menuItemLabel(query)
                        }
                    },
                    onClick = {
                        controller.selectSearchHistory(query)
                        isExpanded = false
                    },
                    showDivider = index == controller.searchHistory.lastIndex,
                )
            }
            if (controller.searchHistory.isNotEmpty()) {
                AppComponents.themedDropdownMenuItem(
                    text = { AppComponents.menuItemLabel(stringResource("agents.search.history.clear")) },
                    onClick = {
                        controller.clearSearchHistory()
                        isExpanded = false
                    },
                )
            }
        }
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
        ) {
            searchFileTypePresets(
                value = controller.includeText,
                onValueChange = controller::onIncludeChange,
                testTag = "workspace-search-include-presets",
            )
        }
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
        ) {
            searchFileTypePresets(
                value = controller.excludeText,
                onValueChange = controller::onExcludeChange,
                testTag = "workspace-search-exclude-presets",
            )
        }
    }
}

@Composable
private fun searchFileTypePresets(value: String, onValueChange: (String) -> Unit, testTag: String) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        searchIconAction(
            icon = Icons.Default.KeyboardArrowDown,
            description = stringResource("agents.search.fileTypePresets"),
            onClick = { isExpanded = true },
            showInteractionIndication = false,
            modifier = Modifier.testTag(testTag),
        )
        AppComponents.dropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            SEARCH_FILE_TYPE_PRESETS.forEach { (name, mask) ->
                val label = when (name) {
                    "Shell" -> stringResource("agents.search.fileType.shell")
                    "Properties" -> stringResource("agents.search.fileType.properties")
                    else -> name
                }
                AppComponents.themedDropdownMenuItem(
                    text = {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                            AppComponents.menuItemLabel(label)
                            AppComponents.menuItemLabel(mask)
                        }
                    },
                    onClick = {
                        onValueChange(WorkspaceSearchGlobs.appendPreset(value, mask))
                        isExpanded = false
                    },
                )
            }
        }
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
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        searchStatusNotices(controller)
        controller.replaceNotice?.let { replaceNotices(controller, it) }
        searchCompletionNotices(controller)
    }
}

@Composable
private fun searchStatusNotices(controller: WorkspaceSearchController) {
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
    if (controller.completion?.isTruncated == true) {
        val key = if (controller.isReplaceMode) "agents.search.replace.truncated" else "agents.search.truncated"
        searchNotice(text = stringResource(key), kind = SearchNoticeKind.WARNING)
    }
    if (controller.isReplaceMode && controller.previewStatus == WorkspaceReplacePreviewStatus.INVALID_PATTERN) {
        searchNotice(text = stringResource("agents.search.replace.invalidPattern"), kind = SearchNoticeKind.WARNING)
    }
}

@Composable
private fun searchCompletionNotices(controller: WorkspaceSearchController) {
    val completion = controller.completion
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
                    is SearchFileRow -> searchFileResultRow(controller, row, collapsed, isReplaceMode)
                    is SearchMatchRow -> searchMatchResultRow(controller, row, isReplaceMode, onOpenMatch)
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

@Composable
private fun searchFileResultRow(
    controller: WorkspaceSearchController,
    row: SearchFileRow,
    collapsed: Set<String>,
    isReplaceMode: Boolean,
) {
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

@Composable
private fun searchMatchResultRow(
    controller: WorkspaceSearchController,
    row: SearchMatchRow,
    isReplaceMode: Boolean,
    onOpenMatch: (WorkspaceSearchFileResult, SearchMatch) -> Unit,
) {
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

@Composable
private fun searchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val interactionSource = remember { MutableInteractionSource() }
    val state = rememberSyncedTextFieldState(value, onValueChange)
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = AppTextStyles.caption.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        interactionSource = interactionSource,
        modifier = modifier,
        decorator = { inner ->
            searchFieldDecoration(state.text.isEmpty(), placeholder, interactionSource, inner, trailing = trailing)
        },
    )
}

@Composable
private fun searchTextField(
    state: TextFieldState,
    onTextChange: (String) -> Unit,
    onEnterPressed: () -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leading: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val currentOnTextChange by rememberUpdatedState(onTextChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { currentOnTextChange(it) }
    }
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = AppTextStyles.caption.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        interactionSource = interactionSource,
        modifier = modifier,
        decorator = { inner ->
            searchFieldDecoration(
                isEmpty = state.text.isEmpty(),
                placeholder = placeholder,
                interactionSource = interactionSource,
                innerTextField = inner,
                leading = leading,
                trailing = trailing,
                innerTextFieldModifier = Modifier.onImeAwarePreviewKeyEvent(state.composition) { event ->
                    val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                    if (isEnter && event.type == KeyEventType.KeyDown) {
                        onEnterPressed()
                        true
                    } else {
                        false
                    }
                },
            )
        },
    )
}

@Composable
private fun searchFieldDecoration(
    isEmpty: Boolean,
    placeholder: String,
    interactionSource: MutableInteractionSource,
    innerTextField: @Composable () -> Unit,
    leading: @Composable RowScope.() -> Unit = {},
    innerTextFieldModifier: Modifier = Modifier,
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
        leading()
        Box(
            modifier = Modifier.weight(1f).padding(vertical = Spacing.micro).then(innerTextFieldModifier),
            contentAlignment = Alignment.CenterStart,
        ) {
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
