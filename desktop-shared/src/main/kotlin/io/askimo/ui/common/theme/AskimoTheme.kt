/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified

/**
 * Size of conversation text relative to the rest of the UI. 1 keeps it the same as the UI (12sp body at the default
 * font size); a lower value makes a conversation read one notch smaller. See [transcriptTheme].
 */
internal const val TRANSCRIPT_TEXT_SCALE = 1f

private val LocalAppTypography = staticCompositionLocalOf<Typography?> { null }
private val LocalTranscriptTypography = staticCompositionLocalOf<Typography?> { null }

/** The app-wide typography, even inside a [transcriptTheme]. */
internal val appTypography: Typography
    @Composable get() = LocalAppTypography.current ?: MaterialTheme.typography

/** [appTypography] scaled by [TRANSCRIPT_TEXT_SCALE]; what [transcriptTheme] applies. */
internal val transcriptTypography: Typography
    @Composable get() = LocalTranscriptTypography.current ?: MaterialTheme.typography.scaled(TRANSCRIPT_TEXT_SCALE)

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
    val transcriptTypography = remember(typography) { typography.scaled(TRANSCRIPT_TEXT_SCALE) }
    val codeFontFamily = remember(fontSettings.codeFontFamily) { loadCodeFontFamily(fontSettings.codeFontFamily) }

    CompositionLocalProvider(
        LocalFontScale provides fontSettings.effectiveScale,
        LocalCodeFontFamily provides codeFontFamily,
        LocalAppTypography provides typography,
        LocalTranscriptTypography provides transcriptTypography,
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = typography) {
            ProvideTextStyle(AppTextStyles.body, content)
        }
    }
}

/**
 * Theme for a chat or agent conversation. Every text token inside, including markdown headings
 * and code, is scaled by [TRANSCRIPT_TEXT_SCALE], which is 1 while conversation text is the same
 * size as the surrounding UI. The chat and agent inputs use [AppTextStyles.input], which matches.
 *
 * Nesting does not compound the scale, and popups, dialogs and tooltips opened from inside
 * return to [appTypography].
 */
@Composable
fun transcriptTheme(content: @Composable () -> Unit) {
    val app = appTypography
    val transcript = transcriptTypography
    CompositionLocalProvider(
        LocalAppTypography provides app,
        LocalTranscriptTypography provides transcript,
    ) {
        MaterialTheme(typography = transcript) {
            ProvideTextStyle(AppTextStyles.body, content)
        }
    }
}

/**
 * Re-applies [appTypography] for content anchored inside a [transcriptTheme] but drawn as part
 * of the surrounding UI, such as tooltips.
 */
@Composable
internal fun appTypographyTheme(content: @Composable () -> Unit) {
    MaterialTheme(typography = appTypography) {
        ProvideTextStyle(AppTextStyles.body, content)
    }
}

/**
 * Nested theme for popups, menus and dialogs. Re-applies the popup color scheme and
 * [appTypography], and keeps [AppTextStyles.body] as the ambient text style, which a bare
 * nested `MaterialTheme` would reset to 16sp.
 */
@Composable
fun appPopupTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors.popupColorScheme(), typography = appTypography) {
        ProvideTextStyle(AppTextStyles.body, content)
    }
}

/**
 * Nested theme for the items of a dropdown menu. Material's `DropdownMenuItem` styles its label with `labelLarge`
 * (14sp), so this makes it [AppTextStyles.menuItem], the size of [AppComponents.menuItem] and the context menus. The
 * ambient text style stays as it was, which a bare nested `MaterialTheme` would reset to 16sp.
 * [AppComponents.dropdownMenu] and [AppComponents.anchoredPopup] apply it already.
 */
@Composable
fun appMenuTheme(content: @Composable () -> Unit) {
    val textStyle = LocalTextStyle.current
    val typography = MaterialTheme.typography.copy(labelLarge = AppTextStyles.menuItem)
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, shapes = MaterialTheme.shapes, typography = typography) {
        ProvideTextStyle(textStyle, content)
    }
}

private fun Typography.scaled(factor: Float): Typography = copy(
    displayLarge = displayLarge.scaled(factor),
    displayMedium = displayMedium.scaled(factor),
    displaySmall = displaySmall.scaled(factor),
    headlineLarge = headlineLarge.scaled(factor),
    headlineMedium = headlineMedium.scaled(factor),
    headlineSmall = headlineSmall.scaled(factor),
    titleLarge = titleLarge.scaled(factor),
    titleMedium = titleMedium.scaled(factor),
    titleSmall = titleSmall.scaled(factor),
    bodyLarge = bodyLarge.scaled(factor),
    bodyMedium = bodyMedium.scaled(factor),
    bodySmall = bodySmall.scaled(factor),
    labelLarge = labelLarge.scaled(factor),
    labelMedium = labelMedium.scaled(factor),
    labelSmall = labelSmall.scaled(factor),
)

private fun TextStyle.scaled(factor: Float): TextStyle = copy(
    fontSize = if (fontSize.isSpecified) fontSize * factor else fontSize,
    lineHeight = if (lineHeight.isSpecified) lineHeight * factor else lineHeight,
    letterSpacing = if (letterSpacing.isSpecified) letterSpacing * factor else letterSpacing,
)
