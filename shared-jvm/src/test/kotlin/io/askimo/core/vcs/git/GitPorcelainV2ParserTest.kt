/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsWorktreeEntry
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
    fun `detailed entries keep both status letters and the original path`() {
        val output = listOf(
            "# branch.oid 1234",
            "1 MM N... 100644 100644 100644 aaa bbb both.kt",
            "2 RM N... 100644 100644 100644 aaa bbb R90 new.kt",
            // The original path is a record of its own, even when it looks like an ordinary-change record.
            "1 A. old.kt",
            "u AA N... 000000 100644 100644 100644 a b c added twice.kt",
            "? build/",
        ).joinToString("\u0000", postfix = "\u0000")

        assertEquals(
            listOf(
                VcsWorktreeEntry("both.kt", null, 'M', 'M', VcsFileStatus.MODIFIED),
                VcsWorktreeEntry("new.kt", "1 A. old.kt", 'R', 'M', VcsFileStatus.RENAMED),
                VcsWorktreeEntry("added twice.kt", null, 'A', 'A', VcsFileStatus.CONFLICTED),
                VcsWorktreeEntry("build", null, '?', '?', VcsFileStatus.UNTRACKED, isDirectory = true),
            ),
            GitPorcelainV2Parser.parseDetailed(output),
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
