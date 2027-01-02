/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.event.EventSeverity
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing

/**
 * Primary action button with filled background.
 * Use for main/confirm actions in dialogs and forms.
 *
 * Features:
 * - Filled background with primary accent color
 * - White text for maximum contrast (from theme)
 * - Hand cursor on hover
 * - High visual prominence
 *
 * @param onClick Called when the button is clicked
 * @param modifier The modifier to be applied to the button
 * @param enabled Whether the button is enabled
 * @param size [ButtonSize.COMPACT] in cards and bars beside one-line text; [ButtonSize.REGULAR] elsewhere
 * @param content The button content (typically Text)
 */
@Composable
fun primaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: ButtonSize = ButtonSize.REGULAR,
    content: @Composable RowScope.() -> Unit,
): Unit = sized(size) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        contentPadding = size.contentPadding,
        modifier = modifier.sizeFor(size).pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
        content = content,
    )
}

/**
 * Secondary action button with outlined style.
 * Use for dismiss/cancel actions in dialogs and forms.
 *
 * Features:
 * - Outlined style with subtle background
 * - Hand cursor on hover
 * - Lower visual prominence than PrimaryButton
 *
 * @param onClick Called when the button is clicked
 * @param modifier The modifier to be applied to the button
 * @param enabled Whether the button is enabled
 * @param size [ButtonSize.COMPACT] in cards and bars beside one-line text; [ButtonSize.REGULAR] elsewhere
 * @param content The button content (typically Text)
 */
@Composable
fun secondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: ButtonSize = ButtonSize.REGULAR,
    content: @Composable RowScope.() -> Unit,
): Unit = sized(size) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = size.contentPadding,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) {
                AppColors.tertiaryIconColor()
            } else {
                AppColors.surfaceColor(AppColors.Elevation.RECESSED)
            },
        ),
        modifier = modifier.sizeFor(size).pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
        content = content,
    )
}

/**
 * Success button for positive, confirming actions that sit next to a [dangerButton], such as Accept all beside Deny all.
 * Filled with the success accent (green); the label is dark or white, whichever reads better on it.
 *
 * @param onClick Called when the button is clicked
 * @param modifier The modifier to be applied to the button
 * @param enabled Whether the button is enabled
 * @param size [ButtonSize.COMPACT] in cards and bars beside one-line text; [ButtonSize.REGULAR] elsewhere
 * @param content The button content (typically Text)
 */
@Composable
fun successButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: ButtonSize = ButtonSize.REGULAR,
    content: @Composable RowScope.() -> Unit,
): Unit = sized(size) {
    val container = AppColors.eventSeverityAccentColor(EventSeverity.SUCCESS)
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = if (container.luminance() > LIGHT_CONTAINER_LUMINANCE) Color.Black else Color.White,
        ),
        contentPadding = size.contentPadding,
        modifier = modifier.sizeFor(size).pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
        content = content,
    )
}

private const val LIGHT_CONTAINER_LUMINANCE = 0.4f

/**
 * Danger button for destructive actions.
 * Use for delete, remove, or other dangerous operations.
 *
 * Features:
 * - Filled background with error/danger color (from theme)
 * - White text for maximum contrast (from theme)
 * - Hand cursor on hover
 * - High visual prominence with warning color
 *
 * @param onClick Called when the button is clicked
 * @param modifier The modifier to be applied to the button
 * @param enabled Whether the button is enabled
 * @param size [ButtonSize.COMPACT] in cards and bars beside one-line text; [ButtonSize.REGULAR] elsewhere
 * @param content The button content (typically Text)
 */
@Composable
fun dangerButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: ButtonSize = ButtonSize.REGULAR,
    content: @Composable RowScope.() -> Unit,
): Unit = sized(size) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        contentPadding = size.contentPadding,
        modifier = modifier.sizeFor(size).pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
        content = content,
    )
}

/**
 * Text-only action in a compact row, such as Diff, Accept or Deny next to a file name in a card. Same label style as
 * [TextButton], with the height and padding of [ButtonSize.COMPACT].
 */
@Composable
fun compactTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
): Unit = sized(ButtonSize.COMPACT) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = ButtonSize.COMPACT.contentPadding,
        modifier = modifier.sizeFor(ButtonSize.COMPACT).pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true),
        content = content,
    )
}

/**
 * The height and padding of the shared buttons. [REGULAR] is Material's default, for dialogs and forms. [COMPACT] is
 * for cards and bars next to single lines of text, such as the approval and change-review cards above the agent input.
 * The label size is the same in both.
 */
enum class ButtonSize {
    REGULAR,
    COMPACT,
    ;

    internal val contentPadding: PaddingValues
        @Composable get() = when (this) {
            REGULAR -> ButtonDefaults.ContentPadding
            COMPACT -> PaddingValues(horizontal = Spacing.medium, vertical = Spacing.extraSmall)
        }
}

private val COMPACT_MIN_WIDTH = 48.dp
private val COMPACT_MIN_HEIGHT = 28.dp

// A non-zero minimum replaces Material's 58 × 40 dp default, which only applies when the incoming minimum is 0.
private fun Modifier.sizeFor(size: ButtonSize): Modifier = when (size) {
    ButtonSize.REGULAR -> this
    ButtonSize.COMPACT -> sizeIn(minWidth = COMPACT_MIN_WIDTH, minHeight = COMPACT_MIN_HEIGHT)
}

/** Drops the 48 dp touch target for a compact button, so it takes only the height it draws. */
@Composable
private fun sized(size: ButtonSize, content: @Composable () -> Unit) {
    if (size == ButtonSize.COMPACT) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified, content = content)
    } else {
        content()
    }
}

/**
 * Link button for navigational actions and external links.
 * Use for hyperlinks, website URLs, and secondary navigation.
 *
 * Features:
 * - Transparent background
 * - Text color matches theme (white in dark mode, black in light mode)
 * - Hand cursor on hover
 * - Lower visual prominence than primary/secondary buttons
 *
 * @param onClick Called when the button is clicked
 * @param modifier The modifier to be applied to the button
 * @param enabled Whether the button is enabled
 * @param content The button content (typically Text with optional Icon)
 */
@Composable
fun linkButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        AppTextStyles.disabledContent
    }

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            modifier = modifier
                .hoverable(interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                )
                .pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true)
                .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall)
                .drawBehind {
                    if (isHovered && enabled) {
                        val strokeWidth = 1.dp.toPx()
                        drawLine(
                            color = contentColor,
                            start = Offset(0f, size.height),
                            end = Offset(size.width, size.height),
                            strokeWidth = strokeWidth,
                        )
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            content()
        }
    }
}
