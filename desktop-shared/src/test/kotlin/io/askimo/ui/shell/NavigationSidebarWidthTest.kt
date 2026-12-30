/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NavigationSidebarWidthTest {

    @Test
    fun `sidebar can grow past the old 35 percent cap until the content minimum`() {
        val shellWidth = 1200.dp

        val fraction = navigationSidebarFractionAfterDrag(shellWidth, fraction = 0.35f, delta = 300.dp)
        assertEquals(720f, navigationSidebarWidth(shellWidth, fraction).value, 0.01f)

        val clamped = navigationSidebarFractionAfterDrag(shellWidth, fraction = 0.35f, delta = 2000.dp)
        assertEquals(840f, navigationSidebarWidth(shellWidth, clamped).value, 0.01f)
    }

    @Test
    fun `drag starts from the visible width after the window shrinks`() {
        val fraction = navigationSidebarFractionAfterDrag(800.dp, fraction = 0.9f, delta = (-10).dp)

        assertEquals(430f, navigationSidebarWidth(800.dp, fraction).value, 0.01f)
    }

    @Test
    fun `sidebar keeps its minimum in narrow windows`() {
        assertEquals(200f, navigationSidebarWidth(400.dp, fraction = 0.9f).value, 0.01f)
        assertEquals(200f, navigationSidebarWidth(1200.dp, fraction = 0.01f).value, 0.01f)
    }
}
