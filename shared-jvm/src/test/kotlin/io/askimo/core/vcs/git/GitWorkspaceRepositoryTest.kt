/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.config.GitStatusConfig
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsCompareTarget
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsSummaryNote
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitWorkspaceRepositoryTest {
    @TempDir
    lateinit var tempDir: Path

    private lateinit var root: Path
    private lateinit var work: Path
    private lateinit var base: String
    private var tick = 0

    @BeforeEach
    fun setUp() {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        root = tempDir.toRealPath()
        val seed = root.resolve("seed").createDirectories()
        git(seed, "init", "-q", "-b", "main")
        write(seed, "a.txt", "one\n")
        commit(seed, "initial")
        base = head(seed)
        git(root, "clone", "-q", "--bare", "seed", "remote.git")
        git(root, "clone", "-q", "remote.git", "work")
        work = root.resolve("work")
    }

    @Test
    fun `compares a feature branch with the remote default branch`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        repeat(3) { commit(work, "feature $it", "f$it.txt") }
        git(work, "push", "-q", "-u", "origin", "feature")
        pushToMainFromOtherClone()
        git(work, "fetch", "-q")

        val summary = summary()

        assertEquals("feature", summary.branch)
        assertEquals("origin/feature", summary.upstream?.shortName)
        assertEquals(0, summary.aheadOfUpstream)
        assertEquals(0, summary.behindUpstream)
        val target = assertNotNull(summary.target)
        assertEquals(VcsCompareTarget.Source.REMOTE_HEAD, target.source)
        assertEquals("origin/main", target.ref.shortName)
        assertEquals("refs/remotes/origin/main", target.ref.fullName)
        assertEquals(3, target.ahead)
        assertEquals(1, target.behind)
        assertEquals(base, target.mergeBase)
        assertFalse(summary.isOnBase)
        assertNotNull(summary.lastFetchMillis)
        assertNull(summary.operation)
        assertTrue(summary.notes.isEmpty())
    }

    @Test
    fun `guesses origin main without a remote HEAD, and local master without a remote`() = runBlocking {
        git(work, "remote", "set-head", "origin", "-d")
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature")

        val guessed = assertNotNull(summary().target)
        assertEquals(VcsCompareTarget.Source.GUESSED, guessed.source)
        assertEquals("origin/main", guessed.ref.shortName)

        val local = root.resolve("local").createDirectories()
        git(local, "init", "-q", "-b", "master")
        commit(local, "initial")
        git(local, "switch", "-q", "-c", "feature")
        commit(local, "feature")
        val summary = summary(local)
        assertNull(summary.upstream)
        val target = assertNotNull(summary.target)
        assertEquals(VcsCompareTarget.Source.GUESSED, target.source)
        assertEquals("refs/heads/master", target.ref.fullName)
        assertEquals(1, target.ahead)
        assertEquals(0, target.behind)
    }

    @Test
    fun `uses a saved base, and detects again when it no longer exists`() = runBlocking {
        git(work, "switch", "-q", "-c", "release")
        commit(work, "release")
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature")

        val saved = assertNotNull(summary(savedBase = "refs/heads/release").target)
        assertEquals(VcsCompareTarget.Source.SAVED, saved.source)
        assertEquals(1, saved.ahead)
        assertEquals(0, saved.behind)

        val missing = summary(savedBase = "refs/heads/deleted")
        assertEquals(setOf(VcsSummaryNote.SAVED_BASE_MISSING), missing.notes)
        assertEquals(VcsCompareTarget.Source.REMOTE_HEAD, missing.target?.source)
        assertEquals(2, missing.target?.ahead)
    }

    @Test
    fun `compares the base branch with its upstream`() = runBlocking {
        commit(work, "local only")

        val summary = summary()

        assertTrue(summary.isOnBase)
        val target = assertNotNull(summary.target)
        assertEquals("origin/main", target.ref.shortName)
        assertEquals(VcsCompareTarget.Source.UPSTREAM, target.source)
        assertEquals(1, target.ahead)
        assertEquals(0, target.behind)
        assertEquals(base, target.mergeBase)
        assertEquals(1, summary.aheadOfUpstream)
    }

    @Test
    fun `reports a detached HEAD and an unborn branch`() = runBlocking {
        commit(work, "local")
        git(work, "switch", "-q", "--detach")
        val detached = summary()
        assertNull(detached.branch)
        assertNull(detached.upstream)
        assertEquals(head(work), detached.headOid)
        assertEquals(1, detached.target?.ahead)

        val empty = root.resolve("empty").createDirectories()
        git(empty, "init", "-q", "-b", "main")
        val unborn = summary(empty)
        assertEquals("main", unborn.branch)
        assertNull(unborn.headOid)
        assertNull(unborn.target)
        assertEquals(0, unborn.stashCount)
    }

    @Test
    fun `reports a rebase in progress`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature edit", file = "a.txt", text = "feature\n")
        git(work, "switch", "-q", "main")
        commit(work, "main edit", file = "a.txt", text = "main\n")
        git(work, "switch", "-q", "feature")
        git(work, "-c", "user.name=T", "-c", "user.email=t@example.com", "rebase", "main", allowFailure = true)

        assertEquals(VcsRepoOperation.REBASE, summary().operation)
    }

    @Test
    fun `notes when the branch shares no history with the base`() = runBlocking {
        git(work, "switch", "-q", "--orphan", "unrelated")
        commit(work, "unrelated", file = "b.txt")

        val target = assertNotNull(summary().target)

        assertEquals("origin/main", target.ref.shortName)
        assertNull(target.mergeBase)
        assertNull(target.ahead)
        assertNull(target.behind)
        assertEquals(setOf(VcsSummaryNote.NO_MERGE_BASE), summary().notes)
    }

    @Test
    fun `counts stashes and notes a gone upstream`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature")
        git(work, "push", "-q", "-u", "origin", "feature")
        git(work, "branch", "-q", "-d", "-r", "origin/feature")
        repeat(2) {
            write(work, "a.txt", "dirty $it\n")
            git(work, "stash", "push", "-q", env = identity())
        }

        val summary = summary()

        assertEquals(2, summary.stashCount)
        assertNull(summary.upstream)
        assertNull(summary.aheadOfUpstream)
        assertTrue(VcsSummaryNote.UPSTREAM_GONE in summary.notes)
    }

    @Test
    fun `lists local and remote branches newest first without remote HEAD`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature subject")
        git(work, "push", "-q", "-u", "origin", "feature")
        commit(work, "unpushed")

        val branches = provider().use { provider ->
            assertIs<VcsRepoResult.Ok<List<VcsBranch>>>(provider.repository.branches(work)).value
        }

        // main and origin/main point to the same commit, so their order is up to git.
        assertEquals(listOf("feature", "origin/feature"), branches.take(2).map { it.ref.shortName })
        assertEquals(setOf("main", "origin/main"), branches.drop(2).map { it.ref.shortName }.toSet())
        val feature = branches.first()
        assertTrue(feature.isCurrent)
        assertFalse(feature.isRemote)
        assertEquals("origin/feature", feature.upstream)
        assertEquals(1, feature.ahead)
        assertEquals(0, feature.behind)
        assertEquals("unpushed", feature.subject)
        assertTrue(branches.single { it.ref.shortName == "origin/main" }.isRemote)
        assertNull(branches.single { it.ref.shortName == "origin/main" }.ahead)
    }

    @Test
    fun `finds the repository that contains a path`() = runBlocking {
        val nested = work.resolve("src/main").createDirectories()

        provider().use { provider ->
            assertEquals(work, provider.repository.repoRootFor(nested))
            assertNull(provider.repository.repoRootFor(root.resolve("seed")))
        }
    }

    private suspend fun summary(repo: Path = work, savedBase: String? = null): VcsRepoSummary = provider(repo).use { provider ->
        assertIs<VcsRepoResult.Ok<VcsRepoSummary>>(provider.repository.summary(repo, savedBase)).value
    }

    private fun provider(workspace: Path = work) = GitWorkspaceStatusProvider(workspace, GitStatusConfig())

    private fun pushToMainFromOtherClone() {
        git(root, "clone", "-q", "remote.git", "other")
        val other = root.resolve("other")
        commit(other, "upstream change", "u.txt")
        git(other, "push", "-q", "origin", "main")
    }

    private fun head(repo: Path) = git(repo, "rev-parse", "HEAD").trim()

    private fun write(repo: Path, file: String, text: String) = repo.resolve(file).writeText(text)

    private fun commit(repo: Path, message: String, file: String = "c$tick.txt", text: String = "$message\n") {
        write(repo, file, text)
        git(repo, "add", "-A")
        git(repo, "commit", "-q", "-m", message, env = identity())
    }

    private fun identity(): Map<String, String> {
        val date = "${1_700_000_000 + tick++ * 60} +0000"
        return mapOf(
            "GIT_AUTHOR_NAME" to "Test Author",
            "GIT_AUTHOR_EMAIL" to "test@example.com",
            "GIT_COMMITTER_NAME" to "Test Author",
            "GIT_COMMITTER_EMAIL" to "test@example.com",
            "GIT_AUTHOR_DATE" to date,
            "GIT_COMMITTER_DATE" to date,
        )
    }

    private fun git(dir: Path, vararg args: String, env: Map<String, String> = emptyMap(), allowFailure: Boolean = false): String {
        val builder = ProcessBuilder(listOf("git") + args).directory(dir.toFile()).redirectErrorStream(true)
        builder.environment().putAll(env)
        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        check(allowFailure || exit == 0) { "git ${args.joinToString(" ")} failed: $output" }
        return output
    }
}
