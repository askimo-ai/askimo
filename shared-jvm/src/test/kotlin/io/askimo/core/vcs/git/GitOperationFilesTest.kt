/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsRebaseProgress
import io.askimo.core.vcs.VcsRepoOperation
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitOperationFilesTest {
    @TempDir
    lateinit var gitDir: Path

    private fun write(folder: String, vararg files: Pair<String, String>) {
        val dir = gitDir.resolve(folder).createDirectories()
        files.forEach { (name, text) -> dir.resolve(name).writeText(text) }
    }

    @Test
    fun `reads the apply backend's progress, and git am's is not a rebase`() {
        val oid = "c".repeat(40)
        write(
            GitOperationFiles.REBASE_APPLY,
            "next" to "2\n",
            "last" to "3\n",
            "head-name" to "refs/heads/feature\n",
            "original-commit" to "$oid\n",
            "autostash" to "${"d".repeat(40)}\n",
        )

        assertEquals(VcsRepoOperation.REBASE, GitOperationFiles.operationIn(gitDir))
        assertEquals(
            VcsRebaseProgress(step = 2, total = 3, branch = "feature", stoppedOid = oid, subject = null, hasAutostash = true),
            GitOperationFiles.rebaseProgress(gitDir),
        )
        assertTrue(GitOperationFiles.isRebasing(gitDir))

        write(GitOperationFiles.REBASE_APPLY, "applying" to "")

        assertEquals(true, GitOperationFiles.rebaseProgress(gitDir)?.isApplyingPatches)
        assertFalse(GitOperationFiles.isRebasing(gitDir))
    }

    @Test
    fun `missing or unreadable progress files leave their fields null`() {
        write(GitOperationFiles.REBASE_MERGE, "msgnum" to "two\n", "head-name" to "detached HEAD\n", "stopped-sha" to "not an id\n", "message" to "\n\n")

        assertEquals(
            VcsRebaseProgress(step = null, total = null, branch = null, stoppedOid = null, subject = null, hasAutostash = false),
            GitOperationFiles.rebaseProgress(gitDir),
        )
        assertTrue(GitOperationFiles.isRebasing(gitDir))
    }

    @Test
    fun `no rebase folder means no progress`() {
        gitDir.resolve(GitOperationFiles.MERGE_HEAD).writeText("${"a".repeat(40)}\n")

        assertNull(GitOperationFiles.rebaseProgress(gitDir))
        assertFalse(GitOperationFiles.isRebasing(gitDir))
        assertTrue(GitOperationFiles.isMerging(gitDir))
        assertEquals(VcsRepoOperation.MERGE, GitOperationFiles.operationIn(gitDir))
    }
}
