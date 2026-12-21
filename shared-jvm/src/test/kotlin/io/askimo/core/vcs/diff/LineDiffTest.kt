/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.diff

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun `unified patch contains headers and changes`() {
        val result = LineDiff.computeUnified(
            baseline = "one\nold\nthree\n",
            current = "one\nnew\nthree\n",
            oldFileName = "a/src/Main.kt",
            newFileName = "b/src/Main.kt",
        )!!

        assertEquals(listOf(LineChange(LineChangeType.MODIFIED, 1, 2)), result.changes)
        assertTrue(result.patch.contains("--- a/src/Main.kt"))
        assertTrue(result.patch.contains("+++ b/src/Main.kt"))
        assertTrue(result.patch.contains("@@"))
        assertTrue(result.patch.contains("-old"))
        assertTrue(result.patch.contains("+new"))
    }

    @Test
    fun `unified patch supports additions and deletions`() {
        val result = LineDiff.computeUnified(
            baseline = "one\nremoved\n",
            current = "one\nadded\n",
            oldFileName = "a.txt",
        )!!

        assertTrue(result.patch.contains("-removed"))
        assertTrue(result.patch.contains("+added"))
    }

    @Test
    fun `unified patch is empty for identical content and bounded by limits`() {
        assertEquals(UnifiedLineDiff(emptyList(), ""), LineDiff.computeUnified("same\n", "same\n", "a.txt"))
        assertNull(LineDiff.computeUnified("one\ntwo", "one\ntwo", "a.txt", maxLines = 1))
        assertNull(LineDiff.computeUnified("old", "new", "a.txt", maxPatchChars = 1))
    }

    @Test
    fun `unified patch rejects excessive edit distance`() {
        val baseline = (0 until 1_100).joinToString("\n") { "old-$it" }
        val current = (0 until 1_100).joinToString("\n") { "new-$it" }

        assertNull(LineDiff.computeUnified(baseline, current, "a.txt"))
    }
}
