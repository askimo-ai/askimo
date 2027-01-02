/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.diff

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        assertEquals(1, LineDiff.compute(baseline, current, maxEdits = 4_000)?.size)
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
    fun `unified patch is empty for identical content and bounded by input limits`() {
        assertEquals(UnifiedLineDiff(emptyList(), ""), LineDiff.computeUnified("same\n", "same\n", "a.txt"))
        assertNull(LineDiff.computeUnified("one\ntwo", "one\ntwo", "a.txt", maxLines = 1))
    }

    @Test
    fun `unified patch over the patch limits is cut at a full line and keeps full totals`() {
        val baseline = (0 until 100).joinToString("\n", postfix = "\n") { "line-$it" }
        val current = (0 until 100).joinToString("\n", postfix = "\n") { if (it % 10 == 0) "changed-$it" else "line-$it" }
        val full = LineDiff.computeUnified(baseline, current, "a.txt")!!

        val byChars = LineDiff.computeUnified(baseline, current, "a.txt", maxPatchChars = 200)!!
        val byLines = LineDiff.computeUnified(baseline, current, "a.txt", maxPatchLines = 12)!!

        assertFalse(full.isTruncated)
        assertEquals(10, full.added)
        assertEquals(10, full.removed)
        assertTrue(byChars.isTruncated)
        assertTrue(byChars.patch.length <= 200)
        assertTrue(full.patch.startsWith(byChars.patch))
        assertTrue(byChars.patch.endsWith("\n"))
        assertTrue(byLines.isTruncated)
        assertEquals(12, byLines.patch.lines().size - 1)
        assertTrue(full.patch.startsWith(byLines.patch))
        assertEquals(full.changes, byChars.changes)
        assertEquals(10, byLines.added)
        assertEquals(10, byLines.removed)
    }

    @Test
    fun `unified patch rejects edit distance over the limit`() {
        val baseline = (0 until 1_100).joinToString("\n") { "old-$it" }
        val current = (0 until 1_100).joinToString("\n") { "new-$it" }
        val rewrite2100 = (0 until 2_100).joinToString("\n") { "new-$it" }
        val baseline2100 = (0 until 2_100).joinToString("\n") { "old-$it" }

        assertNull(LineDiff.computeUnified(baseline, current, "a.txt"))
        assertEquals(1_100, LineDiff.computeUnified(baseline, current, "a.txt", maxEdits = 4_000)?.added)
        assertNull(LineDiff.computeUnified(baseline2100, rewrite2100, "a.txt", maxEdits = 4_000))
    }

    @Test
    fun `truncation summary counts shown patch lines and keeps full totals`() {
        val cut = UnifiedLineDiff(emptyList(), "--- a\n+++ b\n@@ -1 +1 @@\n", isTruncated = true, added = 900, removed = 12)

        assertEquals(GitDiffTruncation(shownLines = 3, added = 900, removed = 12), cut.truncation())
        assertNull(cut.copy(isTruncated = false).truncation())
    }

    @Test
    fun `hunks keep the baseline lines each change replaced`() {
        val hunks = LineDiff.computeHunks(
            baseline = "a\r\nold1\r\nold2\r\nb\r\ngone\r\nc\r\n",
            current = "new\na\nnew1\nb\nc\n",
        )

        assertEquals(
            listOf(
                LineHunk(LineChange(LineChangeType.ADDED, 0, 1), emptyList()),
                LineHunk(LineChange(LineChangeType.MODIFIED, 2, 3), listOf("old1", "old2")),
                LineHunk(LineChange(LineChangeType.DELETED, 4, 4), listOf("gone")),
            ),
            hunks,
        )
        assertEquals(listOf(1, 1, 0), hunks?.map { it.addedCount })
        assertEquals(emptyList(), LineDiff.computeHunks("same\n", "same"))
        assertNull(LineDiff.computeHunks("a\nb\nc", "x\ny\nz", maxLines = 2))
    }

    @Test
    fun `undoing every hunk, last first, gives back the baseline, line endings and last newline kept`() {
        val cases = listOf(
            "a\nb\nc\n" to "x\na\nB\nc\nd\n",
            "a\nb\nc" to "a\nc",
            "a\nb" to "a\nc",
            "a" to "a\nb",
            "a\nb" to "a",
            "one\r\ntwo\r\nthree\r\n" to "zero\r\none\r\nthree\r\nfour\r\n",
            "" to "new\n",
            "gone\n" to "",
        )
        for ((baseline, current) in cases) {
            val hunks = checkNotNull(LineDiff.computeHunks(baseline, current))
            val undone = hunks.asReversed().fold(current) { text, hunk -> LineDiff.undoHunk(text, hunk) }
            assertEquals(LineDiff.splitLines(baseline), LineDiff.splitLines(undone), "$baseline -> $current")
            if (current.isNotEmpty()) assertEquals(current.endsWith('\n'), undone.isEmpty() || undone.endsWith('\n'), current)
            assertEquals(current.contains("\r\n"), undone.contains("\r\n"))
        }
    }

    @Test
    fun `undoing one hunk leaves the others`() {
        val baseline = "a\nb\nc\nd\ne\n"
        val current = "a\nB\nc\nd\nE\nf\n"
        val hunks = checkNotNull(LineDiff.computeHunks(baseline, current))

        val undone = LineDiff.undoHunk(current, hunks.first())

        assertEquals("a\nb\nc\nd\nE\nf\n", undone)
        assertEquals(hunks.size - 1, LineDiff.computeHunks(baseline, undone)?.size)
    }
}
