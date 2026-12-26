/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import com.jediterm.terminal.model.StyleState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.awt.Color

class TerminalSettingsProviderTest {
    @Test
    fun `cursor default colors follow the theme instead of black on white`() {
        val background = Color(0x1E, 0x1E, 0x1E)
        val foreground = Color(0xE6, 0xE6, 0xE6)
        // Mirrors JediTermWidget.createDefaultStyle(); the cursor resolves unset colors from this state.
        val styleState = StyleState().apply {
            @Suppress("DEPRECATION")
            setDefaultStyle(terminalSettingsProvider(background, foreground).defaultStyle)
        }

        assertEquals(com.jediterm.core.Color(0xE6, 0xE6, 0xE6), styleState.defaultForeground.toColor())
        assertEquals(com.jediterm.core.Color(0x1E, 0x1E, 0x1E), styleState.defaultBackground.toColor())
    }
}
