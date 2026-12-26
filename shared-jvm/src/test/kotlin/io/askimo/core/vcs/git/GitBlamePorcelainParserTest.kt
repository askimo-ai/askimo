/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitBlamePorcelainParserTest {
    @Test
    fun `parses committed and uncommitted line metadata`() {
        val commitId = "a".repeat(40)
        val uncommittedId = "0".repeat(40)
        val output = listOf(
            "$commitId 1 1 1",
            "author Jane Developer",
            "author-mail <jane@example.com>",
            "author-time 1700000000",
            "author-tz +0000",
            "summary add initial content",
            "filename sample.txt",
            "\tcommitted line",
            "$uncommittedId 2 2",
            "author Not Committed Yet",
            "author-mail <not.committed.yet>",
            "author-time 1700000001",
            "author-tz +0000",
            "summary uncommitted",
            "filename sample.txt",
            "\tlocal edit",
        ).joinToString("\n", postfix = "\n")

        val lines = GitBlamePorcelainParser.parse(output)

        assertEquals(2, lines.size)
        assertEquals(commitId, lines[0].commitId)
        assertEquals(1, lines[0].lineNumber)
        assertEquals("Jane Developer", lines[0].author)
        assertEquals(1_700_000_000L, lines[0].authorTime)
        assertEquals("add initial content", lines[0].summary)
        assertTrue(lines[1].isUncommitted)
        assertNull(lines[1].commitId)
        assertEquals("Not Committed Yet", lines[1].author)
    }

    @Test
    fun `reads the path and previous commit of a renamed file, a root commit and an uncommitted line`() {
        val root = "f".repeat(40)
        val rename = "d".repeat(40)
        // Shaped like `git blame --line-porcelain --contents -` output (git 2.54) after `git mv 'old é.txt' 'new "q" é.txt'`.
        val output = listOf(
            "$root 1 1 1",
            "author A",
            "author-time 1700000000",
            "summary root",
            "boundary",
            "filename \"old \\303\\251.txt\"",
            "\t1",
            "$rename 2 2 1",
            "author A",
            "author-time 1700000100",
            "summary rename",
            "previous $root \"old \\303\\251.txt\"",
            "filename \"new \\\"q\\\" \\303\\251.txt\"",
            "\tfive",
            "${"0".repeat(40)} 3 3 1",
            "author Not Committed Yet",
            "author-time 1700000200",
            "summary Version of new.txt from new.txt",
            "previous $rename src/new file.txt",
            "filename src/new file.txt",
            "\textra",
        ).joinToString("\n", postfix = "\n")

        val lines = GitBlamePorcelainParser.parse(output)

        assertEquals("old é.txt", lines[0].path)
        assertNull(lines[0].previousCommitId)
        assertNull(lines[0].previousPath)
        assertEquals("new \"q\" é.txt", lines[1].path)
        assertEquals(root, lines[1].previousCommitId)
        assertEquals("old é.txt", lines[1].previousPath)
        assertTrue(lines[2].isUncommitted)
        assertEquals("src/new file.txt", lines[2].path)
        assertEquals(rename, lines[2].previousCommitId)
        assertEquals("src/new file.txt", lines[2].previousPath)
    }

    @Test
    fun `unquotes git paths`() {
        assertEquals("plain/path name.txt", unquoteGitPath("plain/path name.txt"))
        assertEquals("tab\there \\ \"q\"", unquoteGitPath("\"tab\\there \\\\ \\\"q\\\"\""))
        assertEquals("é😀.txt", unquoteGitPath("\"\\303\\251😀.txt\""))
    }
}
