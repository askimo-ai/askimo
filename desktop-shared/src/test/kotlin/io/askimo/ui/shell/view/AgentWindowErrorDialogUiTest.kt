/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import io.askimo.ui.shell.ErrorDialogState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Pins what an Agent window does with its error state: show it, and clear it before running its action. */
@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
class AgentWindowErrorDialogUiTest {
    private val ok get() = LocalizationManager.getString("action.ok")

    private fun visible(actionLabel: String? = null, action: (() -> Unit)? = null) = ErrorDialogState(
        isVisible = true,
        title = "Provider failed",
        message = "The provider rejected the request",
        actionLabel = actionLabel,
        action = action,
    )

    @Test
    fun `a hidden error state shows nothing`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                agentWindowErrorDialog(ErrorDialogState(title = "Provider failed"), onClear = {})
            }
        }

        onNodeWithText("Provider failed").assertDoesNotExist()
    }

    @Test
    fun `a visible error state shows its title and message, and OK clears it`() = runComposeUiTest {
        var cleared = 0
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                agentWindowErrorDialog(visible(), onClear = { cleared++ })
            }
        }

        onNodeWithText("Provider failed").assertExists()
        onNodeWithText("The provider rejected the request").assertExists()

        onNodeWithText(ok).performClick()

        assertEquals(1, cleared)
    }

    @Test
    fun `an error without an action has no action button`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                agentWindowErrorDialog(visible(actionLabel = "Configure Provider"), onClear = {})
            }
        }

        onNodeWithText("Configure Provider").assertDoesNotExist()
    }

    @Test
    fun `the action clears the error first, then runs`() = runComposeUiTest {
        val order = mutableListOf<String>()
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                agentWindowErrorDialog(
                    visible(actionLabel = "Configure Provider", action = { order += "action" }),
                    onClear = { order += "clear" },
                )
            }
        }

        onNodeWithText("Configure Provider").performClick()

        assertEquals(listOf("clear", "action"), order)
    }
}
