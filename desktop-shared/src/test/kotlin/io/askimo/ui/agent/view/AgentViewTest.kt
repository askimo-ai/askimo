/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import io.askimo.core.agent.AgentAttachmentPrompt
import io.askimo.core.vcs.VcsChangedFile
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.ui.agent.git.model.BASE_OID
import io.askimo.ui.agent.git.model.DETECTED_BASE
import io.askimo.ui.agent.git.model.GIT_BRANCH_DIFF_MAX_COMMITS
import io.askimo.ui.agent.git.model.GitBranchDiffContext
import io.askimo.ui.agent.git.model.GitRepoCompareRange
import io.askimo.ui.agent.git.model.HEAD_OID
import io.askimo.ui.agent.git.model.fakeCommit
import io.askimo.ui.agent.git.model.gitBranchDiffAttachment
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class AgentViewTest {

    @Test
    fun `the branch diff overview survives the prompt's patch cut`(@TempDir tempDir: Path) {
        val repoRoot = tempDir.resolve("my repo")
        val commits = (1..GIT_BRANCH_DIFF_MAX_COMMITS + 1).map { fakeCommit(it.toString().padEnd(40, 'a'), emptyList(), "Change $it") }
        val files = (1..250).map { VcsChangedFile("src/File$it.kt", previousPath = null, change = 'M', added = 1, removed = 0) }
        val patch = VcsCommitPatch.Text("diff --git a/src/File1.kt b/src/File1.kt\n+" + "x".repeat(30_000) + "\n")
        val context = GitBranchDiffContext(tempDir, repoRoot, branch = null, targetName = "origin/main", targetOid = DETECTED_BASE.oid, ahead = null)

        val attachment = gitBranchDiffAttachment(context, GitRepoCompareRange(BASE_OID, HEAD_OID), isIncludingUncommitted = true, commits, files, patch)
        val prompt = AgentAttachmentPrompt.compose("Review this branch", AgentAttachmentSet(tempDir.toFile()).addPatch(attachment).items)

        val label = "detached HEAD aaaaaaa with uncommitted changes compared with origin/main, merge base bbbbbbb"
        assertEquals(label, attachment.patchLabel)
        assertEquals("my repo", attachment.relativePath)
        assertTrue("Git changes ($label):" in prompt)
        assertTrue("Paths below are relative to my repo.\nFull diff: git -C 'my repo' diff $BASE_OID\nCommits (newest first):\n1aaaaaa Change 1\n" in prompt)
        assertTrue("50aaaaa Change 50\n… and more\nChanged files (250, +250 -0):\n" in prompt)
        assertTrue("M src/File200.kt +1 -0\n… and 50 more\n\ndiff --git a/src/File1.kt b/src/File1.kt\n" in prompt)
        assertFalse("Change 51" in prompt)
        assertTrue(prompt.endsWith(AgentAttachmentPrompt.PATCH_TRUNCATED_NOTE))
    }
}
