/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class CodeBlockActionsOffsetTest {
    private val density = Density(density = 2f)

    @Test
    fun `actions sit at the default offset until the viewport position is known`() {
        assertEquals(4.dp, codeBlockActionsTopOffset(null, 120f, density))
        assertEquals(4.dp, codeBlockActionsTopOffset(100f, null, density))
    }

    @Test
    fun `actions sit at the default offset while the block top is visible`() {
        assertEquals(4.dp, codeBlockActionsTopOffset(100f, 300f, density))
        assertEquals(4.dp, codeBlockActionsTopOffset(100f, 100f, density))
    }

    @Test
    fun `actions follow the viewport top when the block is scrolled above it`() {
        // (100 - 40 + 10) px at 2x density
        assertEquals(35.dp, codeBlockActionsTopOffset(100f, 40f, density))
    }
}
