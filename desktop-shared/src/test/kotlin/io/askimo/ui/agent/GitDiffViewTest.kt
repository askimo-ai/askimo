/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import io.askimo.core.language.CodeLanguage
import io.askimo.core.vcs.diff.UnifiedLineDiff
import io.askimo.ui.common.ui.CodeHighlighter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GitDiffViewTest {

    @Test
    fun `hunk line counts classify code lines that look like file headers`() {
        val patch = listOf(
            "--- src/Main.kt",
            "+++ src/Main.kt",
            "@@ -1,3 +1,3 @@",
            " fun main() {",
            "--- old banner",
            "++++ new banner",
            " }",
            "\\ No newline at end of file",
        ).joinToString("\n", postfix = "\n")

        val lines = parseGitDiffLines(patch)

        assertEquals(
            listOf(
                GitDiffLine(GitDiffLineKind.HEADER, "--- src/Main.kt", -1),
                GitDiffLine(GitDiffLineKind.HEADER, "+++ src/Main.kt", -1),
                GitDiffLine(GitDiffLineKind.HUNK, "@@ -1,3 +1,3 @@", 0),
                GitDiffLine(GitDiffLineKind.CONTEXT, "fun main() {", 0, oldLine = 1, newLine = 1),
                GitDiffLine(GitDiffLineKind.REMOVED, "-- old banner", 0, oldLine = 2),
                GitDiffLine(GitDiffLineKind.ADDED, "+++ new banner", 0, newLine = 2),
                GitDiffLine(GitDiffLineKind.CONTEXT, "}", 0, oldLine = 3, newLine = 3),
                GitDiffLine(GitDiffLineKind.NOTE, "\\ No newline at end of file", 0),
            ),
            lines,
        )
    }

    @Test
    fun `diff-tree headers stay headers and line numbers follow each hunk`() {
        val patch = listOf(
            "diff --git a/src/Old.kt b/src/New.kt",
            "similarity index 90%",
            "rename from src/Old.kt",
            "rename to src/New.kt",
            "old mode 100644",
            "new mode 100755",
            "--- a/src/Old.kt",
            "+++ b/src/New.kt",
            "@@ -3,2 +3,3 @@ fun a()",
            " keep",
            "+added",
            " keep2",
            "@@ -40 +41,0 @@",
            "-gone",
            "diff --git a/img.png b/img.png",
            "Binary files a/img.png and b/img.png differ",
        ).joinToString("\n", postfix = "\n")

        val lines = parseGitDiffLines(patch)

        assertEquals(List(8) { GitDiffLineKind.HEADER }, lines.take(8).map { it.kind })
        assertEquals(
            listOf(
                GitDiffLine(GitDiffLineKind.HUNK, "@@ -3,2 +3,3 @@ fun a()", 0),
                GitDiffLine(GitDiffLineKind.CONTEXT, "keep", 0, oldLine = 3, newLine = 3),
                GitDiffLine(GitDiffLineKind.ADDED, "added", 0, newLine = 4),
                GitDiffLine(GitDiffLineKind.CONTEXT, "keep2", 0, oldLine = 4, newLine = 5),
                GitDiffLine(GitDiffLineKind.HUNK, "@@ -40 +41,0 @@", 1),
                GitDiffLine(GitDiffLineKind.REMOVED, "gone", 1, oldLine = 40),
                GitDiffLine(GitDiffLineKind.HEADER, "diff --git a/img.png b/img.png", 1),
                GitDiffLine(GitDiffLineKind.HEADER, "Binary files a/img.png and b/img.png differ", 1),
            ),
            lines.drop(8),
        )
    }

    @Test
    fun `long lines are cut with an ellipsis`() {
        val lines = parseGitDiffLines("@@ -1 +1 @@\n-${"a".repeat(10)}\n+short\n", maxLineChars = 5)

        assertEquals(GitDiffLineKind.HUNK, lines[0].kind)
        assertEquals("@@ -1…", lines[0].text)
        assertEquals(GitDiffLineKind.REMOVED, lines[1].kind)
        assertEquals(1, lines[1].oldLine)
        assertEquals("aaaaa…", lines[1].text)
        assertEquals("short", lines[2].text)
    }

    @Test
    fun `truncation summary counts shown patch lines and keeps full totals`() {
        val cut = UnifiedLineDiff(emptyList(), "--- a\n+++ b\n@@ -1 +1 @@\n", isTruncated = true, added = 900, removed = 12)

        assertEquals(GitDiffTruncation(shownLines = 3, added = 900, removed = 12), cut.truncation())
        assertNull(cut.copy(isTruncated = false).truncation())
    }

    @Test
    fun `old and new sides of a hunk are highlighted separately`() {
        val theme = CodeHighlighter.darkTheme()
        val lines = parseGitDiffLines("@@ -1,3 +1,2 @@\n-/*\n val x = 1\n-*/\n+val y = 2\n")

        val highlighted = highlightGitDiffLines(lines, CodeLanguage.KOTLIN, theme, FontFamily.Monospace)!!

        assertNull(highlighted[0])
        lines.forEachIndexed { index, line ->
            if (index > 0) assertEquals(line.text, highlighted[index]?.text)
        }
        assertEquals(theme.comment, highlighted[1]!!.colorAt(0))
        // The removed "/*" opens a comment only in the old version; the context line is code.
        assertEquals(theme.keyword, highlighted[2]!!.colorAt(0))
        assertEquals(theme.keyword, highlighted[4]!!.colorAt(0))
        assertNull(highlightGitDiffLines(lines, null, theme, FontFamily.Monospace))
    }

    private fun AnnotatedString.colorAt(index: Int): Color? = spanStyles
        .lastOrNull { index >= it.start && index < it.end && it.item.color != Color.Unspecified }
        ?.item
        ?.color
}
