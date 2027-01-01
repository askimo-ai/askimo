/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.askimo.ui.common.terminal.freezeTerminalWhileShown

internal object AppMenuLayouts {
    // Material3's DropdownMenu hardcodes 8.dp of internal vertical padding with no way to
    // override it, leaving a gap at the top/bottom of our content. This cancels it by
    // shrinking the reported size and shifting placement up to fill the popup edge-to-edge.
    private val dropdownVerticalPaddingFix = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val verticalPaddingPx = 8.dp.roundToPx()
        val height = (placeable.height - verticalPaddingPx * 2).coerceAtLeast(0)
        layout(placeable.width, height) {
            placeable.placeRelative(0, -verticalPaddingPx)
        }
    }

    @Composable
    fun themedDropdownMenuItem(
        text: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier,
        isSelected: Boolean,
        showDivider: Boolean,
        enabled: Boolean,
        trailingIcon: (@Composable () -> Unit)?,
        contentPadding: PaddingValues,
    ) {
        DropdownMenuItem(
            text = text,
            onClick = onClick,
            modifier = modifier.pointerHoverIcon(PointerIcon.Hand),
            enabled = enabled,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = if (isSelected) "Selected" else null,
                    modifier = Modifier.size(18.dp),
                    tint = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                )
            },
            trailingIcon = trailingIcon,
            colors = AppColors.menuItemColors(),
            contentPadding = contentPadding,
        )
        if (showDivider) {
            HorizontalDivider(color = AppColors.codeBlockBorderColor())
        }
    }

    @Composable
    fun menuItem(
        text: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier,
        leadingIcon: (@Composable () -> Unit)?,
        trailingIcon: (@Composable () -> Unit)?,
        enabled: Boolean,
        colors: MenuItemColors,
        contentPadding: PaddingValues,
    ) {
        Row(
            modifier = modifier
                .clickable(enabled = enabled, onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand)
                .fillMaxWidth()
                .sizeIn(
                    minWidth = AppComponents.menuItemMinWidth,
                    maxWidth = AppComponents.menuItemMaxWidth,
                    minHeight = AppComponents.menuItemMinHeight,
                )
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProvideTextStyle(AppTextStyles.menuItem) {
                if (leadingIcon != null) {
                    CompositionLocalProvider(
                        LocalContentColor provides if (enabled) colors.leadingIconColor else colors.disabledLeadingIconColor,
                    ) {
                        Box(
                            modifier = Modifier.widthIn(min = 16.dp * LocalFontScale.current),
                            contentAlignment = Alignment.Center,
                        ) {
                            leadingIcon()
                        }
                    }
                    Spacer(Modifier.width(Spacing.small))
                }
                CompositionLocalProvider(
                    LocalContentColor provides if (enabled) colors.textColor else colors.disabledTextColor,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        text()
                    }
                }
                if (trailingIcon != null) {
                    Spacer(Modifier.width(Spacing.large))
                    CompositionLocalProvider(
                        LocalContentColor provides if (enabled) colors.trailingIconColor else colors.disabledTrailingIconColor,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            trailingIcon()
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun dropdownMenu(
        expanded: Boolean,
        onDismissRequest: () -> Unit,
        modifier: Modifier,
        offset: DpOffset,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        if (expanded) freezeTerminalWhileShown()
        val border = AppColors.popupBorderStroke()
        appPopupTheme {
            appMenuTheme {
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = onDismissRequest,
                    offset = offset,
                    modifier = modifier
                        .border(
                            width = border.width,
                            brush = border.brush,
                            shape = RoundedCornerShape(4.dp),
                        )
                        .then(dropdownVerticalPaddingFix),
                    content = content,
                )
            }
        }
    }

    @Composable
    fun anchoredPopup(
        positionProvider: PopupPositionProvider,
        onDismissRequest: () -> Unit,
        modifier: Modifier,
        shape: Shape,
        properties: PopupProperties,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        freezeTerminalWhileShown()
        val border = AppColors.popupBorderStroke()
        Popup(
            popupPositionProvider = positionProvider,
            onDismissRequest = onDismissRequest,
            properties = properties,
        ) {
            appPopupTheme {
                Surface(
                    modifier = modifier.border(border.width, border.brush, shape),
                    shape = shape,
                    color = AppColors.popupContainerColor(),
                    tonalElevation = AppColors.popupSurfaceTonalElevation,
                    shadowElevation = AppColors.popupElevation,
                ) {
                    appMenuTheme { Column(content = content) }
                }
            }
        }
    }
}
