/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.AppColors

// ─────────────────────────────────────────────────────────────────────────────
// Content type icons
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The icon of a kind of content, in the kind's own color. Draw a kind's icon with this, never with a hand-picked
 * `Icons.*` and hue, so the kind looks the same on every screen (see [AppColors.ContentType]).
 *
 * @param type the kind of content.
 * @param contentDescription Accessibility description, or null if decorative.
 * @param size icon size.
 * @param modifier Modifier applied to the icon.
 */
@Composable
fun contentTypeIcon(
    type: AppColors.ContentType,
    contentDescription: String? = null,
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = type.icon,
        contentDescription = contentDescription,
        tint = AppColors.contentTypeColors(type).fill,
        modifier = modifier.size(size),
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Status icons
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Success / completion icon (CheckCircle).
 * Uses onSurface — safe across all 8 themes including dark mode.
 *
 * @param contentDescription Accessibility description, or null if decorative.
 * @param size 24.dp standard; use 32/64.dp for hero placement in dialogs.
 * @param modifier Modifier applied to the icon.
 */
@Composable
fun successIcon(
    contentDescription: String? = null,
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = Icons.Default.CheckCircle,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.size(size),
    )
}

/**
 * Indexed-state icon.
 * Uses checkmark to signal availability in retrieval.
 */
@Composable
fun indexedIcon(
    contentDescription: String? = null,
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = Icons.Default.CheckCircle,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.size(size),
    )
}

/**
 * Not-indexed-state icon.
 * Uses a hollow circle to avoid implying an error state.
 */
@Composable
fun notIndexedIcon(
    contentDescription: String? = null,
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = Icons.Default.RadioButtonUnchecked,
        contentDescription = contentDescription,
        tint = AppColors.warningColor(),
        modifier = modifier.size(size),
    )
}

/**
 * Warning icon. Used for non-destructive but important alerts (e.g. confirm dialogs).
 * Tinted error@80% — visually distinct without being as alarming as a full error.
 *
 * @param contentDescription Accessibility description, or null if decorative.
 * @param size 24.dp standard; use 32.dp for dialog headers.
 * @param modifier Modifier applied to the icon.
 */
@Composable
fun warningIcon(
    contentDescription: String? = null,
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = Icons.Default.Warning,
        contentDescription = contentDescription,
        tint = AppColors.warningColor(),
        modifier = modifier.size(size),
    )
}
