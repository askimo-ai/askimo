/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import androidx.compose.ui.input.key.Key
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuickSwitcherSelectionTest {
    @Test
    fun `Down moves one row lower and stops on the last row`() {
        assertEquals(1, selectionBelow(selectedIndex = 0, resultCount = 3))
        assertEquals(2, selectionBelow(selectedIndex = 1, resultCount = 3))
        assertEquals(2, selectionBelow(selectedIndex = 2, resultCount = 3))
    }

    @Test
    fun `Up moves one row higher and stops on the first row`() {
        assertEquals(1, selectionAbove(selectedIndex = 2, resultCount = 3))
        assertEquals(0, selectionAbove(selectedIndex = 1, resultCount = 3))
        assertEquals(0, selectionAbove(selectedIndex = 0, resultCount = 3))
    }

    @Test
    fun `a single result keeps the highlight in place both ways`() {
        assertEquals(0, selectionBelow(selectedIndex = 0, resultCount = 1))
        assertEquals(0, selectionAbove(selectedIndex = 0, resultCount = 1))
    }

    @Test
    fun `with no results the highlight is left untouched`() {
        assertEquals(0, selectionBelow(selectedIndex = 0, resultCount = 0))
        assertEquals(0, selectionAbove(selectedIndex = 0, resultCount = 0))
        assertEquals(4, selectionBelow(selectedIndex = 4, resultCount = 0))
        assertEquals(4, selectionAbove(selectedIndex = 4, resultCount = 0))
    }

    private class Keys(var index: Int, val count: Int) {
        var opened = 0

        fun press(key: Key): Boolean = handleQuickSwitcherKey(
            key = key,
            selectedIndex = index,
            resultCount = count,
            onSelectionChange = { index = it },
            onOpenSelected = { opened++ },
        )
    }

    @Test
    fun `arrow keys move the highlight, stop at both ends and are consumed`() {
        val keys = Keys(index = 0, count = 3)

        val visited = buildList {
            listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionUp).forEach {
                assertTrue(keys.press(it))
                add(keys.index)
            }
        }

        assertEquals(listOf(1, 2, 2, 1), visited)
        assertEquals(0, keys.opened)
    }

    @Test
    fun `Enter opens the highlighted row without moving it and is consumed`() {
        val keys = Keys(index = 1, count = 3)

        assertTrue(keys.press(Key.Enter))

        assertEquals(1, keys.opened)
        assertEquals(1, keys.index)
    }

    @Test
    fun `other keys are left alone`() {
        val keys = Keys(index = 1, count = 3)

        listOf(Key.A, Key.Tab, Key.Escape, Key.Spacebar, Key.DirectionLeft).forEach {
            assertFalse(keys.press(it))
        }

        assertEquals(1, keys.index)
        assertEquals(0, keys.opened)
    }
}
