/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.navigation.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.askimo.core.navigation.UsageScope
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.ui.agent.common.model.SearchNoticeKind
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.view.searchFileRow
import io.askimo.ui.agent.common.view.searchIconAction
import io.askimo.ui.agent.common.view.searchMatchRow
import io.askimo.ui.agent.common.view.searchNotice
import io.askimo.ui.agent.navigation.model.CodeNavigationNotice
import io.askimo.ui.agent.navigation.model.UsagesStatus
import io.askimo.ui.agent.navigation.state.CodeNavigationController
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

private const val MAX_WARNINGS_IN_TOOLTIP = 20

private sealed interface UsageRow {
    val key: String
}

private class UsageFileRow(val result: WorkspaceSearchFileResult) : UsageRow {
    override val key: String get() = "f:${result.path}"
}

private class UsageMatchRow(val result: WorkspaceSearchFileResult, val match: SearchMatch) : UsageRow {
    override val key: String get() = "m:${result.path}:${match.id}"
}

/**
 * The Usages mode of the workspace panel: the symbol, the scope, status and notices, and the
 * usages grouped by file like Find in Files results. [onOpenMatch] opens the file at the usage.
 */
@Composable
internal fun codeUsagesPanel(
    controller: CodeNavigationController,
    onOpenMatch: (WorkspaceSearchFileResult, SearchMatch) -> Unit,
    modifier: Modifier = Modifier,
) {
    val request = controller.usagesRequest ?: return
    Column(modifier = modifier.fillMaxSize().testTag("code-usages-panel")) {
        usagesHeader(controller, request.symbol.name)
        usagesScopeRow(controller, hasLanguage = request.language != null)
        usagesNotices(controller)
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            usagesResults(controller, onOpenMatch)
        }
    }
}

@Composable
private fun usagesHeader(controller: CodeNavigationController, symbol: String) {
    val isSearching = controller.status == UsagesStatus.SEARCHING
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        val title = stringResource("agents.usages.title", symbol)
        val symbolStyle = SpanStyle(
            fontFamily = AppTextStyles.codeStyle(AppTextStyles.fieldLabel).fontFamily,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = remember(title, symbol, symbolStyle) { highlightSymbol(title, symbol, symbolStyle) },
            style = AppTextStyles.fieldLabel,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("code-usages-title"),
        )
        if (isSearching) {
            searchIconAction(Icons.Default.Stop, stringResource("agents.search.action.stop"), controller::stop)
        } else {
            searchIconAction(
                icon = Icons.Default.Refresh,
                description = stringResource("action.refresh"),
                onClick = controller::refresh,
                modifier = Modifier.testTag("code-usages-refresh"),
            )
        }
        val results = controller.results
        val areAllCollapsed = results.isNotEmpty() && controller.collapsedPaths.size >= results.size
        searchIconAction(
            icon = if (areAllCollapsed) Icons.Default.UnfoldMore else Icons.Default.UnfoldLess,
            description = stringResource(if (areAllCollapsed) "agents.search.action.expandAll" else "agents.search.action.collapseAll"),
            onClick = { if (areAllCollapsed) controller.expandAll() else controller.collapseAll() },
            isEnabled = results.isNotEmpty(),
        )
        searchIconAction(
            icon = Icons.Default.Close,
            description = stringResource("agents.usages.close"),
            onClick = controller::closeUsages,
            modifier = Modifier.testTag("code-usages-close"),
        )
    }
}

/** [title] with the first occurrence of [symbol] in [style]. */
private fun highlightSymbol(title: String, symbol: String, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    val start = title.indexOf(symbol)
    if (start < 0) {
        append(title)
    } else {
        append(title, 0, start)
        withStyle(style) { append(symbol) }
        append(title, start + symbol.length, title.length)
    }
}

@Composable
private fun usagesScopeRow(controller: CodeNavigationController, hasLanguage: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        if (hasLanguage) {
            usagesScopeTab(
                label = stringResource("agents.usages.scope.family"),
                isSelected = controller.usageScope == UsageScope.FAMILY,
                onClick = { controller.changeScope(UsageScope.FAMILY) },
                tag = "family",
            )
            usagesScopeTab(
                label = stringResource("agents.usages.scope.all"),
                isSelected = controller.usageScope == UsageScope.ALL,
                onClick = { controller.changeScope(UsageScope.ALL) },
                tag = "all",
            )
        }
        Row(
            modifier = Modifier.weight(1f).padding(start = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall, Alignment.End),
        ) {
            if (controller.status == UsagesStatus.SEARCHING) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
            }
            Text(
                text = usagesStatusText(controller),
                style = AppTextStyles.caption,
                color = AppColors.secondaryIconColor(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("code-usages-status"),
            )
        }
    }
}

@Composable
private fun usagesScopeTab(label: String, isSelected: Boolean, onClick: () -> Unit, tag: String) {
    Text(
        text = label,
        style = AppTextStyles.caption,
        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (isSelected) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent)
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro)
            .testTag("code-usages-scope:$tag"),
    )
}

@Composable
private fun usagesStatusText(controller: CodeNavigationController): String {
    val files = controller.results.size
    val usages = controller.usageCount
    return when {
        files > 0 && usages == 1 -> stringResource("agents.usages.summary.one")
        files == 1 -> stringResource("agents.usages.summary.oneFile", usages)
        files > 1 -> stringResource("agents.usages.summary", usages, files)
        controller.status == UsagesStatus.SEARCHING -> stringResource("agents.search.status.searching")
        else -> ""
    }
}

@Composable
private fun usagesNotices(controller: CodeNavigationController) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.small, end = Spacing.small, bottom = Spacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        when (val notice = controller.notice) {
            is CodeNavigationNotice.NoDeclaration -> searchNotice(
                text = stringResource("agents.usages.noDeclaration", notice.symbol),
                kind = SearchNoticeKind.INFO,
            )

            is CodeNavigationNotice.DefinitionFailed -> searchNotice(
                text = stringResource("agents.usages.definitionFailed", notice.symbol),
                kind = SearchNoticeKind.WARNING,
                tooltip = notice.message,
            )

            null -> Unit
        }
        when (controller.status) {
            UsagesStatus.FAILED -> searchNotice(
                text = stringResource("agents.usages.failed", controller.failureMessage ?: "-"),
                kind = SearchNoticeKind.ERROR,
            )

            UsagesStatus.UNAVAILABLE -> searchNotice(
                text = stringResource("agents.usages.unavailable"),
                kind = SearchNoticeKind.INFO,
                tooltip = controller.failureMessage.orEmpty(),
            )

            UsagesStatus.STOPPED -> searchNotice(text = stringResource("agents.search.status.stopped"), kind = SearchNoticeKind.INFO)

            UsagesStatus.SEARCHING, UsagesStatus.COMPLETED -> Unit
        }
        if (!controller.isExact && controller.results.isNotEmpty()) {
            searchNotice(
                text = stringResource("agents.usages.textMatches"),
                kind = SearchNoticeKind.INFO,
                tooltip = stringResource("agents.usages.textMatches.details"),
            )
        }
        if (controller.isTruncated) {
            searchNotice(text = stringResource("agents.usages.truncated"), kind = SearchNoticeKind.WARNING)
        }
        val warnings = controller.warnings
        if (warnings.isNotEmpty()) {
            searchNotice(
                text = stringResource("agents.search.warnings", warnings.size),
                kind = SearchNoticeKind.WARNING,
                tooltip = warnings.take(MAX_WARNINGS_IN_TOOLTIP).joinToString("\n"),
            )
        }
    }
}

@Composable
private fun usagesResults(
    controller: CodeNavigationController,
    onOpenMatch: (WorkspaceSearchFileResult, SearchMatch) -> Unit,
) {
    val results = controller.results
    val collapsed = controller.collapsedPaths
    val rows = remember(results, collapsed) {
        buildList {
            results.forEach { result ->
                add(UsageFileRow(result))
                if (result.path !in collapsed) result.matches.forEach { add(UsageMatchRow(result, it)) }
            }
        }
    }
    val listState = controller.listState
    LaunchedEffect(controller.searchCount) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) listState.scrollToItem(0)
    }

    if (rows.isEmpty()) {
        if (controller.status == UsagesStatus.COMPLETED) {
            Text(
                text = stringResource("agents.usages.noResults"),
                style = AppTextStyles.caption,
                color = AppColors.tertiaryIconColor(),
                modifier = Modifier.padding(Spacing.small).testTag("code-usages-empty"),
            )
        }
        return
    }

    val declarationLabel = stringResource("agents.usages.declaration")
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(vertical = Spacing.extraSmall)) {
            items(rows, key = { it.key }, contentType = { it::class }) { row ->
                when (row) {
                    is UsageFileRow -> {
                        val path = row.result.path
                        searchFileRow(
                            result = row.result,
                            isCollapsed = path in collapsed,
                            isStale = path in controller.stalePaths,
                            isSelected = controller.selectedRowKey == row.key,
                            onClick = {
                                controller.selectedRowKey = row.key
                                controller.toggleCollapsed(path)
                            },
                            onToggleCollapsed = {
                                controller.selectedRowKey = row.key
                                controller.toggleCollapsed(path)
                            },
                            replaceState = null,
                        )
                    }

                    is UsageMatchRow -> searchMatchRow(
                        relativePath = row.result.relativePath,
                        match = row.match,
                        replacement = null,
                        isSelected = controller.selectedRowKey == row.key,
                        onClick = {
                            controller.selectedRowKey = row.key
                            onOpenMatch(row.result, row.match)
                        },
                        badge = declarationLabel.takeIf { controller.isDeclaration(row.result.path, row.match) },
                    )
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
