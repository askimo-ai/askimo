/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class AppSecretTextFieldTest {

    @Test
    fun `typing reaches the caller and the field stays masked`() = runComposeUiTest {
        var value by mutableStateOf("")
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                AppComponents.appSecretTextField(value = value, onValueChange = { value = it }, modifier = Modifier.testTag("secret"))
            }
        }

        onNodeWithTag("secret").performTextInput("s3cret")
        waitForIdle()

        assertEquals("s3cret", value)
        assertEquals("••••••", onNodeWithTag("secret").shownText())
    }

    @Test
    fun `a value the caller sets later replaces the text`() = runComposeUiTest {
        var value by mutableStateOf("")
        val reported = mutableListOf<String>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                AppComponents.appSecretTextField(value = value, onValueChange = { reported += it }, modifier = Modifier.testTag("secret"))
            }
        }

        value = "loaded"
        waitForIdle()

        assertEquals("loaded", onNodeWithTag("secret").editableText())
        assertEquals(emptyList<String>(), reported, "a caller-side change must not echo back as an edit")
    }

    private fun SemanticsNodeInteraction.editableText(): String = fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    private fun SemanticsNodeInteraction.shownText(): String {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.joinToString("") { it.layoutInput.text.text }
    }
}
