/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.config.GitStatusConfig
import io.askimo.core.util.ProcessBuilderExt
import io.askimo.core.vcs.VcsBaseline
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsStatusSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class GitWorkspaceStatusProviderTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `reports status for visible paths across several repositories`() {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        val workspace = tempDir.toRealPath()
        val repoA = workspace.resolve("a").createDirectories()
        val repoB = workspace.resolve("b").createDirectories()
        listOf(repoA, repoB).forEach { repo ->
            git(repo, "init", "-q", "-b", "main")
            repo.resolve("tracked.txt").writeText("one")
            git(repo, "add", ".")
            git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "init")
        }
        repoA.resolve("tracked.txt").writeText("two")
        repoB.resolve("new.txt").writeText("new")
        repoB.resolve("deep/dir").createDirectories().resolve("x.txt").writeText("x")

        GitWorkspaceStatusProvider(workspace, GitStatusConfig()).use { provider ->
            provider.setVisible(
                files = listOf(repoA.resolve("tracked.txt"), repoB.resolve("tracked.txt"), repoB.resolve("new.txt")),
                folders = listOf(repoA, repoB, repoB.resolve("deep")),
            )

            val snapshot = awaitSnapshot(provider, listOf(repoA, repoB)) {
                it.statusOf(repoB.resolve("new.txt")) != null && it.repos.size == 2
            }
            assertEquals(VcsFileStatus.MODIFIED, snapshot.statusOf(repoA.resolve("tracked.txt")))
            assertNull(snapshot.statusOf(repoB.resolve("tracked.txt")))
            assertEquals(VcsFileStatus.UNTRACKED, snapshot.statusOf(repoB.resolve("new.txt")))
            assertTrue(snapshot.isDirtyFolder(repoB.resolve("deep")))
            assertTrue(snapshot.isDirtyFolder(workspace))
            assertEquals("main", snapshot.repos[repoA]?.branch)

            repoA.resolve("tracked.txt").writeText("one")
            provider.markStale(listOf(repoA.resolve("tracked.txt")))
            awaitSnapshot(provider) { it.statusOf(repoA.resolve("tracked.txt")) == null }
        }
    }

    @Test
    fun `loads bounded HEAD content and handles untracked and binary files`(): Unit = runBlocking {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        val repo = tempDir.toRealPath()
        git(repo, "init", "-q", "-b", "main")
        val tracked = repo.resolve("tracked.txt")
        tracked.writeText("first\nsecond\n")
        val binary = repo.resolve("binary.dat")
        binary.toFile().writeBytes(byteArrayOf(1, 0, 2))
        git(repo, "add", ".")
        commit(repo, "initial")

        GitWorkspaceStatusProvider(repo, GitStatusConfig()).use { provider ->
            val baseline = assertIs<VcsBaseline.Text>(provider.baselineContent(tracked, 1024))
            assertEquals("first\nsecond\n", baseline.content)
            assertIs<VcsBaseline.TooLarge>(provider.baselineContent(tracked, 4))
            assertIs<VcsBaseline.NotTracked>(provider.baselineContent(repo.resolve("new.txt"), 1024))
            assertIs<VcsBaseline.Binary>(provider.baselineContent(binary, 1024))
        }
    }

    @Test
    fun `does not treat files outside git repositories as added`(): Unit = runBlocking {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        val file = tempDir.resolve("plain.txt")
        file.writeText("plain text")

        GitWorkspaceStatusProvider(tempDir.toRealPath(), GitStatusConfig()).use { provider ->
            assertIs<VcsBaseline.Unavailable>(provider.baselineContent(file, 1024))
        }
    }

    @Test
    fun `baseline cache follows HEAD when the repository advances`() = runBlocking {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        val repo = tempDir.toRealPath()
        git(repo, "init", "-q", "-b", "main")
        val tracked = repo.resolve("tracked.txt")
        tracked.writeText("first")
        git(repo, "add", ".")
        commit(repo, "initial")

        GitWorkspaceStatusProvider(repo, GitStatusConfig()).use { provider ->
            provider.setVisible(files = listOf(tracked), folders = emptyList())
            val firstSnapshot = awaitSnapshot(provider) { it.repos[repo]?.headOid != null }
            val firstBaseline = assertIs<VcsBaseline.Text>(provider.baselineContent(tracked, 1024))
            assertEquals(firstSnapshot.repos[repo]?.headOid, firstBaseline.commitId)

            tracked.writeText("second")
            git(repo, "add", ".")
            commit(repo, "second")
            val secondSnapshot = awaitSnapshot(provider) {
                it.repos[repo]?.headOid != firstSnapshot.repos[repo]?.headOid
            }
            val secondBaseline = assertIs<VcsBaseline.Text>(provider.baselineContent(tracked, 1024))
            assertEquals("second", secondBaseline.content)
            assertEquals(secondSnapshot.repos[repo]?.headOid, secondBaseline.commitId)
        }
    }

    private fun awaitSnapshot(
        provider: GitWorkspaceStatusProvider,
        repositories: List<Path>? = null,
        condition: (VcsStatusSnapshot) -> Boolean,
    ): VcsStatusSnapshot {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (System.nanoTime() < deadline) {
            provider.snapshot.value.takeIf(condition)?.let { return it }
            Thread.sleep(25)
        }
        val gitResults = repositories?.joinToString { repo ->
            "$repo=${GitCommandRunner(5_000).status(repo, listOf("."))}"
        }
        fail("Timed out; last snapshot: ${provider.snapshot.value}; direct git status: $gitResults")
    }

    private fun git(dir: Path, vararg args: String) {
        val builder = ProcessBuilder(listOf(ProcessBuilderExt.which("git") ?: "git") + args)
            .directory(dir.toFile())
            .redirectErrorStream(true)
        ProcessBuilderExt.repairDeveloperDir(builder.environment())
        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $output" }
    }

    private fun commit(dir: Path, message: String) {
        git(dir, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", message)
    }
}
