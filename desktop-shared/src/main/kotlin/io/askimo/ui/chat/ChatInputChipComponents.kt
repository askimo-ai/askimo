/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedRichTooltip
import io.askimo.ui.common.ui.themedTooltip

// Building blocks shared by the selector chips in the chat input's controls row (directives,
// resource collections, tools) and their upward-opening popups.

/** A rounded selector chip: icon and label, highlighted while something is selected. */
@Composable
internal fun selectorChip(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    isActive: Boolean,
    isLoading: Boolean,
    maxLabelWidth: Dp,
    onClick: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val contentColor = if (isActive) MaterialTheme.colorScheme.onSecondaryContainer else AppColors.tertiaryIconColor()
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (isActive) MaterialTheme.colorScheme.secondaryContainer else AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
        tonalElevation = 2.dp,
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                enabled = !isLoading,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            modifier = Modifier.padding(horizontal = Spacing.small),
        ) {
            Icon(icon, contentDescription = contentDescription, tint = contentColor, modifier = Modifier.size(16.dp))
            Text(
                text = label,
                style = AppTextStyles.hint,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = maxLabelWidth),
            )
            trailing()
        }
    }
}

/** Tooltip body with a name, a divider and up to 10 lines of content. */
@Composable
internal fun namedContentTooltip(name: String, content: String, minWidth: Dp, maxWidth: Dp) {
    Column(
        modifier = Modifier
            .widthIn(min = minWidth, max = maxWidth)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(text = name, style = AppTextStyles.caption)
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        Text(text = content, style = AppTextStyles.hint, maxLines = 10, overflow = TextOverflow.Ellipsis)
    }
}

/** Shows [content] with a rich name/content tooltip when [details] is set, else a plain [fallbackText] tooltip. */
@Composable
internal fun chipTooltip(
    details: Pair<String, String>?,
    fallbackText: String,
    minWidth: Dp,
    maxWidth: Dp,
    content: @Composable () -> Unit,
) {
    if (details != null) {
        themedRichTooltip(
            tooltipContent = { namedContentTooltip(details.first, details.second, minWidth, maxWidth) },
            content = content,
        )
    } else {
        themedTooltip(text = fallbackText, content = content)
    }
}

/** Popup opening above its chip, with [width] bounds. */
@Composable
internal fun chipPopup(
    onDismissRequest: () -> Unit,
    minWidth: Dp,
    maxWidth: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    AppComponents.anchoredPopup(
        positionProvider = AboveAnchorPopupPosition,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.widthIn(min = minWidth, max = maxWidth),
        content = content,
    )
}

/** Popup header: title on the left, icon actions on the right, then a divider. */
@Composable
internal fun chipPopupHeader(title: String, actions: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.medium, end = Spacing.extraSmall, top = Spacing.small, bottom = Spacing.small),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = title, style = AppTextStyles.sectionTitle)
        Row(horizontalArrangement = Arrangement.spacedBy(0.dp), content = actions)
    }
    HorizontalDivider()
}

@Composable
internal fun chipPopupHeaderAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    themedTooltip(text = label) {
        IconButton(onClick = onClick, modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand)) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Scrollable popup list capped at 280dp, with [emptyText] when there are no rows. */
@Composable
internal fun chipPopupList(isEmpty: Boolean, emptyText: String, rows: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 280.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        if (isEmpty) popupEmptyText(emptyText)
        rows()
    }
}

@Composable
internal fun popupEmptyText(text: String) {
    Text(
        text = text,
        style = AppTextStyles.bodySecondary,
        modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.medium),
    )
}

/** A selectable popup row: checkbox, single-line label, then [trailing]. The row and the checkbox both toggle. */
@Composable
internal fun checkboxListRow(
    label: String,
    isSelected: Boolean,
    onToggle: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = Spacing.extraSmall, end = Spacing.small, top = Spacing.micro, bottom = Spacing.micro)
            .pointerHoverIcon(PointerIcon.Hand),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalRippleConfiguration provides null) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onToggle() },
                modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand),
            )
        }
        Text(text = label, style = AppTextStyles.body, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}
