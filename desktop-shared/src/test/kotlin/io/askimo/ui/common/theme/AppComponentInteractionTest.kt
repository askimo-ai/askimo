/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.theme

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class AppComponentInteractionTest {

    @Test
    fun `invalid limits revert and a valid edit saves once on blur`() = runComposeUiTest {
        val saves = mutableListOf<Int>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column {
                    Text("Other", Modifier.focusable())
                    AppComponents.settingsIntField("Limit", "", 3, { saves += it }, minValue = 1, maxValue = 5)
                }
            }
        }
        val field = onNode(hasSetTextAction())
        val other = onNodeWithText("Other")
        field.requestFocus()
        for (input in listOf("0", "6", "invalid")) {
            field.performTextReplacement(input)
            other.requestFocus()
            field.assertTextEquals("3")
            field.requestFocus()
        }
        field.performTextReplacement("5")
        waitForIdle()
        assertEquals(emptyList<Int>(), saves)

        other.requestFocus()
        field.requestFocus()
        other.requestFocus()
        waitForIdle()
        assertEquals(listOf(5), saves)
    }

    @Test
    fun `dropdown shows the selected label but saves the underlying value and closes`() = runComposeUiTest {
        val saves = mutableListOf<Int>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                AppComponents.settingsDropdownField(
                    label = "Limit",
                    hint = "",
                    value = 1,
                    options = listOf(1, 2),
                    onValueChange = { saves += it },
                    displayName = { "Option $it" },
                )
            }
        }

        onNodeWithText("Option 1").performClick()
        onNodeWithText("Option 2").performClick()
        onNodeWithText("Option 1").assertDoesNotExist()
        onNodeWithText("Option 2").assertExists()
        assertEquals(listOf(2), saves)
    }

    @Test
    fun `disabled chip keeps selection and a passive card has no click action`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column {
                    AppComponents.filterChip("Pinned", selected = true, onClick = {}, enabled = false)
                    AppComponents.clickableCard(onClick = null, modifier = Modifier.testTag("card")) { Text("Preview") }
                }
            }
        }

        onNodeWithText("Pinned").assertIsSelected().assertIsNotEnabled()
        onNodeWithTag("card").assertHasNoClickAction()
    }
}
