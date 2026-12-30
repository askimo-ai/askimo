/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.isSpecified
import java.awt.GraphicsEnvironment

/** Scale relative to Medium for layout dimensions and app-specific sizes, not Material typography. */
val LocalFontScale = compositionLocalOf { 1f }
val LocalCodeFontFamily = compositionLocalOf<FontFamily> { FontFamily.Monospace }

data class FontSettings(
    val uiFontFamily: String = "System Default",
    val codeFontFamily: String = "System Monospace",
    val fontSize: FontSize = FontSize.MEDIUM,
    val customFontScale: Float? = null,
    val lineSpacing: LineSpacing = LineSpacing.NORMAL,
) {
    companion object {
        const val SYSTEM_DEFAULT = "System Default"
        const val SYSTEM_MONOSPACE = "System Monospace"
        const val MIN_CUSTOM_FONT_SCALE = 0.8f
        const val MAX_CUSTOM_FONT_SCALE = 2.5f
    }

    val effectiveScale: Float
        get() = (customFontScale ?: fontSize.scale).coerceIn(MIN_CUSTOM_FONT_SCALE, MAX_CUSTOM_FONT_SCALE)
}

/** Relative to Material's 14sp body and button labels. Medium renders both at 12sp. */
enum class FontSize(val displayName: String, val scale: Float) {
    SMALL("Small", 0.8f),
    MEDIUM("Medium", 12f / 14f),
    LARGE("Large", 1f),
    EXTRA_LARGE("Extra Large", 1.15f),
    XX_LARGE("XX Large", 1.35f),
    XXX_LARGE("XXX Large", 1.6f),
}

enum class LineSpacing(val displayName: String, val multiplier: Float) {
    COMPACT("Compact", 0.9f),
    NORMAL("Normal", 1.0f),
    RELAXED("Relaxed", 1.25f),
    SPACIOUS("Spacious", 1.5f),
}

/**
 * Maps font family names to predefined [FontFamily] types.
 */
private val installedFontFamiliesByLowercase: Map<String, String> by lazy {
    GraphicsEnvironment
        .getLocalGraphicsEnvironment()
        .availableFontFamilyNames
        .associateBy { it.lowercase() }
}

@OptIn(ExperimentalTextApi::class)
private fun resolveInstalledFontFamily(fontName: String): FontFamily? {
    val installedName = installedFontFamiliesByLowercase[fontName.lowercase()] ?: return null
    return FontFamily(installedName)
}

private fun classifyGenericFontFamily(fontName: String): FontFamily = when (fontName.lowercase()) {
    "monospace", "courier", "courier new", "consolas", "monaco", "menlo",
    "dejavu sans mono", "lucida console", "jetbrains mono", "fira code", "source code pro",
    "sf mono", "ui-monospace", "ubuntu mono", "inconsolata",
    -> FontFamily.Monospace

    "serif", "times", "times new roman", "georgia", "palatino",
    "garamond", "baskerville", "book antiqua",
    -> FontFamily.Serif

    "cursive", "comic sans ms", "apple chancery", "brush script mt" -> FontFamily.Cursive

    else -> FontFamily.SansSerif
}

fun loadUiFontFamily(fontName: String): FontFamily = when (fontName) {
    FontSettings.SYSTEM_DEFAULT -> FontFamily.Default

    else -> resolveInstalledFontFamily(fontName)
        ?: classifyGenericFontFamily(fontName)
}

fun loadCodeFontFamily(fontName: String): FontFamily = when (fontName) {
    FontSettings.SYSTEM_MONOSPACE -> FontFamily.Monospace

    FontSettings.SYSTEM_DEFAULT -> FontFamily.Default

    else -> resolveInstalledFontFamily(fontName)
        ?: classifyGenericFontFamily(fontName)
}

/** Keep Material's type scale, but size text fields, placeholders and list items like the ambient body. */
fun createCustomTypography(fontSettings: FontSettings): Typography {
    val material = Typography()
    return material.copy(bodyLarge = material.bodyMedium).scaled(
        factor = fontSettings.effectiveScale,
        uiFontFamily = loadUiFontFamily(fontSettings.uiFontFamily),
        lineSpacing = fontSettings.lineSpacing.multiplier,
    )
}

internal fun Typography.scaled(
    factor: Float,
    uiFontFamily: FontFamily? = null,
    lineSpacing: Float = 1f,
): Typography {
    fun TextStyle.scaled() = copy(
        fontFamily = uiFontFamily ?: fontFamily,
        fontSize = if (fontSize.isSpecified) fontSize * factor else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * factor * lineSpacing else lineHeight,
        letterSpacing = if (letterSpacing.isSpecified) letterSpacing * factor else letterSpacing,
    )

    return copy(
        displayLarge = displayLarge.scaled(),
        displayMedium = displayMedium.scaled(),
        displaySmall = displaySmall.scaled(),
        headlineLarge = headlineLarge.scaled(),
        headlineMedium = headlineMedium.scaled(),
        headlineSmall = headlineSmall.scaled(),
        titleLarge = titleLarge.scaled(),
        titleMedium = titleMedium.scaled(),
        titleSmall = titleSmall.scaled(),
        bodyLarge = bodyLarge.scaled(),
        bodyMedium = bodyMedium.scaled(),
        bodySmall = bodySmall.scaled(),
        labelLarge = labelLarge.scaled(),
        labelMedium = labelMedium.scaled(),
        labelSmall = labelSmall.scaled(),
    )
}
