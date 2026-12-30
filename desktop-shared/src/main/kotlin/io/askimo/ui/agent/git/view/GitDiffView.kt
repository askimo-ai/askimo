/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.askimo.core.config.AppConfig
import io.askimo.core.language.CodeLanguage
import io.askimo.core.vcs.diff.GitDiffTruncation
import io.askimo.ui.agent.git.model.GitDiffLine
import io.askimo.ui.agent.git.model.GitDiffLineKind
import io.askimo.ui.agent.git.model.parseGitDiffLines
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.LocalCodeFontFamily
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.CodeHighlighter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.text.NumberFormat

internal const val GIT_DIFF_VIEW_TEST_TAG = "agentGitDiffView"

private val GIT_DIFF_MARKER_WIDTH = 24.dp

/**
 * Syntax colors for each line of [lines], or null when [language] has no highlighting. A hunk's
 * old side (context and removed) and new side (context and added) are highlighted as separate
 * snippets, so a construct spanning lines, such as a block comment, follows the right version.
 * Context lines take the new side; header and note lines have no entry.
 */
internal fun highlightGitDiffLines(
    lines: List<GitDiffLine>,
    language: CodeLanguage?,
    theme: CodeHighlighter.Theme,
    codeFontFamily: FontFamily,
): List<AnnotatedString?>? {
    if (language?.highlighting == null) return null
    val result = arrayOfNulls<AnnotatedString>(lines.size)
    lines.indices
        .filter { lines[it].kind in setOf(GitDiffLineKind.CONTEXT, GitDiffLineKind.ADDED, GitDiffLineKind.REMOVED) }
        .groupBy { lines[it].hunk }
        .values
        .forEach { hunk ->
            val oldSide = hunk.filter { lines[it].kind != GitDiffLineKind.ADDED }
            val newSide = hunk.filter { lines[it].kind != GitDiffLineKind.REMOVED }
            highlightGitDiffSide(lines, oldSide, language, theme, codeFontFamily, result) { it == GitDiffLineKind.REMOVED }
            highlightGitDiffSide(lines, newSide, language, theme, codeFontFamily, result) { it != GitDiffLineKind.REMOVED }
        }
    return result.toList()
}

private fun highlightGitDiffSide(
    lines: List<GitDiffLine>,
    indices: List<Int>,
    language: CodeLanguage,
    theme: CodeHighlighter.Theme,
    codeFontFamily: FontFamily,
    result: Array<AnnotatedString?>,
    keep: (GitDiffLineKind) -> Boolean,
) {
    if (indices.isEmpty()) return
    val highlighted = CodeHighlighter.highlight(indices.joinToString("\n") { lines[it].text }, language, theme, codeFontFamily)
    var start = 0
    indices.forEach { index ->
        val end = start + lines[index].text.length
        if (keep(lines[index].kind)) result[index] = highlighted.subSequence(start, end)
        start = end + 1
    }
}

/**
 * A scrolling, syntax-highlighted view of a unified [patch] that fills its parent. Shows old and new
 * line numbers, and a summary row after the last line when [truncation] is set, with an Open in
 * Terminal action when [onOpenInTerminal] is set. Double-clicking a line with a new-side number
 * calls [onOpenLine] with that 1-based number.
 */
@Composable
internal fun gitDiffView(
    filePath: String,
    patch: String,
    truncation: GitDiffTruncation?,
    modifier: Modifier = Modifier,
    onOpenLine: ((Int) -> Unit)? = null,
    onOpenInTerminal: (() -> Unit)? = null,
) {
    val limits = AppConfig.gitDiff
    val lines = remember(patch, limits.maxLineChars) { parseGitDiffLines(patch, limits.maxLineChars) }
    val numberWidth = remember(lines) {
        lines.maxOfOrNull { maxOf(it.oldLine ?: 0, it.newLine ?: 0) }?.run { toString().length } ?: 1
    }
    val language = remember(filePath) {
        CodeLanguage.fromFileName(filePath.substringAfterLast('/').substringAfterLast('\\'))
    }
    val theme = if (AppColors.isCodeBlockDark()) CodeHighlighter.darkTheme() else CodeHighlighter.lightTheme()
    val codeFontFamily = LocalCodeFontFamily.current
    var highlighted by remember(lines, language, theme, codeFontFamily, limits.maxHighlightBytes) {
        mutableStateOf<List<AnnotatedString?>?>(null)
    }
    LaunchedEffect(lines, language, theme, codeFontFamily, limits.maxHighlightBytes) {
        highlighted = withContext(Dispatchers.Default) {
            if (patch.toByteArray(StandardCharsets.UTF_8).size > limits.maxHighlightBytes) {
                null
            } else {
                highlightGitDiffLines(lines, language, theme, codeFontFamily)
            }
        }
    }
    val listState = rememberLazyListState()
    Box(
        modifier = modifier
            .testTag(GIT_DIFF_VIEW_TEST_TAG)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = Spacing.small),
        ) {
            itemsIndexed(lines) { index, line ->
                gitDiffRow(line, highlighted?.getOrNull(index), numberWidth, onOpenLine)
            }
            if (truncation != null) {
                item { gitDiffTruncationRow(truncation, onOpenInTerminal) }
            }
        }
        Box(modifier = Modifier.matchParentSize()) {
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = AppComponents.scrollbarStyle(),
            )
        }
    }
}

@Composable
private fun gitDiffTruncationRow(truncation: GitDiffTruncation, onOpenInTerminal: (() -> Unit)?) {
    val format = remember { NumberFormat.getIntegerInstance() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(
                "agents.editor.gitDiff.truncated",
                format.format(truncation.shownLines),
                format.format(truncation.added),
                format.format(truncation.removed),
            ),
            style = AppTextStyles.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (onOpenInTerminal != null) {
            TextButton(onClick = onOpenInTerminal, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(stringResource("agents.editor.gitHistory.openInTerminal"))
            }
        }
    }
}

@Composable
private fun gitDiffRow(
    line: GitDiffLine,
    highlighted: AnnotatedString?,
    numberWidth: Int,
    onOpenLine: ((Int) -> Unit)?,
) {
    val marker: String
    val markerColor: Color
    val gutterTint: Color
    val lineTint: Color
    when (line.kind) {
        GitDiffLineKind.ADDED -> {
            marker = "+"
            markerColor = AppColors.diffAddedMarkerColor()
            gutterTint = AppColors.diffAddedColor()
            lineTint = AppColors.diffAddedLineColor()
        }

        GitDiffLineKind.REMOVED -> {
            marker = "-"
            markerColor = AppColors.diffRemovedMarkerColor()
            gutterTint = AppColors.diffRemovedColor()
            lineTint = AppColors.diffRemovedLineColor()
        }

        GitDiffLineKind.HUNK -> {
            marker = ""
            markerColor = Color.Unspecified
            gutterTint = AppColors.diffHunkHeaderColor()
            lineTint = AppColors.diffHunkHeaderColor()
        }

        GitDiffLineKind.HEADER, GitDiffLineKind.CONTEXT, GitDiffLineKind.NOTE -> {
            marker = ""
            markerColor = Color.Unspecified
            gutterTint = Color.Transparent
            lineTint = Color.Transparent
        }
    }
    val textColor = when (line.kind) {
        GitDiffLineKind.CONTEXT, GitDiffLineKind.ADDED, GitDiffLineKind.REMOVED -> MaterialTheme.colorScheme.onSurface
        GitDiffLineKind.HUNK -> MaterialTheme.colorScheme.onSurfaceVariant
        GitDiffLineKind.HEADER, GitDiffLineKind.NOTE -> AppColors.tertiaryIconColor()
    }
    val style = AppTextStyles.codeStyle(AppTextStyles.caption)
    val openLine = line.newLine?.takeIf { onOpenLine != null }
    val rowModifier = if (openLine != null && onOpenLine != null) {
        Modifier.pointerInput(openLine, onOpenLine) { detectTapGestures(onDoubleTap = { onOpenLine(openLine) }) }
    } else {
        Modifier
    }
    Row(modifier = rowModifier.fillMaxWidth().height(IntrinsicSize.Min).background(lineTint)) {
        gitDiffLineNumber(line.oldLine, numberWidth, gutterTint)
        gitDiffLineNumber(line.newLine, numberWidth, gutterTint)
        Text(
            text = marker,
            style = style,
            color = markerColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(GIT_DIFF_MARKER_WIDTH).fillMaxHeight().background(gutterTint).padding(vertical = 1.dp),
        )
        Text(
            text = highlighted ?: AnnotatedString(line.text),
            style = style,
            color = textColor,
            modifier = Modifier.weight(1f).padding(start = Spacing.small, end = Spacing.medium, top = 1.dp, bottom = 1.dp),
        )
    }
}

@Composable
private fun gitDiffLineNumber(number: Int?, width: Int, tint: Color) {
    Text(
        text = number?.toString().orEmpty().padStart(width),
        style = AppTextStyles.editorGutter,
        color = AppColors.tertiaryIconColor(),
        softWrap = false,
        maxLines = 1,
        modifier = Modifier.fillMaxHeight().background(tint).padding(start = Spacing.small, top = 1.dp, bottom = 1.dp),
    )
}
