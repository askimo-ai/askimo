/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import io.askimo.core.config.GitDiffConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GitDiffLinesTest {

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
    fun `untracked file contents become added lines and preserve blank lines`() {
        val patch = untrackedFilePatch("first\r\n\nlast", GitDiffConfig())

        assertEquals(
            listOf(
                GitDiffLineKind.HEADER,
                GitDiffLineKind.HEADER,
                GitDiffLineKind.HEADER,
                GitDiffLineKind.HEADER,
                GitDiffLineKind.HUNK,
                GitDiffLineKind.ADDED,
                GitDiffLineKind.ADDED,
                GitDiffLineKind.ADDED,
            ),
            parseGitDiffLines(patch.patch).map { it.kind },
        )
        assertEquals(listOf("first", "", "last"), parseGitDiffLines(patch.patch).takeLast(3).map { it.text })
        assertEquals(listOf(1, 2, 3), parseGitDiffLines(patch.patch).takeLast(3).map { it.newLine })
    }

    @Test
    fun `untracked file patches honor line and byte limits and count all additions`() {
        val lineLimited = untrackedFilePatch("line\n".repeat(2_000), GitDiffConfig(maxPatchLines = 1_000))

        assertTrue(lineLimited.isTruncated)
        assertEquals(2_000, lineLimited.added)
        assertEquals(0, lineLimited.removed)
        assertEquals(995, parseGitDiffLines(lineLimited.patch).count { it.kind == GitDiffLineKind.ADDED })

        val byteLimited = untrackedFilePatch("x".repeat(1_000), GitDiffConfig(maxPatchBytes = 128))
        assertTrue(byteLimited.isTruncated)
        assertEquals(1, byteLimited.added)
        assertEquals("", untrackedFilePatch("", GitDiffConfig()).patch)
    }
}
