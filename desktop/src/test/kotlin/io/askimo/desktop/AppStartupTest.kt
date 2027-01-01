/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppStartupTest {
    @Test
    fun `saved scale sets both Java2D and Skiko properties`() {
        assertEquals(
            mapOf(
                SUN_UI_SCALE_PROPERTY to "1.5",
                SKIKO_UI_SCALE_PROPERTY to "1.5",
                SUN_UI_SCALE_ENABLED_PROPERTY to "true",
            ),
            configuredUiScaleProperties(explicitSun = null, explicitSkiko = null, savedScale = 1.5f),
        )
        assertEquals("preferences", uiScaleSource(explicitSun = null, explicitSkiko = null))
    }

    @Test
    fun `explicit JVM flag wins over the saved scale and is not overwritten`() {
        assertEquals(
            mapOf(
                SKIKO_UI_SCALE_PROPERTY to "2.0",
                SUN_UI_SCALE_ENABLED_PROPERTY to "true",
            ),
            configuredUiScaleProperties(explicitSun = 2.0f, explicitSkiko = null, savedScale = 1.25f),
        )
        assertEquals(
            mapOf(
                SUN_UI_SCALE_PROPERTY to "1.75",
                SUN_UI_SCALE_ENABLED_PROPERTY to "true",
            ),
            configuredUiScaleProperties(explicitSun = null, explicitSkiko = 1.75f, savedScale = 1.25f),
        )
        assertEquals("jvm", uiScaleSource(explicitSun = null, explicitSkiko = 1.75f))
    }

    @Test
    fun `sun flag wins when both JVM flags are set`() {
        assertEquals(
            mapOf(SUN_UI_SCALE_ENABLED_PROPERTY to "true"),
            configuredUiScaleProperties(explicitSun = 2.0f, explicitSkiko = 1.5f, savedScale = null),
        )
    }

    @Test
    fun `no configured scale sets nothing`() {
        assertTrue(configuredUiScaleProperties(explicitSun = null, explicitSkiko = null, savedScale = null).isEmpty())
    }

    @Test
    fun `linux auto-detected scale is applied unless it is the platform default`() {
        assertTrue(linuxUiScaleProperties(1.0f).isEmpty())
        assertEquals(
            mapOf(SUN_UI_SCALE_PROPERTY to "2.0", SKIKO_UI_SCALE_PROPERTY to "2.0"),
            linuxUiScaleProperties(2.0f),
        )
    }
}
