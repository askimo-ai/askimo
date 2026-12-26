/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.config.GitStatusConfig
import io.askimo.core.vcs.VcsBlame
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitWorkspaceBlameTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `blames live editor contents and rejects untracked and oversized files`() = runBlocking<Unit> {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        val repo = tempDir.toRealPath()
        git(repo, "init", "-q", "-b", "main")
        val tracked = repo.resolve("tracked.txt")
        tracked.writeText("committed line\noriginal line\n")
        git(repo, "add", ".")
        git(repo, "-c", "user.name=Test Author", "-c", "user.email=test@example.com", "commit", "-q", "-m", "initial")
        val commitId = git(repo, "rev-parse", "HEAD").trim()

        GitWorkspaceStatusProvider(repo, GitStatusConfig()).use { provider ->
            val liveText = "committed line\nedited in the buffer\n"
            val blame = assertIs<VcsBlame.Lines>(provider.blame(tracked, liveText, 1024))

            assertEquals(repo, blame.repoRoot)
            assertEquals(2, blame.lines.size)
            assertEquals(commitId, blame.lines[0].commitId)
            assertEquals("Test Author", blame.lines[0].author)
            assertEquals("tracked.txt", blame.lines[0].path)
            assertNull(blame.lines[0].previousCommitId, "a root commit has no previous commit")
            assertTrue(blame.lines[1].isUncommitted)
            assertEquals("Not Committed Yet", blame.lines[1].author)
            assertEquals(commitId, blame.lines[1].previousCommitId)
            assertIs<VcsBlame.NotTracked>(provider.blame(repo.resolve("new.txt"), "new\n", 1024))
            assertIs<VcsBlame.TooLarge>(provider.blame(tracked, liveText, 1))
        }
    }

    private fun git(dir: Path, vararg args: String): String {
        val process = ProcessBuilder(listOf("git") + args).directory(dir.toFile()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $output" }
        return output
    }
}
