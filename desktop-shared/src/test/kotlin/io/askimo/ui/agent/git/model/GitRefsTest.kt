/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.git.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GitRefsTest {

    @Test
    fun `a History folder is relative to the repository with slashes, and the root or a folder outside it means the whole repository`(@TempDir tempDir: Path) {
        assertEquals("docs/api", gitRepoFolder(tempDir, tempDir.resolve("docs").resolve("api")))
        assertEquals("docs", gitRepoFolder(tempDir, tempDir.resolve("docs").resolve("api").resolve("..")))
        assertNull(gitRepoFolder(tempDir, tempDir))
        assertNull(gitRepoFolder(tempDir, tempDir.resolveSibling("${tempDir.fileName}-other").resolve("docs")))
        assertNull(gitRepoFolder(tempDir, null))
    }

    @Test
    fun `new branch names follow git's rules`() {
        val valid = listOf("feature", "feature/x", "foo@bar", "a@", "@a", "a./b", "é-branch", "x/HEAD", "HEADx")
        val invalid = listOf(
            "", "HEAD", "@", "-x", "a..b", "a@{b", "a//b", "/a", "a/", "a.", "a/b.", "a b", "a\tb", "a~b", "a^b", "a:b", "a?b",
            "a*b", "a[b", "a\\b", ".a", "a/.b", "a.lock", "a/b.lock", "a.lock/b",
        )

        valid.forEach { assertTrue(isValidGitBranchName(it), it) }
        invalid.forEach { assertFalse(isValidGitBranchName(it), it) }
    }

    @Test
    fun `Switch Branch lists the local branches and the remote ones it can still create, with their counts but not their time`() {
        val work = fakeBranch("work", "refs/heads/work", isRemote = false).copy(upstream = "origin/topic", ahead = 2, behind = 0)
        val topic = fakeBranch("origin/topic", "refs/remotes/origin/topic", isRemote = true)
        val nested = fakeBranch("origin/team/x", "refs/remotes/origin/team/x", isRemote = true).copy(behind = 3, committerTime = 1_700_000_000)

        // origin/main's local name is taken, and work tracks origin/topic.
        val shown = gitSwitchBranches(BRANCHES + work + topic + nested)
        assertEquals(listOf("feature", "main", "origin/develop", "work", "origin/team/x"), shown.map { it.ref.shortName })
        assertEquals("team/x", gitTrackingBranchName(nested.ref.fullName))

        assertNull(gitSwitchBranchDetail(BRANCHES.first()))
        assertEquals("↑2", gitSwitchBranchDetail(work))
        assertEquals("↓3", gitSwitchBranchDetail(nested))
    }

    @Test
    fun `Interactive Rebase runs in a terminal only from a well-formed commit id`() {
        val id = "b".repeat(40)
        assertEquals("git rebase -i --autostash $id", gitInteractiveRebaseCommand(id))
        assertNull(gitInteractiveRebaseCommand("main"))
        assertNull(gitInteractiveRebaseCommand("$id; rm -rf ~"))
    }

    @Test
    fun `git history command safely quotes file names for each shell`() {
        assertEquals(
            "git log --follow --stat --format=fuller -- 'it'\\''s \$(x).kt'",
            gitFileHistoryCommand("it's \$(x).kt", isWindows = false),
        )
        assertEquals(
            "git log --follow --stat --format=fuller -- 'it''s \$(x).kt'",
            gitFileHistoryCommand("it's \$(x).kt", isWindows = true),
        )
    }
}
