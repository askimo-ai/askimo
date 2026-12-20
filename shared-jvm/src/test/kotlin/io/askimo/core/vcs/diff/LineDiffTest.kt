/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.diff

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LineDiffTest {
    @Test
    fun `identical text has no changes and line endings are ignored`() {
        assertEquals(emptyList(), LineDiff.compute("one\r\ntwo\r\n", "one\ntwo\n"))
    }

    @Test
    fun `insertions and deletions use current line positions`() {
        assertEquals(
            listOf(LineChange(LineChangeType.ADDED, 1, 2)),
            LineDiff.compute("one\ntwo", "one\nextra\ntwo"),
        )
        assertEquals(
            listOf(LineChange(LineChangeType.DELETED, 1, 1)),
            LineDiff.compute("one\nremoved\ntwo", "one\ntwo"),
        )
        assertEquals(
            listOf(LineChange(LineChangeType.DELETED, 0, 0)),
            LineDiff.compute("removed\none", "one"),
        )
        assertEquals(
            listOf(LineChange(LineChangeType.DELETED, 1, 1)),
            LineDiff.compute("one\nremoved", "one"),
        )
    }

    @Test
    fun `replacement is modified and mixed hunks are retained`() {
        assertEquals(
            listOf(
                LineChange(LineChangeType.MODIFIED, 1, 2),
                LineChange(LineChangeType.ADDED, 3, 4),
            ),
            LineDiff.compute("one\nold\nthree", "one\nnew\nthree\nextra"),
        )
    }

    @Test
    fun `empty and untracked content are handled`() {
        assertEquals(emptyList(), LineDiff.compute("", ""))
        assertEquals(listOf(LineChange(LineChangeType.ADDED, 0, 2)), LineDiff.allAdded("one\ntwo\n"))
        assertEquals(emptyList(), LineDiff.allAdded(""))
    }

    @Test
    fun `excessive line count is skipped`() {
        assertNull(LineDiff.compute("one\ntwo", "one\ntwo", maxLines = 1))
    }

    @Test
    fun `excessive edit distance is skipped`() {
        val baseline = (0 until 1_100).joinToString("\n") { "old-$it" }
        val current = (0 until 1_100).joinToString("\n") { "new-$it" }

        assertNull(LineDiff.compute(baseline, current))
    }
}
