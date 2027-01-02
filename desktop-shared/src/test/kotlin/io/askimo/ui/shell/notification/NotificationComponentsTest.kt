/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.notification

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.ui.common.terminal.TerminalFreeze
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.common.window.AskimoWindowId
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class NotificationComponentsTest {
    @Test
    fun `notification popup freezes the terminal while open`() {
        runComposeUiTest {
            setContent {
                askimoTheme(lightColorScheme(), FontSettings()) {
                    notificationIcon(onShowUpdateDetails = {})
                }
            }

            assertFalse(TerminalFreeze.isActive(AskimoWindowId.Main))
            onNodeWithContentDescription("Events").performClick()
            waitForIdle()
            assertTrue(TerminalFreeze.isActive(AskimoWindowId.Main))
        }

        assertFalse(TerminalFreeze.isActive(AskimoWindowId.Main))
    }
}
