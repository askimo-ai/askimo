/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TerminalResizeStateTest {
    private val density = Density(2f)

    @Test
    fun `shows the saved height when no drag is running`() {
        val resize = TerminalResizeState()

        assertEquals(300.dp, resize.displayHeight(300.dp, density))
        resize.drag(-40f)
        assertEquals(300.dp, resize.displayHeight(300.dp, density), "movement before start is not shown")
    }

    @Test
    fun `an upward drag makes the panel taller by the dragged dp`() {
        val resize = TerminalResizeState()

        resize.start()
        resize.drag(-100f)
        resize.drag(-20f)

        assertEquals(360.dp, resize.displayHeight(300.dp, density))
    }

    @Test
    fun `a downward drag makes the panel shorter`() {
        val resize = TerminalResizeState()

        resize.start()
        resize.drag(100f)

        assertEquals(250.dp, resize.displayHeight(300.dp, density))
    }

    @Test
    fun `the shown height stays within the panel limits`() {
        val resize = TerminalResizeState()

        resize.start()
        resize.drag(-10_000f)
        assertEquals(MAX_TERMINAL_PANEL_HEIGHT_DP.dp, resize.displayHeight(300.dp, density))

        resize.drag(20_000f)
        assertEquals(MIN_TERMINAL_PANEL_HEIGHT_DP.dp, resize.displayHeight(300.dp, density))
    }

    @Test
    fun `end returns the dragged height and stops the drag`() {
        val resize = TerminalResizeState()
        resize.start()
        resize.drag(-100f)

        assertEquals(350.dp, resize.end(300.dp, density))
        assertEquals(300.dp, resize.displayHeight(300.dp, density))
    }

    @Test
    fun `end returns the unclamped height so saving can apply its own limits`() {
        val resize = TerminalResizeState()
        resize.start()
        resize.drag(-10_000f)

        assertEquals(5300.dp, resize.end(300.dp, density))
    }

    @Test
    fun `end without movement returns nothing to save`() {
        val resize = TerminalResizeState()
        resize.start()

        assertNull(resize.end(300.dp, density))
    }

    @Test
    fun `end discards the drag so the next one starts from zero`() {
        val resize = TerminalResizeState()
        resize.start()
        resize.drag(-100f)
        resize.end(300.dp, density)

        resize.start()

        assertNull(resize.end(300.dp, density))
    }

    @Test
    fun `cancel drops the drag without a height to save`() {
        val resize = TerminalResizeState()
        resize.start()
        resize.drag(-100f)

        resize.cancel()

        assertEquals(300.dp, resize.displayHeight(300.dp, density))
        assertNull(resize.end(300.dp, density))
    }

    @Test
    fun `start resets movement left over from an earlier drag`() {
        val resize = TerminalResizeState()
        resize.start()
        resize.drag(-100f)

        resize.start()

        assertEquals(300.dp, resize.displayHeight(300.dp, density))
    }
}
