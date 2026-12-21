/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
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
        val scale: Float,
        val ambient: TextStyle,
        val styles: Map<String, TextStyle>,
        val popupAmbient: TextStyle?,
        val headings: List<TextStyle>,
    )

    private val scenarios = listOf(
        FontSettings(fontSize = FontSize.SMALL),
        FontSettings(fontSize = FontSize.MEDIUM),
        FontSettings(fontSize = FontSize.EXTRA_LARGE),
        FontSettings(customFontScale = 1.7f),
    )

    private fun snapshot(settings: FontSettings): Snapshot {
        var result: Snapshot? = null
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), settings) {
                    var popupAmbient: TextStyle? = null
                    appPopupTheme { popupAmbient = LocalTextStyle.current }
                    result = Snapshot(
                        scale = LocalFontScale.current,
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
            assertEquals(scale, s.scale, "LocalFontScale at scale $scale")
            assertEquals(14f * scale, s.styles.getValue("body").fontSize.sp(), 0.01f, "body at scale $scale")
            assertEquals(11f * scale, s.styles.getValue("hint").fontSize.sp(), 0.01f, "hint at scale $scale")
            assertEquals(12f * scale, s.styles.getValue("caption").fontSize.sp(), 0.01f, "caption at scale $scale")
        }
    }

    @Test
    fun `ambient and input style equal body`() {
        for (settings in scenarios) {
            val s = snapshot(settings)
            val body = s.styles.getValue("body")
            assertEquals(body.fontSize, s.ambient.fontSize, "ambient size at ${settings.effectiveScale}")
            assertEquals(body.fontSize, s.popupAmbient?.fontSize, "popup ambient size at ${settings.effectiveScale}")
            assertEquals(body.fontSize, s.styles.getValue("input").fontSize, "input size at ${settings.effectiveScale}")
            assertEquals(body.fontFamily, s.styles.getValue("input").fontFamily)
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
        content: @Composable () -> Unit,
    ): TextUnit {
        var size: TextUnit = TextUnit.Unspecified
        runComposeUiTest {
            setContent { askimoTheme(lightColorScheme(), FontSettings()) { content() } }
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
}
