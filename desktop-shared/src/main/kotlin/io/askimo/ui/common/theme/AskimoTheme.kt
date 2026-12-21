/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

/**
 * Root theme shared by every desktop entry point.
 *
 * Applies the user's [FontSettings] (UI font, code font, scale, line spacing) and sets the
 * ambient text style to [AppTextStyles.body]. Material otherwise defaults to 16sp
 * `bodyLarge`, which would make every unstyled `Text` and text field larger than body text.
 */
@Composable
fun askimoTheme(
    colorScheme: ColorScheme,
    fontSettings: FontSettings,
    content: @Composable () -> Unit,
) {
    val typography = remember(fontSettings) { createCustomTypography(fontSettings) }
    val codeFontFamily = remember(fontSettings.codeFontFamily) { loadCodeFontFamily(fontSettings.codeFontFamily) }

    CompositionLocalProvider(
        LocalFontScale provides fontSettings.effectiveScale,
        LocalCodeFontFamily provides codeFontFamily,
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = typography) {
            ProvideTextStyle(AppTextStyles.body, content)
        }
    }
}

/**
 * Nested theme for popups, menus and dialogs. Re-applies the popup color scheme and keeps
 * [AppTextStyles.body] as the ambient text style, which a bare nested `MaterialTheme` would
 * reset to 16sp.
 */
@Composable
fun appPopupTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors.popupColorScheme()) {
        ProvideTextStyle(AppTextStyles.body, content)
    }
}
