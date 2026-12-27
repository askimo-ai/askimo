/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TextLinesTest {

    @Test
    fun `line starts include empty and trailing lines`() {
        assertArrayEquals(intArrayOf(0), lineStartOffsets(""))
        assertArrayEquals(intArrayOf(0, 4), lineStartOffsets("one\n"))
        assertArrayEquals(intArrayOf(0, 4, 8), lineStartOffsets("one\ntwo\n"))
    }

    @Test
    fun `logical line lookup handles offsets between line starts`() {
        val starts = lineStartOffsets("one\ntwo\nthree")

        assertEquals(0, logicalLineAt(starts, 0))
        assertEquals(0, logicalLineAt(starts, 3))
        assertEquals(1, logicalLineAt(starts, 4))
        assertEquals(1, logicalLineAt(starts, 7))
        assertEquals(2, logicalLineAt(starts, 8))
    }
}
