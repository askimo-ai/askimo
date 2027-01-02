/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.ui.common.theme.AppColors.FileTypeTone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class FileTypeBadgeColorTest {
    @Test
    fun `badge colors follow surface luminance and update when the theme changes`() = runComposeUiTest {
        val darkSurface = Color(0xFFBBBBBB)
        val lightSurface = Color(0xFFBCBCBC)
        assertTrue(darkSurface.luminance() < 0.5f)
        assertTrue(lightSurface.luminance() >= 0.5f)
        var surface by mutableStateOf(darkSurface)
        val backgrounds = mutableMapOf<FileTypeTone, Color>()
        val foregrounds = mutableMapOf<FileTypeTone, Color>()

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(surface = surface)) {
                for (tone in FileTypeTone.entries) {
                    backgrounds[tone] = AppColors.fileTypeBadgeColor(tone)
                    foregrounds[tone] = AppColors.fileTypeBadgeContentColor(tone)
                }
            }
        }

        runOnIdle {
            assertEquals(Color(0xFFFFB74D), backgrounds[FileTypeTone.JAVA])
            assertEquals(Color(0xFFB39DFF), backgrounds[FileTypeTone.KOTLIN])
            assertEquals(Color(0xFF80DEEA), backgrounds[FileTypeTone.VIDEO])
            assertReadable(backgrounds, foregrounds)
            surface = lightSurface
        }
        runOnIdle {
            assertEquals(Color(0xFFA85D00), backgrounds[FileTypeTone.JAVA])
            assertEquals(Color(0xFF6435B8), backgrounds[FileTypeTone.KOTLIN])
            assertEquals(Color(0xFF006874), backgrounds[FileTypeTone.VIDEO])
            assertReadable(backgrounds, foregrounds)
        }
    }

    private fun assertReadable(backgrounds: Map<FileTypeTone, Color>, foregrounds: Map<FileTypeTone, Color>) {
        assertEquals(FileTypeTone.entries.size, backgrounds.size)
        for (tone in FileTypeTone.entries) {
            val background = backgrounds.getValue(tone)
            val foreground = foregrounds.getValue(tone)
            assertTrue(AppColors.Contrast.ratio(background, foreground) >= 4.5f, "$tone has insufficient badge contrast")
        }
    }
}
