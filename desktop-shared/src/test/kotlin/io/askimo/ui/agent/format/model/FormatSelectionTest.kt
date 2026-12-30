/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

import androidx.compose.ui.text.TextRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FormatSelectionTest {
    private val before = "f {\ng(x)\n}"
    private val after = "f {\n    g(x)\n}"

    @Test
    fun `keeps a caret next to the same character`() {
        assertEquals(TextRange(10), mapSelectionThroughWhitespaceChange(before, after, TextRange(6)))
        assertEquals(TextRange(0), mapSelectionThroughWhitespaceChange(before, after, TextRange(0)))
        assertEquals(TextRange(after.length), mapSelectionThroughWhitespaceChange(before, after, TextRange(before.length)))
    }

    @Test
    fun `keeps a caret's column inside the indent, up to its end`() {
        assertEquals(TextRange(4), mapSelectionThroughWhitespaceChange(before, after, TextRange(4)))
        assertEquals(TextRange(4), mapSelectionThroughWhitespaceChange("f {\n  g\n}", "f {\n    g\n}", TextRange(4)))
        assertEquals(TextRange(5), mapSelectionThroughWhitespaceChange("f {\n  g\n}", "f {\n    g\n}", TextRange(5)))
        assertEquals(TextRange(5), mapSelectionThroughWhitespaceChange("f {\n      g\n}", "f {\n g\n}", TextRange(8)))
    }

    @Test
    fun `maps both ends of a selection`() {
        assertEquals(TextRange(4, 12), mapSelectionThroughWhitespaceChange(before, after, TextRange(4, 8)))
    }

    @Test
    fun `keeps a caret after the same character when a line break is added there`() {
        assertEquals(TextRange(6), mapSelectionThroughWhitespaceChange("[1,2]", "[\n  1,\n  2\n]", TextRange(3)))
    }
}
