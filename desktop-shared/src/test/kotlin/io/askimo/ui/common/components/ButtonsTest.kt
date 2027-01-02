/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ButtonsTest {

    @Test
    fun `compact buttons are shorter than regular ones with the same label size`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column {
                    primaryButton(onClick = {}, modifier = Modifier.testTag("regular")) { Text("Regular") }
                    primaryButton(onClick = {}, modifier = Modifier.testTag("compact"), size = ButtonSize.COMPACT) { Text("Compact") }
                    secondaryButton(onClick = {}, modifier = Modifier.testTag("secondary"), size = ButtonSize.COMPACT) { Text("Secondary") }
                    dangerButton(onClick = {}, modifier = Modifier.testTag("danger"), size = ButtonSize.COMPACT) { Text("Danger") }
                    compactTextButton(onClick = {}, modifier = Modifier.testTag("text")) { Text("Text") }
                }
            }
        }

        val regular = onNodeWithTag("regular").getBoundsInRoot()
        val regularHeight = regular.bottom - regular.top
        for (tag in listOf("compact", "secondary", "danger", "text")) {
            val bounds = onNodeWithTag(tag).getBoundsInRoot()
            val height = bounds.bottom - bounds.top
            assertTrue(height < regularHeight, "$tag is $height tall, regular is $regularHeight")
            assertTrue(height >= 28.dp, "$tag is $height tall")
        }
        val regularLabel = onNodeWithText("Regular", useUnmergedTree = true).getBoundsInRoot()
        val compactLabel = onNodeWithText("Compact", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(regularLabel.bottom - regularLabel.top, compactLabel.bottom - compactLabel.top)
    }
}
