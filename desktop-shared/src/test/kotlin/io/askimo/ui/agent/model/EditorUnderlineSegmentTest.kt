/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class EditorUnderlineSegmentTest {

    @Test
    fun `underline covers each visual line of a wrapped symbol`() {
        runComposeUiTest {
            lateinit var measurer: TextMeasurer
            setContent { measurer = rememberTextMeasurer() }
            waitForIdle()

            val single = measurer.measure("val fooBar = 1")
            val segment = editorUnderlineSegments(single, 4, 10, gap = 2f).single()
            assertEquals(single.getBoundingBox(4).left, segment.left)
            assertEquals(single.getBoundingBox(9).right, segment.right)
            assertTrue(segment.y > single.getLineBaseline(0) && segment.y < single.getLineBottom(0))
            assertTrue(editorUnderlineSegments(single, 4, 4, gap = 2f).isEmpty())

            val word = "a".repeat(40)
            val wrapped = measurer.measure(word, constraints = Constraints(maxWidth = single.getBoundingBox(4).width.toInt() * 15))
            val segments = editorUnderlineSegments(wrapped, 0, word.length, gap = 2f)
            assertTrue(wrapped.lineCount > 1)
            assertEquals(wrapped.lineCount, segments.size)
            segments.forEachIndexed { line, lineSegment ->
                assertTrue(lineSegment.y > wrapped.getLineTop(line) && lineSegment.y < wrapped.getLineBottom(line))
            }
        }
    }
}
