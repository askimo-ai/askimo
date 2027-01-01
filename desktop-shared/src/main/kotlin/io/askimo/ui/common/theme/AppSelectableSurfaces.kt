/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal object AppSelectableSurfaces {
    @Composable
    fun clickableCard(
        onClick: (() -> Unit)?,
        modifier: Modifier,
        shape: Shape,
        colors: CardColors,
        content: @Composable ColumnScope.(isHovered: Boolean) -> Unit,
    ) {
        val interactionSource = remember { MutableInteractionSource() }
        val isHovered by interactionSource.collectIsHoveredAsState()
        val isCardHovered = onClick != null && isHovered

        val resolvedColors = if (isCardHovered) AppColors.cardColors(AppColors.Elevation.SELECTED) else colors

        val border = BorderStroke(
            1.dp,
            if (isCardHovered) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            } else {
                AppColors.codeBlockBorderColor()
            },
        )

        Card(
            modifier = modifier
                .clip(shape)
                .then(
                    if (onClick != null) {
                        Modifier
                            .hoverable(interactionSource)
                            .clickable(onClick = onClick)
                            .pointerHoverIcon(PointerIcon.Hand)
                    } else {
                        Modifier
                    },
                ),
            shape = shape,
            colors = resolvedColors,
            border = border,
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            content = { content(isCardHovered) },
        )
    }

    @Composable
    fun filterChip(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        hue: AppColors.CategoricalHue?,
        shape: Shape,
    ) {
        val interactionSource = remember { MutableInteractionSource() }
        val isHovered by interactionSource.collectIsHoveredAsState()
        val isFocused by interactionSource.collectIsFocusedAsState()
        val isEmphasized = selected || isHovered
        val categorical = hue?.let { AppColors.categoricalColors(it) }

        val containerColor = when {
            categorical != null -> if (selected) categorical.fill else categorical.softContainer
            isEmphasized -> AppColors.surfaceColor(AppColors.Elevation.SELECTED)
            else -> AppColors.surfaceColor(AppColors.Elevation.RAISED)
        }
        val contentColor = when {
            !enabled -> AppColors.disabledContentColor()
            categorical != null -> if (selected) categorical.onFill else categorical.onSoftContainer
            isEmphasized -> AppColors.contentColorFor(AppColors.Elevation.SELECTED)
            else -> AppColors.contentColorFor(AppColors.Elevation.RAISED)
        }
        val accentColor = categorical?.fill ?: MaterialTheme.colorScheme.primary
        val borderColor = if (selected) {
            accentColor
        } else if (isHovered) {
            accentColor.copy(alpha = 0.4f)
        } else {
            AppColors.codeBlockBorderColor()
        }
        val borderWidth = if (isFocused) 2.dp else 1.dp

        Box(
            modifier = modifier
                .clip(shape)
                .background(containerColor, shape)
                .border(BorderStroke(borderWidth, borderColor), shape)
                .hoverable(interactionSource, enabled = enabled)
                .selectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onClick,
                )
                .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                Text(text = label, style = AppTextStyles.hint)
            }
        }
    }
}
