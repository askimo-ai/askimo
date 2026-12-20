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
        assertTrue(lines[1].uncommitted)
        assertNull(lines[1].commitId)
        assertEquals("Not Committed Yet", lines[1].author)
    }
}
