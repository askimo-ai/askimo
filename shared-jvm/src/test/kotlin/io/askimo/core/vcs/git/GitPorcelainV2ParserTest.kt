/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsFileStatus
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GitPorcelainV2ParserTest {
    @Test
    fun `parses branch, ordinary, rename, unmerged and untracked records`() {
        val output = listOf(
            "# branch.oid 1234",
            "# branch.head main",
            "# branch.upstream origin/main",
            "# branch.ab +2 -1",
            "1 .M N... 100644 100644 100644 aaa bbb src/my file.kt",
            "1 A. N... 000000 100644 100644 000 bbb added.kt",
            "1 .D N... 100644 100644 000000 aaa bbb gone.kt",
            "2 R. N... 100644 100644 100644 aaa bbb R100 new name.kt",
            "old name.kt",
            "u UU N... 100644 100644 100644 100644 a b c conflict.kt",
            "? notes.txt",
            "? build/",
        ).joinToString("\u0000", postfix = "\u0000")

        val result = GitPorcelainV2Parser.parse(output)

        assertEquals("1234", result.headOid)
        assertEquals("main", result.branch)
        assertEquals(2, result.ahead)
        assertEquals(1, result.behind)
        assertEquals(
            listOf(
                GitStatusEntry("src/my file.kt", VcsFileStatus.MODIFIED),
                GitStatusEntry("added.kt", VcsFileStatus.ADDED),
                GitStatusEntry("gone.kt", VcsFileStatus.DELETED),
                GitStatusEntry("new name.kt", VcsFileStatus.RENAMED),
                GitStatusEntry("conflict.kt", VcsFileStatus.CONFLICTED),
                GitStatusEntry("notes.txt", VcsFileStatus.UNTRACKED),
                GitStatusEntry("build", VcsFileStatus.UNTRACKED, isDirectory = true),
            ),
            result.entries,
        )
    }

    @Test
    fun `detached head has no branch`() {
        assertNull(GitPorcelainV2Parser.parse("# branch.head (detached)\u0000").branch)
    }

    @Test
    fun `initial repository has no head oid`() {
        assertNull(GitPorcelainV2Parser.parse("# branch.oid (initial)\u0000").headOid)
    }
}
