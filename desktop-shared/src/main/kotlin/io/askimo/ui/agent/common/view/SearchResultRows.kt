/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.search.workspace.SearchPreview
import io.askimo.ui.agent.common.model.SearchNoticeKind
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.model.singleLine
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.overflowTooltipText
import io.askimo.ui.common.ui.themedTooltip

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
        searchFileCollapseButton(result.relativePath, isCollapsed, onToggleCollapsed)
        if (replaceState != null) {
            searchFileReplaceCheckbox(result.relativePath, replaceState)
        }
        fileTypeIcon(fileName = name, size = 14.dp)
        overflowTooltipText(
            text = name,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (replaceState?.isIncluded == false) 0.6f else 1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        overflowTooltipText(
            text = folder,
            style = AppTextStyles.caption,
            color = AppColors.tertiaryIconColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        searchFileStatusIcons(result.relativePath, replaceState?.issue, isStale)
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

@Composable
private fun searchFileCollapseButton(relativePath: String, isCollapsed: Boolean, onToggleCollapsed: () -> Unit) {
    val toggleDescription = stringResource(if (isCollapsed) "agents.search.file.expand" else "agents.search.file.collapse")
    Icon(
        if (isCollapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
        contentDescription = toggleDescription,
        tint = AppColors.secondaryIconColor(),
        modifier = Modifier
            .size(14.dp)
            .clip(RoundedCornerShape(3.dp))
            .clickable(role = Role.Button, onClick = onToggleCollapsed)
            .testTag("workspace-search-collapse:$relativePath"),
    )
}

@Composable
private fun searchFileReplaceCheckbox(relativePath: String, replaceState: FileReplaceState) {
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
                .testTag("workspace-search-include:$relativePath"),
        )
    }
}

@Composable
private fun searchFileStatusIcons(relativePath: String, issue: String?, isStale: Boolean) {
    issue?.let { issueText ->
        themedTooltip(text = issueText) {
            Icon(
                Icons.Outlined.ErrorOutline,
                contentDescription = issueText,
                tint = AppColors.warningColor(),
                modifier = Modifier.size(12.dp).testTag("workspace-search-issue:$relativePath"),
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

/** A small icon button with a tooltip and a rounded, not circular, highlight. */
@Composable
internal fun searchIconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
    isSelected: Boolean = false,
    showInteractionIndication: Boolean = true,
    iconSize: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    val clickModifier =
        if (showInteractionIndication) {
            Modifier.clickable(enabled = isEnabled, role = Role.Button, onClick = onClick)
        } else {
            Modifier.clickable(interactionSource = null, indication = null, enabled = isEnabled, role = Role.Button, onClick = onClick)
        }
    themedTooltip(text = description, placement = TooltipPlacement.BOTTOM) {
        // A plain Box instead of IconButton, which draws a circular press/focus highlight.
        Box(
            modifier = modifier
                .size(iconSize + 10.dp)
                .clip(shape)
                .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .then(clickModifier)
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
