/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AccentColorSchemeTest {

    private val seeds = listOf(
        Color(0xFFF59E0B), // Amber
        Color(0xFF8B5CF6), // Violet
        Color(0xFF10B981), // Emerald
    )

    private val presetSeeds = listOf(
        Color(0xFFFFFFFF), // White
        Color(0xFF707070), // Gray
        Color(0xFF0284C7), // Blue
        Color(0xFF10B981), // Emerald
        Color(0xFF8B5CF6), // Violet
        Color(0xFFE11D48), // Rose
        Color(0xFFF59E0B), // Amber
        Color(0xFF6B4226), // Sepia
        Color(0xFF88C0D0), // Nord
        Color(0xFF4A7C59), // Sage
        Color(0xFF818CF8), // Indigo
    )

    @Test
    fun `accent scheme keeps required contrast in light and dark`() {
        seeds.forEach { seed ->
            val light = applyAccentToColorScheme(seed, isDark = false)
            val dark = applyAccentToColorScheme(seed, isDark = true)

            assertContrastAtLeast(light.primary, light.onPrimary, 4.5f, "light primary/onPrimary")
            assertContrastAtLeast(light.secondaryContainer, light.onSecondaryContainer, 4.5f, "light secondaryContainer/onSecondaryContainer")
            assertContrastAtLeast(light.surface, light.onSurface, 7.0f, "light surface/onSurface")

            assertContrastAtLeast(dark.primary, dark.onPrimary, 4.5f, "dark primary/onPrimary")
            assertContrastAtLeast(dark.secondaryContainer, dark.onSecondaryContainer, 4.5f, "dark secondaryContainer/onSecondaryContainer")
            assertContrastAtLeast(dark.surface, dark.onSurface, 7.0f, "dark surface/onSurface")
        }
    }

    @Test
    fun `accent scheme avoids flat container collapse`() {
        seeds.forEach { seed ->
            val light = applyAccentToColorScheme(seed, isDark = false)
            val dark = applyAccentToColorScheme(seed, isDark = true)

            assertLuminanceGapAtLeast(light.secondaryContainer, light.surface, 0.03f, "light secondaryContainer vs surface")
            assertLuminanceGapAtLeast(light.tertiaryContainer, light.surface, 0.03f, "light tertiaryContainer vs surface")
            assertLuminanceGapAtLeast(dark.secondaryContainer, dark.surface, 0.03f, "dark secondaryContainer vs surface")
            assertLuminanceGapAtLeast(dark.tertiaryContainer, dark.surface, 0.03f, "dark tertiaryContainer vs surface")
        }
    }

    @Test
    fun `white accent uses white main and navigation backgrounds in light mode`() {
        val light = applyAccentToColorScheme(Color.White, isDark = false)

        assertEquals(Color.White, light.background)
        assertEquals(Color.White, light.surface)
        assertEquals(Color.White, AppColors.Background.navigation(light))
    }

    @Test
    fun `selected colors stay visible across presets palette styles and theme modes`() {
        presetSeeds.forEach { seed ->
            ThemePaletteStyle.entries.forEach { paletteStyle ->
                listOf(false, true).forEach { isDark ->
                    val scheme = applyAccentToColorScheme(seed, isDark, paletteStyle)
                    val label = "${toAccentHex(seed)} $paletteStyle dark=$isDark"
                    val selectionLuminance = scheme.primaryContainer.luminance()

                    assertContrastAtLeast(scheme.surface, scheme.primaryContainer, 1.2f, "$label selection/surface")
                    assertContrastAtLeast(
                        scheme.primaryContainer,
                        scheme.onPrimaryContainer,
                        AppColors.Selection.MINIMUM_CONTENT_CONTRAST,
                        "$label selection text",
                    )
                    if (isDark) {
                        assertTrue(selectionLuminance in 0.02f..0.10f, "$label dark selection out of range: $selectionLuminance")
                    } else {
                        assertTrue(selectionLuminance in 0.54f..0.80f, "$label light selection out of range: $selectionLuminance")
                    }
                }
            }
        }
    }

    private fun assertContrastAtLeast(background: Color, foreground: Color, min: Float, label: String) {
        val ratio = contrastRatio(background, foreground)
        assertTrue(ratio >= min, "$label contrast $ratio < $min")
    }

    private fun assertLuminanceGapAtLeast(a: Color, b: Color, min: Float, label: String) {
        val gap = kotlin.math.abs(a.luminance() - b.luminance())
        assertTrue(gap >= min, "$label luminance gap $gap < $min")
    }

    private fun contrastRatio(a: Color, b: Color): Float = AppColors.Contrast.ratio(a, b)
}
