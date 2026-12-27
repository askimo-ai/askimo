/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.ui.agent.common.model.singleLine
import io.askimo.ui.agent.search.model.WorkspaceReplaceDiff
import io.askimo.ui.agent.search.model.WorkspaceReplaceDiffRow
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/** A read-only side-by-side view of what Replace changes in one file: current text left, replaced text right. */
@Composable
internal fun workspaceReplaceDiffDialog(
    diff: WorkspaceReplaceDiff,
    replacement: String,
    onDismiss: () -> Unit,
) {
    AppComponents.scaffoldDialog(
        onDismissRequest = onDismiss,
        width = 1000.dp,
        maxHeightFraction = 0.9f,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Text(
                    text = stringResource("agents.search.replace.diff.title", diff.result.relativePath),
                )
                Text(
                    text = stringResource("agents.search.replace.diff.subtitle", replacement.singleLine()),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        actions = {
            TextButton(onClick = onDismiss) {
                Text(stringResource("action.close"))
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(520.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                .testTag("workspace-replace-diff"),
        ) {
            val rows = diff.rows
            when {
                rows == null && diff.isLoading -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp).align(Alignment.Center),
                    strokeWidth = 2.dp,
                )

                rows == null -> Text(
                    text = stringResource("agents.search.replace.diff.unavailable"),
                    style = AppTextStyles.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.medium),
                )

                else -> diffRowsList(rows)
            }
        }
    }
}

@Composable
private fun diffRowsList(rows: List<WorkspaceReplaceDiffRow>) {
    val listState = rememberLazyListState()
    val lineNumberWidth = remember(rows) {
        val maxLine = rows.maxOfOrNull { (it as? WorkspaceReplaceDiffRow.Line)?.line ?: 0 } ?: 0
        (maxLine.toString().length * 8 + 8).dp
    }
    Box {
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.small)) {
            items(rows) { row ->
                when (row) {
                    is WorkspaceReplaceDiffRow.Gap -> Text(
                        text = stringResource("agents.search.replace.diff.gap", row.lineCount),
                        style = AppTextStyles.caption,
                        color = AppColors.tertiaryIconColor(),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.extraSmall),
                    )

                    is WorkspaceReplaceDiffRow.Line -> Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = Spacing.small)) {
                        val hasChanged = row.beforeChanges.isNotEmpty()
                        val removedColor = AppColors.diffRemovedColor()
                        val addedColor = AppColors.diffAddedColor()
                        diffSide(row.line, highlighted(row.before, row.beforeChanges, removedColor, removed = true), hasChanged, removed = true, lineNumberWidth)
                        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(AppColors.codeBlockBorderColor()))
                        diffSide(row.line, highlighted(row.after, row.afterChanges, addedColor, removed = false), hasChanged, removed = false, lineNumberWidth)
                    }
                }
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun RowScope.diffSide(
    line: Int,
    text: AnnotatedString,
    changed: Boolean,
    removed: Boolean,
    lineNumberWidth: Dp,
) {
    val lineTint = when {
        !changed -> Color.Transparent
        removed -> AppColors.diffRemovedLineColor()
        else -> AppColors.diffAddedLineColor()
    }
    Row(modifier = Modifier.weight(1f).fillMaxHeight().background(lineTint)) {
        Text(
            text = line.toString(),
            style = AppTextStyles.codeStyle(AppTextStyles.caption),
            color = AppColors.tertiaryIconColor(),
            textAlign = TextAlign.End,
            modifier = Modifier.width(lineNumberWidth).padding(end = Spacing.extraSmall),
        )
        Text(
            text = text,
            style = AppTextStyles.codeStyle(AppTextStyles.caption),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(end = Spacing.small),
        )
    }
}

private fun highlighted(text: String, ranges: List<IntRange>, background: Color, removed: Boolean): AnnotatedString = buildAnnotatedString {
    append(text)
    val style = if (removed) {
        SpanStyle(background = background, textDecoration = TextDecoration.LineThrough)
    } else {
        SpanStyle(background = background)
    }
    ranges.forEach { range ->
        val start = range.first.coerceIn(0, text.length)
        val end = (range.last + 1).coerceIn(start, text.length)
        if (end > start) addStyle(style, start, end)
    }
}
