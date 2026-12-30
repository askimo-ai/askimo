/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.DefaultThemeSeed
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.ThemeMode
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.theme.parseAccentColor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AccentColorSectionTest {

    private fun preset(label: String) = accentPresets.first { it.label == label }

    // ── isAccentInputInvalid ─────────────────────────────────────────────────

    @Test
    fun `an input is invalid only when something was typed that does not parse`() {
        assertFalse(isAccentInputInvalid("", null), "nothing typed yet")
        assertFalse(isAccentInputInvalid("   ", null), "only whitespace")
        assertTrue(isAccentInputInvalid("zzz", null), "typed text that is not a hex color")
        assertFalse(isAccentInputInvalid("#E11D48", parseAccentColor("#E11D48")), "typed a valid color")
    }

    // ── isAccentPresetSelected ───────────────────────────────────────────────

    @Test
    fun `a preset is selected when its hex is what the user typed or saved`() {
        assertTrue(isAccentPresetSelected(preset("Rose"), "#E11D48", savedAccentHex = "#E11D48", accentInput = "#E11D48"))
        assertFalse(isAccentPresetSelected(preset("Amber"), "#E11D48", savedAccentHex = "#E11D48", accentInput = "#E11D48"))
    }

    @Test
    fun `presets that share a hex are selected together`() {
        assertTrue(isAccentPresetSelected(preset("Blue"), "#0284C7", savedAccentHex = null, accentInput = "#0284C7"))
        assertTrue(isAccentPresetSelected(preset("Ocean"), "#0284C7", savedAccentHex = null, accentInput = "#0284C7"))
    }

    @Test
    fun `with no accent at all the preset equal to the default seed is selected`() {
        assertTrue(isAccentPresetSelected(preset("White"), normalizedInput = null, savedAccentHex = null, accentInput = ""))
        assertTrue(isAccentPresetSelected(preset("White"), normalizedInput = null, savedAccentHex = null, accentInput = "  "))
        assertFalse(isAccentPresetSelected(preset("Rose"), normalizedInput = null, savedAccentHex = null, accentInput = ""))
    }

    @Test
    fun `the default seed fallback does not apply once an accent is saved or text is typed`() {
        assertFalse(
            isAccentPresetSelected(preset("White"), normalizedInput = null, savedAccentHex = "#E11D48", accentInput = ""),
            "an accent is saved",
        )
        assertFalse(
            isAccentPresetSelected(preset("White"), normalizedInput = null, savedAccentHex = null, accentInput = "zz"),
            "the field holds an invalid entry",
        )
    }

    @Test
    fun `exactly one preset stands for the default seed`() {
        assertEquals(1, accentPresets.count { it.color == DefaultThemeSeed })
    }

    // ── isDarkAccentPreview ──────────────────────────────────────────────────

    @Test
    fun `dark and light modes decide the preview without asking the system`() {
        var asked = 0
        val system = {
            asked++
            true
        }

        assertTrue(isDarkAccentPreview(ThemeMode.DARK, system))
        assertFalse(isDarkAccentPreview(ThemeMode.LIGHT, system))
        assertEquals(0, asked)
    }

    @Test
    fun `system mode follows the system once per evaluation`() {
        var asked = 0

        assertTrue(
            isDarkAccentPreview(ThemeMode.SYSTEM) {
                asked++
                true
            },
        )
        assertFalse(
            isDarkAccentPreview(ThemeMode.SYSTEM) {
                asked++
                false
            },
        )
        assertEquals(2, asked)
    }

    // ── accentInputRow ───────────────────────────────────────────────────────

    private class PickerCall(val initial: Color?, val title: String)

    private class Recorder(private val pickerResult: Color?) {
        val pickerCalls = mutableListOf<PickerCall>()
        val picked = mutableListOf<String>()
        var resets = 0

        suspend fun pick(initial: Color?, title: String): Color? {
            pickerCalls += PickerCall(initial, title)
            return pickerResult
        }
    }

    private fun ComposeUiTest.showRow(
        recorder: Recorder,
        accentInput: String = "",
        canReset: Boolean = false,
    ) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                accentInputRow(
                    accentInput = accentInput,
                    parsedAccent = parseAccentColor(accentInput),
                    canReset = canReset,
                    onInputChange = {},
                    onAccentPicked = { recorder.picked += it },
                    onReset = { recorder.resets++ },
                    pickColor = recorder::pick,
                )
            }
        }
        waitForIdle()
    }

    private val pickLabel get() = stringResource("settings.appearance.accent.pick")
    private val resetLabel get() = stringResource("settings.appearance.accent.reset")

    @Test
    fun `picking a color reports its uppercase hex`() = runComposeUiTest {
        val recorder = Recorder(pickerResult = Color(0xFFE11D48))
        showRow(recorder)

        onNodeWithText(pickLabel).performClick()
        waitForIdle()

        assertEquals(listOf("#E11D48"), recorder.picked)
    }

    @Test
    fun `the picker starts from the current accent and carries the localized title`() = runComposeUiTest {
        val recorder = Recorder(pickerResult = null)
        showRow(recorder, accentInput = "#10B981")

        onNodeWithText(pickLabel).performClick()
        waitForIdle()

        val call = recorder.pickerCalls.single()
        assertEquals(parseAccentColor("#10B981"), call.initial)
        assertEquals(stringResource("settings.appearance.accent.pick.title"), call.title)
    }

    @Test
    fun `the picker gets no starting color when the field holds no valid hex`() = runComposeUiTest {
        val recorder = Recorder(pickerResult = null)
        showRow(recorder, accentInput = "nope")

        onNodeWithText(pickLabel).performClick()
        waitForIdle()

        assertNull(recorder.pickerCalls.single().initial)
    }

    @Test
    fun `cancelling the picker changes nothing`() = runComposeUiTest {
        val recorder = Recorder(pickerResult = null)
        showRow(recorder, accentInput = "#10B981", canReset = true)

        onNodeWithText(pickLabel).performClick()
        waitForIdle()

        assertTrue(recorder.picked.isEmpty())
        assertEquals(0, recorder.resets)
    }

    @Test
    fun `the reset button appears only when an accent can be reset`() = runComposeUiTest {
        showRow(Recorder(pickerResult = null), canReset = false)

        assertTrue(onAllNodesWithText(resetLabel).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `clicking reset reports it once`() = runComposeUiTest {
        val recorder = Recorder(pickerResult = null)
        showRow(recorder, accentInput = "#10B981", canReset = true)

        onNodeWithText(resetLabel).performClick()
        waitForIdle()

        assertEquals(1, recorder.resets)
        assertTrue(recorder.picked.isEmpty())
    }

    @Test
    fun `an invalid entry shows the error message and a valid one does not`() = runComposeUiTest {
        showRow(Recorder(pickerResult = null), accentInput = "nope")
        assertEquals(1, onAllNodesWithText(stringResource("settings.appearance.accent.invalid")).fetchSemanticsNodes().size)
    }

    @Test
    fun `a valid entry shows no error message`() = runComposeUiTest {
        showRow(Recorder(pickerResult = null), accentInput = "#10B981")
        assertTrue(onAllNodesWithText(stringResource("settings.appearance.accent.invalid")).fetchSemanticsNodes().isEmpty())
    }
}
