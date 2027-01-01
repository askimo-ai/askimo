/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.chat

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatInputSizingTest {
    private val lineHeight = 20.dp

    @Test
    fun `default height is never below the minimum`() {
        assertEquals(104.dp, ChatInputSizing(lineHeight).defaultHeight)
        assertEquals(36.dp + 40.dp + 44.dp, ChatInputSizing(40.dp).defaultHeight)
    }

    @Test
    fun `height follows the text between the default and the maximum`() {
        val sizing = ChatInputSizing(lineHeight)
        sizing.fitText(textHeight = 100.dp, maxHeight = 400.dp)
        assertEquals(100.dp + 36.dp + 44.dp, sizing.height)

        sizing.fitText(textHeight = 1_000.dp, maxHeight = 400.dp)
        assertEquals(400.dp, sizing.height)

        sizing.fitText(textHeight = 0.dp, maxHeight = 400.dp)
        assertEquals(sizing.defaultHeight, sizing.height)
    }

    @Test
    fun `a manual resize stops the height from following the text until reset`() {
        val sizing = ChatInputSizing(lineHeight)
        sizing.resizeBy(dragAmount = (-50).dp, maxHeight = 400.dp)
        assertEquals(154.dp, sizing.height)
        assertTrue(sizing.isManuallyResized)

        sizing.fitText(textHeight = 200.dp, maxHeight = 400.dp)
        assertEquals(154.dp, sizing.height)

        sizing.reset()
        assertEquals(sizing.defaultHeight, sizing.height)
        assertFalse(sizing.isManuallyResized)
    }

    @Test
    fun `resizing is clamped and the maximum is half the available height`() {
        val sizing = ChatInputSizing(lineHeight)
        assertEquals(300.dp, sizing.maxHeight(600.dp))
        assertEquals(sizing.defaultHeight, sizing.maxHeight(100.dp))

        sizing.resizeBy(dragAmount = (-1_000).dp, maxHeight = 300.dp)
        assertEquals(300.dp, sizing.height)
        sizing.resizeBy(dragAmount = 1_000.dp, maxHeight = 300.dp)
        assertEquals(sizing.defaultHeight, sizing.height)
    }

    @Test
    fun `visible lines grow with the height`() {
        val sizing = ChatInputSizing(lineHeight)
        assertEquals(1, sizing.maxVisibleLines)
        sizing.resizeBy(dragAmount = (-100).dp, maxHeight = 400.dp)
        // (204 - 44 - 1 - 32) / 20
        assertEquals(6, sizing.maxVisibleLines)
    }
}
