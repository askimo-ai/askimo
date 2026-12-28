/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class TerminalTabRenamePopupTest {

    @Test
    fun `rename popup opens above its tab with the name selected and saves on Enter`() {
        var renamed: String? = null
        var dismissed = false

        runComposeUiTest {
            setRenamePopup(onRename = { renamed = it }, onDismiss = { dismissed = true })

            val field = onNode(hasSetTextAction())
            field.assertIsFocused()
            field.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(0, "Terminal 1".length)))
            val fieldBottom = field.fetchSemanticsNode().boundsInWindow.bottom
            val tabTop = onNodeWithTag("tab").fetchSemanticsNode().boundsInWindow.top
            assertTrue(fieldBottom <= tabTop, "popup bottom $fieldBottom overlaps tab top $tabTop")

            field.performTextReplacement("  Build server  ")
            field.performKeyInput { pressKey(Key.Enter) }

            assertEquals("Build server", renamed)
            assertFalse(dismissed)
        }
    }

    @Test
    fun `rename popup ignores blank names and cancels on Escape`() {
        var renamed: String? = null
        var dismissed = false

        runComposeUiTest {
            setRenamePopup(onRename = { renamed = it }, onDismiss = { dismissed = true })

            val field = onNode(hasSetTextAction())
            field.performTextReplacement("   ")
            field.performKeyInput { pressKey(Key.Enter) }
            assertNull(renamed)
            assertFalse(dismissed)

            field.performKeyInput { pressKey(Key.Escape) }
            assertTrue(dismissed)
            assertNull(renamed)
        }
    }

    private fun ComposeUiTest.setRenamePopup(onRename: (String) -> Unit, onDismiss: () -> Unit) {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                Column {
                    Spacer(Modifier.height(200.dp))
                    Box(Modifier.size(120.dp, 32.dp).testTag("tab")) {
                        terminalTabRenamePopup(currentTitle = "Terminal 1", onRename = onRename, onDismiss = onDismiss)
                    }
                }
            }
        }
    }
}
