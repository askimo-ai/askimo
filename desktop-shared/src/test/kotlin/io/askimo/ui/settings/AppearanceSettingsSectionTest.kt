/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.BackgroundImage
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.ThemePaletteStyle
import io.askimo.ui.common.theme.ThemePreferences
import io.askimo.ui.common.theme.applyAccentToColorScheme
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.theme.parseAccentColor
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Drives the whole Appearance page, so the accent-color and background-image sections can be
 * refactored without changing what the user sees or what gets saved.
 */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AppearanceSettingsSectionTest {

    private data class Saved(
        val accent: String?,
        val palette: ThemePaletteStyle,
        val background: BackgroundImage,
        val mode: ThemeMode,
    )

    private lateinit var saved: Saved

    @BeforeEach
    fun resetPreferences() {
        saved = Saved(
            ThemePreferences.accentColorHex.value,
            ThemePreferences.themePaletteStyle.value,
            ThemePreferences.backgroundImage.value,
            ThemePreferences.themeMode.value,
        )
        ThemePreferences.setAccentColorHex(null)
        ThemePreferences.setThemePaletteStyle(ThemePaletteStyle.BALANCED)
        ThemePreferences.setBackgroundImage(BackgroundImage.None)
        ThemePreferences.setThemeMode(ThemeMode.LIGHT)
    }

    @AfterEach
    fun restorePreferences() {
        ThemePreferences.setAccentColorHex(saved.accent)
        ThemePreferences.setThemePaletteStyle(saved.palette)
        ThemePreferences.setBackgroundImage(saved.background)
        ThemePreferences.setThemeMode(saved.mode)
    }

    private var theme: ColorScheme? = null

    private fun ComposeUiTest.show() {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                theme = MaterialTheme.colorScheme
                appearanceSettingsSection()
            }
        }
        waitForIdle()
    }

    // ── accent field ─────────────────────────────────────────────────────────

    private fun ComposeUiTest.accentField() = onNode(hasSetTextAction() and hasText(stringResource("settings.appearance.accent.label")))

    private fun SemanticsNodeInteraction.typed(): String = fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ComposeUiTest.type(text: String) {
        // Scrolling needs the clock to advance; the debounce tests pause it and scroll beforehand.
        if (mainClock.autoAdvance) accentField().performScrollTo()
        accentField().performTextReplacement(text)
    }

    private fun ComposeUiTest.hasResetButton() = onAllNodesWithText(stringResource("settings.appearance.accent.reset")).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hasInvalidMessage() = onAllNodesWithText(stringResource("settings.appearance.accent.invalid")).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `a valid hex typed into the field is applied, normalized, only after the debounce`() = runComposeUiTest {
        show()
        accentField().performScrollTo()
        mainClock.autoAdvance = false

        type("#e11d48")
        mainClock.advanceTimeBy(250)
        assertNull(ThemePreferences.accentColorHex.value)

        mainClock.advanceTimeBy(150)
        assertEquals("#E11D48", ThemePreferences.accentColorHex.value)
    }

    @Test
    fun `an invalid hex shows the error and is never applied`() = runComposeUiTest {
        show()
        assertFalse(hasInvalidMessage())

        type("#12")
        mainClock.advanceTimeBy(1_000)

        assertTrue(hasInvalidMessage())
        assertNull(ThemePreferences.accentColorHex.value)
    }

    @Test
    fun `an emptied field shows no error and applies nothing`() = runComposeUiTest {
        show()
        type("#12")
        assertTrue(hasInvalidMessage())

        type("")
        mainClock.advanceTimeBy(1_000)

        assertFalse(hasInvalidMessage())
        assertNull(ThemePreferences.accentColorHex.value)
    }

    @Test
    fun `whitespace around what is typed is trimmed away`() = runComposeUiTest {
        show()

        type("  #E11D48 ")

        assertEquals("#E11D48", accentField().typed())
    }

    @Test
    fun `an accent saved elsewhere replaces what is in the field`() = runComposeUiTest {
        show()
        type("#12")

        ThemePreferences.setAccentColorHex("#10B981")
        waitForIdle()

        assertEquals("#10B981", accentField().typed())
        assertFalse(hasInvalidMessage())
    }

    // ── presets ──────────────────────────────────────────────────────────────

    private fun ComposeUiTest.presetTile(label: String, hex: String) = onNode(hasText(label) and hasText(hex) and hasClickAction())

    private fun ComposeUiTest.selectedCardColor(): Color = onNode(hasText("Light") and hasClickAction()).cardColor()!!

    private fun SemanticsNodeInteraction.cardColor(): Color? = (fetchSemanticsNode().config.firstOrNull { it.key.name == "BackgroundColor" }?.value as? ColorProducer)?.invoke()

    private fun ComposeUiTest.isSelected(label: String, hex: String): Boolean = presetTile(label, hex).cardColor() == selectedCardColor()

    private fun ComposeUiTest.selectedPresets(): List<String> = listOf(
        "White" to "#FFFFFF",
        "Blue" to "#0284C7",
        "Emerald" to "#10B981",
        "Violet" to "#8B5CF6",
        "Rose" to "#E11D48",
        "Amber" to "#F59E0B",
        "Gray" to "#707070",
        "Sepia" to "#6B4226",
        "Ocean" to "#0284C7",
        "Nord" to "#88C0D0",
        "Sage" to "#4A7C59",
        "Indigo" to "#818CF8",
    ).filter { (label, hex) -> isSelected(label, hex) }.map { it.first }

    @Test
    fun `with no accent set, only the white preset is marked`() = runComposeUiTest {
        show()

        assertEquals(listOf("White"), selectedPresets())
    }

    @Test
    fun `clicking a preset applies it at once, fills the field and marks it`() = runComposeUiTest {
        show()

        presetTile("Rose", "#E11D48").performScrollTo().performClick()
        waitForIdle()

        assertEquals("#E11D48", ThemePreferences.accentColorHex.value)
        assertEquals("#E11D48", accentField().typed())
        assertEquals(listOf("Rose"), selectedPresets())
    }

    @Test
    fun `presets that share a hex are marked together`() = runComposeUiTest {
        show()

        presetTile("Blue", "#0284C7").performScrollTo().performClick()
        waitForIdle()

        assertEquals(listOf("Blue", "Ocean"), selectedPresets())
    }

    @Test
    fun `a typed hex marks its preset before the debounce applies it`() = runComposeUiTest {
        show()
        accentField().performScrollTo()
        presetTile("Emerald", "#10B981").performScrollTo()
        mainClock.autoAdvance = false

        type("#10b981")
        mainClock.advanceTimeBy(50)

        assertNull(ThemePreferences.accentColorHex.value)
        assertEquals(listOf("Emerald"), selectedPresets())
    }

    @Test
    fun `an invalid or unmatched entry marks no preset`() = runComposeUiTest {
        show()

        type("#12")
        assertEquals(emptyList<String>(), selectedPresets())

        type("#123456")
        assertEquals(emptyList<String>(), selectedPresets())
    }

    @Test
    fun `reset shows only with a saved accent and clears the preference and the field`() = runComposeUiTest {
        show()
        assertFalse(hasResetButton())

        presetTile("Violet", "#8B5CF6").performScrollTo().performClick()
        waitForIdle()
        assertTrue(hasResetButton())

        onNodeWithText(stringResource("settings.appearance.accent.reset")).performScrollTo().performClick()
        waitForIdle()

        assertNull(ThemePreferences.accentColorHex.value)
        assertEquals("", accentField().typed())
        assertFalse(hasResetButton())
        assertEquals(listOf("White"), selectedPresets())
    }

    // ── palette style ────────────────────────────────────────────────────────

    private fun ComposeUiTest.paletteOption(title: String) = onNode(hasText(title) and hasClickAction())

    @Test
    fun `choosing a palette style saves it and marks only that option`() = runComposeUiTest {
        show()
        paletteOption("Balanced").assert(hasContentDescription("Selected"))

        paletteOption("Vibrant").performScrollTo().performClick()
        waitForIdle()

        assertEquals(ThemePaletteStyle.VIBRANT, ThemePreferences.themePaletteStyle.value)
        paletteOption("Vibrant").assert(hasContentDescription("Selected"))
        assertEquals(
            0,
            onAllNodesWithText("Balanced").fetchSemanticsNodes().count { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Selected") == true
            },
        )
    }

    // ── preview swatches ─────────────────────────────────────────────────────

    @Test
    fun `the five preview swatches are labeled`() = runComposeUiTest {
        show()

        listOf("Navigation", "Background", "Primary", "Container", "On Container").forEach {
            onNodeWithText(it).performScrollTo().assertExists()
        }
    }

    /** Reads the color of the swatch drawn directly above its [label]. */
    private fun ComposeUiTest.swatchColor(label: String): Color {
        val label = onNodeWithText(label).performScrollTo().fetchSemanticsNode()
        val density = label.layoutInfo.density.density
        val bounds = label.boundsInRoot
        val x = ((bounds.left + bounds.right) / 2).toInt()
        val y = (bounds.top - 18 * density).toInt()
        return onRoot().captureToImage().toPixelMap()[x, y]
    }

    private fun assertSameColor(expected: Color, actual: Color) {
        fun delta(a: Float, b: Float) = abs(a - b) * 255
        val close = delta(expected.red, actual.red) <= 2 &&
            delta(expected.green, actual.green) <= 2 &&
            delta(expected.blue, actual.blue) <= 2
        assertTrue(close, "expected $expected but was $actual")
    }

    @Test
    fun `a valid accent previews the scheme it would produce in the current mode`() = runComposeUiTest {
        show()

        type("#E11D48")
        val light = applyAccentToColorScheme(parseAccentColor("#E11D48")!!, isDark = false, paletteStyle = ThemePaletteStyle.BALANCED)
        assertSameColor(light.primary, swatchColor("Primary"))
        assertSameColor(light.primaryContainer, swatchColor("Container"))
        assertSameColor(light.background, swatchColor("Background"))
    }

    @Test
    fun `the dark mode previews the dark scheme`() = runComposeUiTest {
        ThemePreferences.setThemeMode(ThemeMode.DARK)
        show()

        type("#E11D48")
        val dark = applyAccentToColorScheme(parseAccentColor("#E11D48")!!, isDark = true, paletteStyle = ThemePaletteStyle.BALANCED)
        assertSameColor(dark.primary, swatchColor("Primary"))
        assertSameColor(dark.background, swatchColor("Background"))
    }

    @Test
    fun `the preview follows the chosen palette style`() = runComposeUiTest {
        ThemePreferences.setThemePaletteStyle(ThemePaletteStyle.VIBRANT)
        show()

        type("#E11D48")
        val vibrant = applyAccentToColorScheme(parseAccentColor("#E11D48")!!, isDark = false, paletteStyle = ThemePaletteStyle.VIBRANT)
        assertSameColor(vibrant.primary, swatchColor("Primary"))
    }

    @Test
    fun `with no usable accent the preview shows the current theme`() = runComposeUiTest {
        show()

        assertSameColor(theme!!.primary, swatchColor("Primary"))

        type("#12")
        assertSameColor(theme!!.primary, swatchColor("Primary"))
    }

    // ── background image ─────────────────────────────────────────────────────

    private val presetNames = BackgroundImage.availablePresets.map { it.displayName }

    private fun backgroundsDir(): File = AskimoHome.base().resolve("backgrounds").toFile().apply { mkdirs() }

    private fun storedBackground(): File = File(backgroundsDir(), "custom_background.png").also {
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", it)
    }

    private fun ComposeUiTest.tile(label: String) = onNode(hasText(label) and hasClickAction())

    private fun SemanticsNodeInteraction.isMarkedSelected(): Boolean = fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.ContentDescription)?.contains("Selected") == true

    private fun SemanticsNodeInteraction.imageDescription(description: String): Boolean = fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true

    private fun ComposeUiTest.hasRemoveButton() = onAllNodesWithContentDescription("Remove custom background").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `by default the none tile is marked and the presets and the browse tile are offered`() = runComposeUiTest {
        show()

        assertTrue(tile("None").isMarkedSelected())
        assertTrue(presetNames.isNotEmpty())
        presetNames.forEach { assertFalse(tile(it).isMarkedSelected(), it) }
        assertFalse(tile("Browse").isMarkedSelected())
        assertFalse(hasRemoveButton())
    }

    @Test
    fun `preset tiles show their image and the none tile does not`() = runComposeUiTest {
        show()

        presetNames.forEach { assertTrue(tile(it).imageDescription(it), it) }
        assertFalse(tile("None").imageDescription("None"))
    }

    @Test
    fun `choosing a preset saves it, marks it and discards the stored custom image`() = runComposeUiTest {
        val stored = storedBackground()
        ThemePreferences.setBackgroundImage(BackgroundImage.Custom(stored.absolutePath))
        show()
        val preset = BackgroundImage.availablePresets.first()

        tile(preset.displayName).performScrollTo().performClick()
        waitForIdle()

        assertEquals(preset, ThemePreferences.backgroundImage.value)
        assertTrue(tile(preset.displayName).isMarkedSelected())
        assertFalse(tile("None").isMarkedSelected())
        assertFalse(stored.exists())
        assertFalse(hasRemoveButton())
    }

    @Test
    fun `choosing none saves it, marks it and discards the stored custom image`() = runComposeUiTest {
        val stored = storedBackground()
        ThemePreferences.setBackgroundImage(BackgroundImage.Custom(stored.absolutePath))
        show()

        tile("None").performScrollTo().performClick()
        waitForIdle()

        assertEquals(BackgroundImage.None, ThemePreferences.backgroundImage.value)
        assertTrue(tile("None").isMarkedSelected())
        assertFalse(stored.exists())
    }

    @Test
    fun `a custom image is previewed, marked and can be removed`() = runComposeUiTest {
        val stored = storedBackground()
        ThemePreferences.setBackgroundImage(BackgroundImage.Custom(stored.absolutePath))
        show()

        val custom = tile(stringResource("settings.background.image.custom"))
        assertTrue(custom.isMarkedSelected())
        assertTrue(custom.imageDescription("Browse"))
        assertFalse(tile("None").isMarkedSelected())
        assertTrue(hasRemoveButton())
        onAllNodesWithText("Browse").assertCountEquals(0)
    }

    @Test
    fun `a custom choice whose image is gone shows the browse placeholder but stays marked`() = runComposeUiTest {
        ThemePreferences.setBackgroundImage(BackgroundImage.Custom(File(backgroundsDir(), "missing.png").absolutePath))
        show()

        assertTrue(tile("Browse").isMarkedSelected())
        assertTrue(hasRemoveButton())
        onAllNodesWithText(stringResource("settings.background.image.custom")).assertCountEquals(0)
    }

    @Test
    fun `removing the custom image selects none and deletes the stored file`() = runComposeUiTest {
        val stored = storedBackground()
        ThemePreferences.setBackgroundImage(BackgroundImage.Custom(stored.absolutePath))
        show()

        onNodeWithContentDescription("Remove custom background").performScrollTo().performClick()
        waitForIdle()

        assertEquals(BackgroundImage.None, ThemePreferences.backgroundImage.value)
        assertFalse(stored.exists())
        assertTrue(tile("None").isMarkedSelected())
        assertFalse(hasRemoveButton())
        assertTrue(tile("Browse").isMarkedSelected().not())
    }
}
