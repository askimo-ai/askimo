/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.askimo.core.intent.ToolCategory
import io.askimo.ui.common.theme.AppColors.CategoricalHue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CategoricalHueTest {
    private val lightSurface = Color.White
    private val darkSurface = Color(0xFF121212)

    @Test
    fun `every hue stays readable in solid and soft styles on light and dark surfaces`() {
        for (hue in CategoricalHue.entries) {
            for (isDark in listOf(false, true)) {
                val colors = hue.colors(isDark)
                val surface = if (isDark) darkSurface else lightSurface
                val solidRatio = AppColors.Contrast.ratio(colors.fill, colors.onFill)
                val softRatio = AppColors.Contrast.ratio(colors.softContainer.compositeOver(surface), colors.onSoftContainer)

                assertTrue(solidRatio >= 4.5f, "$hue isDark=$isDark solid contrast $solidRatio")
                assertTrue(softRatio >= 4.5f, "$hue isDark=$isDark soft contrast $softRatio")
            }
        }
    }

    @Test
    fun `at wraps out-of-range and negative indices`() {
        assertEquals(CategoricalHue.entries.last(), CategoricalHue.at(-1))
        assertEquals(CategoricalHue.entries.first(), CategoricalHue.at(CategoricalHue.entries.size))
    }

    @Test
    fun `palette gives every MCP tool category its own hue`() {
        assertTrue(
            ToolCategory.entries.size <= CategoricalHue.entries.size,
            "Add a CategoricalHue for the new ToolCategory so category chips stay unique",
        )
    }

    @Test
    fun `every content type has an icon and a hue of its own`() {
        val types = AppColors.ContentType.entries

        assertEquals(types.size, types.map { it.hue }.toSet().size, "two content types share a hue")
        assertEquals(types.size, types.map { it.icon }.toSet().size, "two content types share an icon")
    }
}
