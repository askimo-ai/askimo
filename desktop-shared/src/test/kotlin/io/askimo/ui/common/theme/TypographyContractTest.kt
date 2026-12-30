/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the typography contract documented on [AppTextStyles]: every role resolves to a fixed
 * size at the user's font scale, only the code roles use the code font, and the ambient
 * style (what an unstyled `Text` or text field renders with) is [AppTextStyles.body].
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class TypographyContractTest {

    private class Snapshot(
        val layoutScale: Float,
        val ambient: TextStyle,
        val styles: Map<String, TextStyle>,
        val popupAmbient: TextStyle?,
        val headings: List<TextStyle>,
        val transcript: Transcript,
    )

    private class Transcript(
        val ambient: TextStyle,
        val body: TextStyle,
        val heading: TextStyle,
        val code: TextStyle,
        val input: TextStyle,
        val nestedBody: TextStyle,
        val popupBody: TextStyle,
    )

    private val scenarios = listOf(
        FontSettings(fontSize = FontSize.SMALL),
        FontSettings(fontSize = FontSize.MEDIUM),
        FontSettings(fontSize = FontSize.EXTRA_LARGE),
        FontSettings(customFontScale = 1.7f, lineSpacing = LineSpacing.RELAXED),
    )

    private fun snapshot(settings: FontSettings): Snapshot {
        var result: Snapshot? = null
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), settings) {
                    var popupAmbient: TextStyle? = null
                    appPopupTheme { popupAmbient = LocalTextStyle.current }
                    var transcript: Transcript? = null
                    transcriptTheme {
                        var nestedBody: TextStyle? = null
                        var popupBody: TextStyle? = null
                        transcriptTheme { nestedBody = AppTextStyles.body }
                        appPopupTheme { popupBody = AppTextStyles.body }
                        transcript = Transcript(
                            ambient = LocalTextStyle.current,
                            body = AppTextStyles.body,
                            heading = AppTextStyles.heading(1),
                            code = AppTextStyles.code,
                            input = AppTextStyles.input,
                            nestedBody = checkNotNull(nestedBody),
                            popupBody = checkNotNull(popupBody),
                        )
                    }
                    result = Snapshot(
                        layoutScale = LocalFontScale.current,
                        ambient = LocalTextStyle.current,
                        styles = mapOf(
                            "hint" to AppTextStyles.hint,
                            "caption" to AppTextStyles.caption,
                            "body" to AppTextStyles.body,
                            "input" to AppTextStyles.input,
                            "sectionTitle" to AppTextStyles.sectionTitle,
                            "pageTitle" to AppTextStyles.pageTitle,
                            "code" to AppTextStyles.code,
                            "codeSecondary" to AppTextStyles.codeSecondary,
                            "editor" to AppTextStyles.editor,
                        ),
                        popupAmbient = popupAmbient,
                        headings = (1..6).map { AppTextStyles.heading(it) },
                        transcript = checkNotNull(transcript),
                    )
                }
            }
        }
        return checkNotNull(result)
    }

    private fun TextUnit.sp() = value

    @Test
    fun `sizes follow the user's scale`() {
        for (settings in scenarios) {
            val s = snapshot(settings)
            val scale = settings.effectiveScale
            val body = s.styles.getValue("body")
            assertEquals(14f * scale, body.fontSize.sp(), 0.01f, "body at scale $scale")
            assertEquals(20f * scale * settings.lineSpacing.multiplier, body.lineHeight.sp(), 0.01f, "line height at scale $scale")
            assertEquals(body.fontSize.sp() / 12f, s.layoutScale, 0.01f, "layout relative to Medium at scale $scale")
            assertEquals(11f * scale, s.styles.getValue("hint").fontSize.sp(), 0.01f, "hint at scale $scale")
            assertEquals(12f * scale, s.styles.getValue("caption").fontSize.sp(), 0.01f, "caption at scale $scale")
        }
    }

    @Test
    fun `ambient style equals body`() {
        for (settings in scenarios) {
            val s = snapshot(settings)
            val body = s.styles.getValue("body")
            assertEquals(body.fontSize, s.ambient.fontSize, "ambient size at ${settings.effectiveScale}")
            assertEquals(body.fontSize, s.popupAmbient?.fontSize, "popup ambient size at ${settings.effectiveScale}")
        }
    }

    @Test
    fun `transcript text follows the transcript scale and input matches it`() {
        for (settings in scenarios) {
            val s = snapshot(settings)
            val t = s.transcript
            val at = "at ${settings.effectiveScale}"
            val body = s.styles.getValue("body")
            assertEquals(body.fontSize.sp() * TRANSCRIPT_TEXT_SCALE, t.body.fontSize.sp(), 0.01f, "transcript body $at")
            assertEquals(
                body.lineHeight.sp() * TRANSCRIPT_TEXT_SCALE,
                t.body.lineHeight.sp(),
                0.01f,
                "transcript line height $at",
            )
            assertEquals(t.body.fontSize, t.ambient.fontSize, "transcript ambient $at")
            assertEquals(
                s.headings.first().fontSize.sp() * TRANSCRIPT_TEXT_SCALE,
                t.heading.fontSize.sp(),
                0.01f,
                "transcript heading $at",
            )
            assertEquals(
                s.styles.getValue("code").fontSize.sp() * TRANSCRIPT_TEXT_SCALE,
                t.code.fontSize.sp(),
                0.01f,
                "transcript code $at",
            )
            assertEquals(t.body.fontSize, t.input.fontSize, "input inside transcript $at")
            assertEquals(t.body.fontSize, s.styles.getValue("input").fontSize, "input outside transcript $at")
            assertEquals(body.fontFamily, s.styles.getValue("input").fontFamily)
            assertEquals(t.body.fontSize, t.nestedBody.fontSize, "nested transcript must not compound $at")
            assertEquals(body.fontSize, t.popupBody.fontSize, "popup from transcript returns to app size $at")
        }
    }

    @Test
    fun `editor matches body size`() {
        val s = snapshot(FontSettings())
        assertEquals(s.styles.getValue("body").fontSize, s.styles.getValue("editor").fontSize)
    }

    @Test
    fun `only code roles follow the code font setting`() {
        // Opposite of the defaults, using generic families so the expected values are singletons.
        val settings = FontSettings(uiFontFamily = "ui-monospace", codeFontFamily = FontSettings.SYSTEM_DEFAULT)

        val codeRoles = setOf("code", "codeSecondary", "editor")
        snapshot(settings).styles.forEach { (name, style) ->
            val expected = if (name in codeRoles) FontFamily.Default else FontFamily.Monospace
            assertEquals(expected, style.fontFamily, "$name font family")
        }
    }

    @Test
    fun `sizes never grow against hierarchy`() {
        for (settings in scenarios) {
            val s = snapshot(settings)
            val sizes = listOf("hint", "caption", "body", "sectionTitle", "pageTitle")
                .map { s.styles.getValue(it).fontSize.sp() }
            assertEquals(sizes.sorted(), sizes, "role ordering at ${settings.effectiveScale}")

            val headings = s.headings.map { it.fontSize.sp() }
            assertTrue(
                headings.zipWithNext().all { (a, b) -> a >= b },
                "heading sizes must not increase with depth: $headings",
            )
        }
    }

    private fun renderedFontSize(
        tag: String,
        settings: FontSettings = FontSettings(),
        content: @Composable () -> Unit,
    ): TextUnit {
        var size: TextUnit = TextUnit.Unspecified
        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), settings) { content() } }
            val results = mutableListOf<TextLayoutResult>()
            onNodeWithText(tag, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            size = results.first().layoutInput.style.fontSize
        }
        return size
    }

    private fun bodySize(): TextUnit {
        var size: TextUnit = TextUnit.Unspecified
        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { size = AppTextStyles.body.fontSize } }
        }
        return size
    }

    @Test
    fun `unstyled text renders at body size`() {
        assertEquals(bodySize(), renderedFontSize("plain") { Text("plain") })
    }

    @Test
    fun `plain text and Material text buttons share the body size`() {
        val sizes = listOf(
            FontSettings() to 12.sp,
            FontSettings(fontSize = FontSize.LARGE) to 14.sp,
            FontSettings(customFontScale = 1.5f) to 21.sp,
        )
        for ((settings, expected) in sizes) {
            assertEquals(expected, renderedFontSize("plain", settings) { Text("plain") })
            assertEquals(
                expected,
                renderedFontSize("Retry", settings) { TextButton(onClick = {}) { Text("Retry") } },
            )
        }
    }

    @Test
    fun `text field value renders at body size`() {
        assertEquals(
            bodySize(),
            renderedFontSize("typed") { OutlinedTextField(value = "typed", onValueChange = {}) },
        )
    }

    @Test
    fun `text field placeholder and label render at body size`() {
        val body = bodySize()
        assertEquals(
            body,
            renderedFontSize("ph") {
                OutlinedTextField(value = "", onValueChange = {}, placeholder = { Text("ph") })
            },
            "placeholder",
        )
        assertEquals(
            body,
            renderedFontSize("lbl") {
                OutlinedTextField(value = "", onValueChange = {}, label = { Text("lbl") })
            },
            "unfocused label",
        )
    }

    @Test
    fun `popup text renders at body size`() {
        assertEquals(
            bodySize(),
            renderedFontSize("plain") { appPopupTheme { Text("plain") } },
        )
    }

    @Test
    fun `unstyled transcript text renders at transcript size`() {
        assertEquals(
            bodySize() * TRANSCRIPT_TEXT_SCALE,
            renderedFontSize("message") { transcriptTheme { Text("message") } },
        )
    }
}
