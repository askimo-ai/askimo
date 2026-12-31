/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class GhostSuggestionTest {

    @Test
    fun `the suggestion is drawn after the text in its color but is not part of the text`() = runComposeUiTest {
        val state = TextFieldState("hel")
        setContent {
            BasicTextField(
                state = state,
                modifier = Modifier.width(300.dp).testTag("input"),
                outputTransformation = ghostSuggestion("lo world", Color.Red),
            )
        }

        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithTag("input").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val shown = layout.layoutInput.text
        assertEquals("hello world", shown.text)
        assertEquals(SpanStyle(color = Color.Red), shown.spanStyles.single { it.start == 3 && it.end == 11 }.item)

        // A click on the suggestion puts the cursor at the end of the real text.
        onNodeWithTag("input").performMouseInput { click(layout.getBoundingBox(7).center) }
        waitForIdle()
        assertEquals("hel", state.text.toString())
        assertEquals(TextRange(3), state.selection)
    }
}
