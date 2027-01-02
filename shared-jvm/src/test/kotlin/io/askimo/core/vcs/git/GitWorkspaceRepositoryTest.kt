/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.config.GitDiffConfig
import io.askimo.core.config.GitStatusConfig
import io.askimo.core.vcs.VcsBranch
import io.askimo.core.vcs.VcsChangedFile
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsCompareTarget
import io.askimo.core.vcs.VcsDiffSide
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsLogEvent
import io.askimo.core.vcs.VcsLogQuery
import io.askimo.core.vcs.VcsOperationStep
import io.askimo.core.vcs.VcsOutputLine
import io.askimo.core.vcs.VcsPullMode
import io.askimo.core.vcs.VcsRef
import io.askimo.core.vcs.VcsRepoOperation
import io.askimo.core.vcs.VcsRepoResult
import io.askimo.core.vcs.VcsRepoSummary
import io.askimo.core.vcs.VcsResetMode
import io.askimo.core.vcs.VcsStash
import io.askimo.core.vcs.VcsStashCommand
import io.askimo.core.vcs.VcsSummaryNote
import io.askimo.core.vcs.VcsSwitchTarget
import io.askimo.core.vcs.VcsTag
import io.askimo.core.vcs.VcsWorktreeEntry
import io.askimo.core.vcs.VcsWriteBlock
import io.askimo.core.vcs.VcsWriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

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
        git(root, "clone", "-q", "-c", "core.autocrlf=false", "remote.git", "work")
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

        val saved = summary(savedBase = "refs/heads/release")
        val savedTarget = assertNotNull(saved.target)
        assertEquals(VcsCompareTarget.Source.SAVED, savedTarget.source)
        assertEquals(1, savedTarget.ahead)
        assertEquals(0, savedTarget.behind)
        assertEquals("refs/remotes/origin/main", saved.detectedBase?.fullName)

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
        assertEquals("refs/remotes/origin/main", summary.detectedBase?.fullName)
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
        assertNull(unborn.detectedBase)
        assertEquals(0, unborn.stashCount)
    }

    @Test
    fun `lists lightweight and annotated tags by ref name with their target commits`() = runBlocking {
        git(work, "tag", "lightweight")
        val lightweightTarget = head(work)
        commit(work, "tagged release")
        val annotatedTarget = head(work)
        git(work, "tag", "-a", "release/v2.0", "-m", "release", env = identity())
        val blob = git(work, "rev-parse", "HEAD:a.txt").trim()
        git(work, "tag", "blob-tag", blob)

        val listed = tags()

        assertEquals(listOf("lightweight", "release/v2.0"), listed.map { it.name })
        assertEquals(listOf("refs/tags/lightweight", "refs/tags/release/v2.0"), listed.map { it.fullName })
        assertEquals(listOf(lightweightTarget, annotatedTarget), listed.map { it.oid })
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
        assertEquals(1, uncommittedCount())
        assertEquals(listOf(VcsWorktreeEntry("a.txt", null, 'U', 'U', VcsFileStatus.CONFLICTED)), worktreeStatus())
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
    fun `lists and counts each uncommitted path and untracked file once in the whole repository`() = runBlocking {
        commit(work, "tracked", file = "1-old.txt")
        assertEquals(0, uncommittedCount())

        write(work, "a.txt", "staged\n")
        git(work, "add", "a.txt")
        write(work, "a.txt", "staged, then changed again\n")
        // The rename's original path is a separate record; its name starts like an ordinary-change record.
        git(work, "mv", "1-old.txt", "new.txt")
        work.resolve("folder/nested").createDirectories()
        write(work, "folder/one.txt", "1\n")
        write(work, "folder/nested/two.txt", "2\n")
        write(work, "loose.txt", "loose\n")
        Files.writeString(work.resolve(".git/info/exclude"), "*.ignored\n")
        write(work, "folder/nested/skip.ignored", "ignored\n")

        assertEquals(5, uncommittedCount())
        assertEquals(
            listOf(
                VcsWorktreeEntry("a.txt", null, 'M', 'M', VcsFileStatus.MODIFIED),
                VcsWorktreeEntry("new.txt", "1-old.txt", 'R', '.', VcsFileStatus.RENAMED),
                VcsWorktreeEntry("folder/nested/two.txt", null, '?', '?', VcsFileStatus.UNTRACKED),
                VcsWorktreeEntry("folder/one.txt", null, '?', '?', VcsFileStatus.UNTRACKED),
                VcsWorktreeEntry("loose.txt", null, '?', '?', VcsFileStatus.UNTRACKED),
            ),
            worktreeStatus(),
        )
    }

    @Test
    fun `finds the repository that contains a path`() = runBlocking {
        val nested = work.resolve("src/main").createDirectories()

        provider().use { provider ->
            assertEquals(work, provider.repository.repoRootFor(nested))
            assertNull(provider.repository.repoRootFor(root.resolve("seed")))
        }
    }

    @Test
    fun `lists only the workspace's own repository when the workspace is or sits inside one`() = runBlocking {
        work.resolve("libs/inner/.git").createDirectories()
        val nested = work.resolve("src/main").createDirectories()

        provider(work).use { assertEquals(listOf(work), it.repository.repoRoots()) }
        provider(nested).use { assertEquals(listOf(work), it.repository.repoRoots()) }
    }

    @Test
    fun `lists the repositories up to three folders down, sorted, skipping nested, ignored and linked ones`() = runBlocking {
        val workspace = root.resolve("ws").createDirectories()
        git(workspace.resolve("b").createDirectories(), "init", "-q")
        workspace.resolve("a/c/d/.git").createDirectories()
        workspace.resolve("a/x/.git").createDirectories()
        workspace.resolve("e/f").createDirectories().resolve(".git").writeText("gitdir: ../../../work/.git\n")
        workspace.resolve("b/nested/.git").createDirectories()
        workspace.resolve("too/deep/down/here/.git").createDirectories()
        workspace.resolve("node_modules/pkg/.git").createDirectories()
        val outside = root.resolve("outside").createDirectories().also { it.resolve(".git").createDirectories() }
        Files.createSymbolicLink(workspace.resolve("link"), outside)

        provider(workspace).use { provider ->
            assertEquals(
                listOf("a/c/d", "a/x", "b", "e/f").map(workspace::resolve),
                provider.repository.repoRoots(),
            )
        }
    }

    @Test
    fun `stops looking for repositories after the folder limit`() {
        val workspace = root.resolve("ws").createDirectories()
        listOf("a", "b", "c").forEach { workspace.resolve("$it/.git").createDirectories() }

        val locator = GitRepoLocator(workspace) { null }

        val found = locator.repoRoots(maxFolders = 2)
        assertEquals(2, found.size)
        assertEquals(found.sorted(), found)
        assertEquals(emptyList(), GitRepoLocator(root.resolve("seed/missing")) { null }.repoRoots())
    }

    @Test
    fun `lists the commits since the base newest first, merges included`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature 0", "f0.txt")
        git(work, "switch", "-q", "-c", "side")
        commit(work, "side 0", "side.txt")
        git(work, "switch", "-q", "feature")
        commit(work, "feature 1", "f1.txt")
        git(work, "merge", "-q", "--no-ff", "-m", "merge side", "side", env = identity())
        val summary = summary()
        val target = assertNotNull(summary.target)

        val page = log(VcsLogQuery(work, assertNotNull(summary.headOid), target.ref.oid, null))

        assertEquals(listOf("merge side", "feature 1", "side 0", "feature 0"), page.subjects)
        assertEquals(target.ahead, page.commits.size)
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.COMPLETE, null), page.end)
        val merge = page.commits.first()
        assertEquals(2, merge.parentIds.size)
        assertEquals(listOf(VcsChangedFile("side.txt", null, 'A', 1, 0)), commitFiles(merge.id, merge.parentIds.first()))
    }

    @Test
    fun `pages a commit list where the previous page ended`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        repeat(5) { commit(work, "feature $it") }
        val query = since(base)

        val first = log(query, limit = 2)
        val second = log(query, skip = 2, limit = 2)
        val last = log(query, skip = 4, limit = 2)

        assertEquals(listOf("feature 4", "feature 3"), first.subjects)
        assertEquals(2, first.nextSkip)
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.LIMIT, 2), first.end)
        assertEquals(listOf("feature 2", "feature 1"), second.subjects)
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.LIMIT, 4), second.end)
        assertEquals(listOf("feature 0"), last.subjects)
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.COMPLETE, null), last.end)
        // A page that reaches the end completes the list, so no empty page is left to load.
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.COMPLETE, null), log(query, skip = 3, limit = 2).end)
    }

    @Test
    fun `lists commits only between commit ids`() = runBlocking {
        val page = log(VcsLogQuery(work, "--all", null, null))

        assertTrue(page.commits.isEmpty())
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.UNAVAILABLE, null), page.end)
    }

    @Test
    fun `limits commits and their files to a folder`() = runBlocking {
        work.resolve("docs").createDirectories()
        work.resolve("src").createDirectories()
        commit(work, "docs", "docs/a.md")
        commit(work, "src", "src/b.kt")
        write(work, "src/c.kt", "c\n")
        commit(work, "both", "docs/c.md")

        val docs = log(since(base, folder = "docs"))

        assertEquals(listOf("both", "docs"), docs.subjects)
        assertTrue(docs.commits.all { it.path == "docs" })
        val both = docs.commits.first()
        assertEquals(listOf("docs/c.md"), commitFiles(both.id, both.parentIds.first(), folder = "docs").map { it.path })
        assertEquals(listOf("docs/c.md", "src/c.kt"), commitFiles(both.id, both.parentIds.first()).map { it.path })
    }

    @Test
    fun `lists the whole history of HEAD, or of a folder whose name is not a pattern`() = runBlocking {
        // As a glob, d[x] would match the file dx too.
        commit(work, "dx file", "dx")
        work.resolve("d[x]").createDirectories()
        commit(work, "brackets", "d[x]/b.txt")
        commit(work, "other", "other.txt")
        val head = head(work)

        val all = log(VcsLogQuery(work, head, exclude = null, folder = null))
        val folder = log(VcsLogQuery(work, head, exclude = null, folder = "d[x]"))

        assertEquals(listOf("other", "brackets", "dx file", "initial"), all.subjects)
        assertEquals(base, all.commits.last().id)
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.COMPLETE, null), all.end)
        assertEquals(listOf("brackets"), folder.subjects)
        assertEquals(VcsLogEvent.End(VcsHistoryEnd.COMPLETE, null), folder.end)
        val brackets = folder.commits.single()
        assertEquals("d[x]", brackets.path)
        assertEquals(listOf("d[x]/b.txt"), commitFiles(brackets.id, brackets.parentIds.first(), folder = "d[x]").map { it.path })
    }

    @Test
    fun `lists the files a commit changed, with renames, deletions and binary files`() = runBlocking {
        write(work, "old-name.txt", "line 1\nline 2\nline 3\n")
        write(work, "gone.txt", "bye\n")
        commit(work, "setup", "edit.txt", "1\n2\n3\n")
        git(work, "mv", "old-name.txt", "new-name.txt")
        git(work, "rm", "-q", "gone.txt")
        work.resolve("image.bin").writeBytes(byteArrayOf(0, 1, 2, 0, 3))
        commit(work, "changes", "edit.txt", "1\nTWO\n3\n4\n")

        val files = commitFiles(head(work), git(work, "rev-parse", "HEAD~1").trim()).associateBy { it.path }

        assertEquals(setOf("new-name.txt", "gone.txt", "edit.txt", "image.bin"), files.keys)
        assertEquals(VcsChangedFile("new-name.txt", "old-name.txt", 'R', 0, 0), files["new-name.txt"])
        assertEquals(VcsChangedFile("gone.txt", null, 'D', 0, 1), files["gone.txt"])
        assertEquals(VcsChangedFile("edit.txt", null, 'M', 2, 1), files["edit.txt"])
        assertEquals(VcsChangedFile("image.bin", null, 'A', null, null), files["image.bin"])
        // The first commit has no parent: it is compared with nothing.
        assertEquals(
            listOf(VcsChangedFile("a.txt", null, 'A', 1, 0), VcsChangedFile("c0.txt", null, 'A', 1, 0)),
            commitFiles(base, null),
        )
    }

    @Test
    fun `lists the files of a range, and of the working tree when the new side is open`() = runBlocking {
        write(work, "old-name.txt", "line 1\nline 2\nline 3\n")
        commit(work, "setup", "edit.txt", "1\n2\n3\n")
        val from = VcsDiffSide.Commit(head(work))
        git(work, "mv", "old-name.txt", "new-name.txt")
        commit(work, "changes", "edit.txt", "1\nTWO\n3\n")
        val to = VcsDiffSide.Commit(head(work))
        write(work, "edit.txt", "1\nTWO\n3\nuncommitted\n")
        write(work, "untracked.txt", "new\n")
        // Only the timestamp changes: the working tree still matches the commit.
        work.resolve("a.txt").setLastModifiedTime(FileTime.fromMillis(System.currentTimeMillis() + 60_000))
        val renamed = VcsChangedFile("new-name.txt", "old-name.txt", 'R', 0, 0)

        assertEquals(mapOf("edit.txt" to VcsChangedFile("edit.txt", null, 'M', 1, 1), "new-name.txt" to renamed), rangeFiles(from, to))
        assertEquals(mapOf("edit.txt" to VcsChangedFile("edit.txt", null, 'M', 2, 1), "new-name.txt" to renamed), rangeFiles(from, VcsDiffSide.WorkingTree))
        provider().use { provider ->
            assertEquals(VcsRepoResult.Unavailable, provider.repository.rangeFiles(work, VcsDiffSide.Commit("main"), VcsDiffSide.WorkingTree))
            assertEquals(VcsRepoResult.Unavailable, provider.repository.rangeFiles(work, VcsDiffSide.WorkingTree, VcsDiffSide.Index))
        }
    }

    @Test
    fun `counts the staged and the unstaged lines apart, also before the first commit`() = runBlocking {
        write(work, "old-name.txt", "line 1\nline 2\nline 3\n")
        commit(work, "setup", "edit.txt", "1\n2\n3\n")
        val setup = VcsDiffSide.Commit(head(work))
        git(work, "mv", "old-name.txt", "new-name.txt")
        write(work, "edit.txt", "1\nTWO\n3\n")
        git(work, "add", "edit.txt")
        write(work, "edit.txt", "1\nTWO\n3\nunstaged\nlines\n")
        write(work, "untracked.txt", "new\n")

        assertEquals(
            mapOf("edit.txt" to VcsChangedFile("edit.txt", null, 'M', 1, 1), "new-name.txt" to VcsChangedFile("new-name.txt", "old-name.txt", 'R', 0, 0)),
            rangeFiles(setup, VcsDiffSide.Index),
        )
        assertEquals(mapOf("edit.txt" to VcsChangedFile("edit.txt", null, 'M', 2, 0)), rangeFiles(VcsDiffSide.Index, VcsDiffSide.WorkingTree))

        val empty = root.resolve("empty").createDirectories()
        git(empty, "init", "-q", "-b", "main")
        write(empty, "first.txt", "first\nsecond\n")
        git(empty, "add", "first.txt")
        write(empty, "first.txt", "first\n")

        assertEquals(mapOf("first.txt" to VcsChangedFile("first.txt", null, 'A', 2, 0)), rangeFiles(VcsDiffSide.Empty, VcsDiffSide.Index, repo = empty))
        assertEquals(mapOf("first.txt" to VcsChangedFile("first.txt", null, 'M', 0, 1)), rangeFiles(VcsDiffSide.Index, VcsDiffSide.WorkingTree, repo = empty))
    }

    @Test
    fun `shows a range patch for a rename, the working tree, and every file`() = runBlocking {
        write(work, "old-name.txt", "line 1\nline 2\nline 3\n")
        commit(work, "setup", "edit.txt", "1\n2\n3\n")
        val from = VcsDiffSide.Commit(head(work))
        git(work, "mv", "old-name.txt", "new-name.txt")
        write(work, "new-name.txt", "line 1\nline 2\nline 3\nline 4\n")
        commit(work, "changes", "edit.txt", "1\nTWO\n3\n")
        val to = VcsDiffSide.Commit(head(work))
        write(work, "edit.txt", "1\nTWO\n3\nuncommitted\n")

        val rename = rangePatch(from, to, listOf("old-name.txt", "new-name.txt")).text()
        assertTrue("rename from old-name.txt" in rename && "+line 4" in rename && "edit.txt" !in rename, rename)
        val committed = rangePatch(from, to, listOf("edit.txt")).text()
        assertTrue("+TWO" in committed && "uncommitted" !in committed, committed)
        assertTrue("+uncommitted" in rangePatch(from, VcsDiffSide.WorkingTree, listOf("edit.txt")).text())
        val everything = rangePatch(from, to, emptyList()).text()
        assertTrue("+TWO" in everything && "rename to new-name.txt" in everything, everything)
        // Git cannot compare the working tree with a commit this way round, and a branch name is not an object id.
        assertEquals(VcsCommitPatch.Unavailable, rangePatch(VcsDiffSide.WorkingTree, to, emptyList()))
        assertEquals(VcsCommitPatch.Unavailable, rangePatch(VcsDiffSide.Commit("main"), to, emptyList()))
    }

    @Test
    fun `shows the staged and the unstaged changes, also before the first commit`() = runBlocking {
        val head = VcsDiffSide.Commit(head(work))
        write(work, "a.txt", "staged\n")
        git(work, "add", "a.txt")
        write(work, "a.txt", "staged, then changed again\n")

        val staged = rangePatch(head, VcsDiffSide.Index, listOf("a.txt")).text()
        assertTrue("-one" in staged && "+staged" in staged && "changed again" !in staged, staged)
        val unstaged = rangePatch(VcsDiffSide.Index, VcsDiffSide.WorkingTree, listOf("a.txt")).text()
        assertTrue("-staged" in unstaged && "+staged, then changed again" in unstaged && "-one" !in unstaged, unstaged)
        assertEquals(VcsCommitPatch.Unavailable, rangePatch(VcsDiffSide.WorkingTree, VcsDiffSide.Index, emptyList()))
        assertEquals(VcsCommitPatch.Unavailable, rangePatch(VcsDiffSide.Index, head, emptyList()))

        val empty = root.resolve("empty").createDirectories()
        git(empty, "init", "-q", "-b", "main")
        write(empty, "first.txt", "first\n")
        git(empty, "add", "first.txt")
        write(empty, "first.txt", "first, then changed\n")

        assertEquals(listOf(VcsWorktreeEntry("first.txt", null, 'A', 'M', VcsFileStatus.ADDED)), worktreeStatus(empty))
        val first = rangePatch(VcsDiffSide.Empty, VcsDiffSide.Index, listOf("first.txt"), repo = empty).text()
        assertTrue("new file mode" in first && "+first" in first && "then changed" !in first, first)
        val firstUnstaged = rangePatch(VcsDiffSide.Index, VcsDiffSide.WorkingTree, listOf("first.txt"), repo = empty).text()
        assertTrue("+first, then changed" in firstUnstaged, firstUnstaged)
    }

    @Test
    fun `shows a conflict before the first commit against the empty tree, in SHA-1 and SHA-256 repositories`() = runBlocking {
        for (format in listOf("sha1", "sha256")) {
            val repo = root.resolve(format).createDirectories()
            git(repo, "init", "-q", "-b", "main", "--object-format=$format")
            commit(repo, "base", file = "f.txt")
            commit(repo, "theirs", file = "f.txt")
            val theirs = head(repo)
            // An orphan branch keeps the index; picking a commit into it without committing leaves the conflict.
            git(repo, "checkout", "-q", "--orphan", "fresh")
            write(repo, "f.txt", "ours\n")
            git(repo, "add", "f.txt")
            git(repo, "cherry-pick", "-n", theirs, env = identity(), allowFailure = true)

            assertEquals(listOf(VcsWorktreeEntry("f.txt", null, 'U', 'U', VcsFileStatus.CONFLICTED)), worktreeStatus(repo), format)
            val patch = rangePatch(VcsDiffSide.Empty, VcsDiffSide.WorkingTree, listOf("f.txt"), repo = repo).text()
            assertTrue("new file mode" in patch && "+<<<<<<<" in patch && "+ours" in patch && "+theirs" in patch, "$format: $patch")
        }
    }

    @Test
    fun `cuts a long range patch and reports the full totals`() = runBlocking {
        val from = VcsDiffSide.Commit(head(work))
        commit(work, "long", "long.txt", (1..500).joinToString("\n", postfix = "\n") { "line $it" })

        val patch = assertIs<VcsCommitPatch.Text>(rangePatch(from, VcsDiffSide.Commit(head(work)), emptyList(), GitDiffConfig(maxPatchLines = 50)))

        assertTrue(patch.isTruncated)
        assertTrue("+line 499" !in patch.patch, patch.patch)
        assertEquals(500, patch.added)
        assertEquals(0, patch.removed)
    }

    @Test
    fun `fetch brings new remote commits and prunes deleted remote branches`() = runBlocking {
        git(work, "push", "-q", "origin", "main:old")
        pushToMainFromOtherClone()
        git(root.resolve("other"), "push", "-q", "origin", "--delete", "old")
        assertEquals(0, summary().behindUpstream)

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val done = assertIs<VcsWriteResult.Done>(provider().use { it.repository.fetch(work, output::add) })

        assertTrue(output.any { "-> origin/main" in it.text && !it.isRedrawn }, output.toString())
        val summary = summary()
        assertEquals(1, summary.behindUpstream)
        assertNotNull(summary.lastFetchMillis)
        assertFalse("origin/old" in git(work, "branch", "-r"))
        val message = assertNotNull(done.message)
        assertTrue("-> origin/main" in message && "%" !in message && "Total" !in message, message)
    }

    @Test
    fun `fetch from a missing remote fails with git's message and the terminal command`() = runBlocking {
        git(work, "remote", "set-url", "origin", root.resolve("missing.git").toString())

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val failed = assertIs<VcsWriteResult.Failed>(provider().use { it.repository.fetch(work, output::add) })

        assertEquals("git fetch --prune --no-recurse-submodules", failed.terminalCommand)
        assertTrue("does not appear to be a git repository" in failed.message, failed.message)
        assertTrue(output.any { "does not appear to be a git repository" in it.text }, output.toString())
        assertNull(failed.stopReason)
    }

    @Test
    fun `fetch after the provider closed is unavailable and runs no git`() = runBlocking {
        pushToMainFromOtherClone()
        val closed = provider().apply { close() }

        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), closed.repository.fetch(work))
        assertEquals(0, summary().behindUpstream)
    }

    @Test
    fun `fetch and push run ssh in batch mode unless the user chose an ssh command`() {
        assumeTrue(git(work, "config", "--get", "core.sshCommand", allowFailure = true).isBlank(), "core.sshCommand is set outside the test")
        val runner = GitCommandRunner(5_000, isInteractive = true)
        fun environment(vararg variables: Pair<String, String>) = GitRepoWriter(runner, Dispatchers.IO, { false }, mapOf(*variables)::get).remoteEnvironment(work)

        assertEquals(mapOf("GIT_SSH_COMMAND" to "ssh -o BatchMode=yes"), environment())
        assertEquals(emptyMap(), environment("GIT_SSH_COMMAND" to "ssh -i key"))
        assertEquals(emptyMap(), environment("GIT_SSH" to "plink"))
        git(work, "config", "core.sshCommand", "ssh -i key")
        assertEquals(emptyMap(), environment())
    }

    @Test
    fun `push sends the new commits to the upstream`() = runBlocking {
        git(work, "config", "push.default", "simple")
        commit(work, "local work", "l.txt")

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val done = assertIs<VcsWriteResult.Done>(provider().use { it.repository.push(work, onOutput = output::add) })

        assertEquals(head(work), remoteHead("main"))
        assertEquals(0, summary().aheadOfUpstream)
        assertTrue(output.any { "main -> main" in it.text }, output.toString())
        val message = assertNotNull(done.message)
        assertTrue("main -> main" in message && "%" !in message, message)
    }

    @Test
    fun `push of a branch without an upstream publishes it on origin and tracks it`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature work", "f.txt")

        assertIs<VcsWriteResult.Done>(provider().use { it.repository.push(work) })

        assertEquals(head(work), remoteHead("feature"))
        assertEquals("origin/feature", summary().upstream?.shortName)
    }

    @Test
    fun `push that the remote rejects fails with git's message and the terminal command`() = runBlocking {
        git(work, "config", "push.default", "simple")
        pushToMainFromOtherClone()
        commit(work, "diverged", "d.txt")

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val failed = assertIs<VcsWriteResult.Failed>(provider().use { it.repository.push(work, onOutput = output::add) })

        assertEquals("git push", failed.terminalCommand)
        assertTrue("rejected" in failed.message, failed.message)
        assertTrue(output.any { "rejected" in it.text }, output.toString())
        assertNull(failed.stopReason)
    }

    @Test
    fun `push without an upstream to a missing origin gives the command that sets the upstream`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        git(work, "remote", "set-url", "origin", root.resolve("missing.git").toString())

        val failed = assertIs<VcsWriteResult.Failed>(provider().use { it.repository.push(work) })

        assertEquals("git push --set-upstream origin HEAD", failed.terminalCommand)
        assertTrue("does not appear to be a git repository" in failed.message, failed.message)
    }

    @Test
    fun `pull fast-forward only brings the upstream's commits`() = runBlocking {
        pushToMainFromOtherClone()

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        assertIs<VcsWriteResult.Done>(pull(VcsPullMode.FAST_FORWARD_ONLY, output::add))

        assertEquals(remoteHead("main"), head(work))
        assertTrue(work.resolve("u.txt").exists())
        assertTrue(output.any { "u.txt" in it.text }, output.toString())
    }

    @Test
    fun `pull fast-forward only on diverged branches fails with the terminal command and changes nothing`() = runBlocking {
        pushToMainFromOtherClone()
        commit(work, "local work", "l.txt")
        val local = head(work)

        val failed = assertIs<VcsWriteResult.Failed>(pull(VcsPullMode.FAST_FORWARD_ONLY))

        assertEquals("git pull --no-recurse-submodules --no-rebase --ff-only", failed.terminalCommand)
        assertTrue("fast-forward" in failed.message, failed.message)
        assertEquals(local, head(work))
        assertNull(summary().operation)
    }

    @Test
    fun `pull merge makes a merge commit without an editor, whatever pull ff says`() = runBlocking {
        setIdentity()
        git(work, "config", "core.editor", "false")
        git(work, "config", "pull.ff", "only")
        pushToMainFromOtherClone()
        commit(work, "local work", "l.txt")
        val local = head(work)

        assertIs<VcsWriteResult.Done>(pull(VcsPullMode.MERGE))

        val parents = git(work, "rev-list", "--parents", "-n", "1", "HEAD").trim().split(" ").drop(1)
        assertEquals(listOf(local, remoteHead("main")), parents)
        assertNull(summary().operation)
    }

    @Test
    fun `pull merge that conflicts leaves the merge in progress`() = runBlocking {
        setIdentity()
        pushToMainFromOtherClone("a.txt", "theirs\n")
        commit(work, "ours", "a.txt", "ours\n")

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val failed = assertIs<VcsWriteResult.Failed>(pull(VcsPullMode.MERGE, output::add))

        assertEquals("git pull --no-recurse-submodules --no-rebase --ff --no-edit", failed.terminalCommand)
        assertTrue(output.any { "CONFLICT" in it.text }, output.toString())
        assertEquals(VcsRepoOperation.MERGE, summary().operation)
    }

    @Test
    fun `pull rebase moves the branch's own commits on top of the upstream's`() = runBlocking {
        setIdentity()
        pushToMainFromOtherClone()
        commit(work, "local work", "l.txt")

        assertIs<VcsWriteResult.Done>(pull(VcsPullMode.REBASE))

        assertEquals(remoteHead("main"), git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("local work", git(work, "log", "-1", "--format=%s").trim())
        val summary = summary()
        assertEquals(1, summary.aheadOfUpstream)
        assertEquals(0, summary.behindUpstream)
    }

    @Test
    fun `pull mode is what a plain git pull would do`() = runBlocking {
        listOf("pull.ff", "pull.rebase", "branch.main.rebase").forEach { key ->
            assumeTrue(git(work, "config", "--get", key, allowFailure = true).isBlank(), "$key is set outside the test")
        }
        assertNull(pullMode())

        git(work, "config", "pull.ff", "true")
        assertEquals(VcsPullMode.MERGE, pullMode())
        git(work, "config", "pull.rebase", "merges")
        assertEquals(VcsPullMode.REBASE, pullMode())
        git(work, "config", "branch.main.rebase", "false")
        assertEquals(VcsPullMode.MERGE, pullMode())
        git(work, "config", "pull.ff", "only")
        assertEquals(VcsPullMode.FAST_FORWARD_ONLY, pullMode())
    }

    @Test
    fun `pull rebase with autostash keeps the uncommitted changes`() = runBlocking {
        setIdentity()
        pushToMainFromOtherClone()
        commit(work, "local work", "l.txt")
        write(work, "a.txt", "dirty\n")

        assertIs<VcsWriteResult.Failed>(pull(VcsPullMode.REBASE))
        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val done = pull(VcsPullMode.REBASE, output::add, autostash = true)

        assertIs<VcsWriteResult.Done>(done, output.toString())
        assertEquals(remoteHead("main"), git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("dirty\n", work.resolve("a.txt").readText())
        assertEquals(emptyList(), stashes())
    }

    @Test
    fun `rebase moves the current branch onto a commit and keeps the uncommitted changes`() = runBlocking {
        setIdentity()
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature work", "f.txt")
        git(work, "switch", "-q", "main")
        commit(work, "main work", "m.txt")
        val main = head(work)
        git(work, "switch", "-q", "feature")
        write(work, "a.txt", "dirty\n")

        assertIs<VcsWriteResult.Done>(rebase(main))

        assertEquals(main, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("feature work", git(work, "log", "-1", "--format=%s").trim())
        assertEquals("dirty\n", work.resolve("a.txt").readText())
        assertEquals(emptyList(), stashes())
        assertNull(summary().operation)
    }

    @Test
    fun `rebase of another branch checks it out first and brings the uncommitted changes`() = runBlocking {
        setIdentity()
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature work", "f.txt")
        git(work, "switch", "-q", "main")
        commit(work, "main work", "m.txt")
        val main = head(work)
        write(work, "a.txt", "dirty\n")

        assertIs<VcsWriteResult.Done>(rebase(main, "feature"))

        assertEquals("feature", summary().branch)
        assertEquals(main, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("dirty\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `rebase onto a commit already in the branch changes nothing`() = runBlocking {
        setIdentity()
        commit(work, "main work", "m.txt")
        val before = head(work)

        assertIs<VcsWriteResult.Done>(rebase(base))

        assertEquals(before, head(work))
    }

    @Test
    fun `rebase runs only for a commit id and an existing local branch`() = runBlocking {
        assertEquals(VcsWriteBlock.INVALID_NAME, assertIs<VcsWriteResult.Blocked>(rebase(base, "missing")).reason)
        assertEquals(VcsWriteBlock.INVALID_NAME, assertIs<VcsWriteResult.Blocked>(rebase(base, "-x")).reason)
        assertEquals(VcsWriteBlock.INVALID_NAME, assertIs<VcsWriteResult.Blocked>(rebase(base, "@{-1}")).reason)
        assertEquals(VcsWriteBlock.UNAVAILABLE, assertIs<VcsWriteResult.Blocked>(rebase("main")).reason)
    }

    @Test
    fun `rebase that conflicts stops with its progress, and mark resolved and continue finish it`() = runBlocking {
        val main = conflictingFeature()
        write(work, "f2.txt", "dirty\n")

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val failed = assertIs<VcsWriteResult.Failed>(rebase(main, onOutput = output::add))

        assertEquals("git rebase --autostash $main", failed.terminalCommand)
        assertTrue(output.any { "CONFLICT" in it.text }, output.toString())
        val stopped = summary()
        assertEquals(VcsRepoOperation.REBASE, stopped.operation)
        val progress = assertNotNull(stopped.rebase)
        assertEquals(1, progress.step)
        assertEquals(2, progress.total)
        assertEquals("feature", progress.branch)
        assertEquals("feature change", progress.subject)
        assertNotNull(progress.stoppedOid)
        assertTrue(progress.hasAutostash)
        assertTrue("UU a.txt" in statusLines(), statusLines().toString())

        write(work, "a.txt", "resolved\n")
        assertIs<VcsWriteResult.Done>(markResolved("a.txt"))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.CONTINUE))

        val done = summary()
        assertNull(done.operation)
        assertNull(done.rebase)
        assertEquals(main, git(work, "rev-parse", "HEAD~2").trim())
        assertEquals(listOf("second change", "feature change"), git(work, "log", "-2", "--format=%s").lines().filter(String::isNotBlank))
        assertEquals("resolved\n", work.resolve("a.txt").readText())
        assertEquals("dirty\n", work.resolve("f2.txt").readText())
    }

    @Test
    fun `skip leaves the stopped commit out`() = runBlocking {
        val main = conflictingFeature()
        assertIs<VcsWriteResult.Failed>(rebase(main))

        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.SKIP))

        assertNull(summary().operation)
        assertEquals(main, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("second change", git(work, "log", "-1", "--format=%s").trim())
    }

    @Test
    fun `abort puts the branch back`() = runBlocking {
        val main = conflictingFeature()
        val before = head(work)
        assertIs<VcsWriteResult.Failed>(rebase(main))

        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.ABORT))

        assertNull(summary().operation)
        assertEquals(before, head(work))
        assertEquals("feature", summary().branch)
    }

    @Test
    fun `uncommitted changes that do not apply after the rebase stay in the stash list`() = runBlocking {
        setIdentity()
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature work", "f.txt")
        git(work, "switch", "-q", "main")
        commit(work, "main change", "a.txt", "main\n")
        val main = head(work)
        git(work, "switch", "-q", "feature")
        write(work, "a.txt", "dirty\n")

        assertIs<VcsWriteResult.Done>(rebase(main))

        assertEquals(main, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals(1, summary().stashCount)
        assertTrue("UU a.txt" in statusLines(), statusLines().toString())
    }

    @Test
    fun `merge continue commits the resolved merge, abort puts it back, and a merge has no skip`() = runBlocking {
        setIdentity()
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature change", "a.txt", "feature\n")
        git(work, "switch", "-q", "main")
        commit(work, "main change", "a.txt", "main\n")
        val before = head(work)
        git(work, "merge", "feature", allowFailure = true)
        assertEquals(VcsRepoOperation.MERGE, summary().operation)

        assertEquals(VcsWriteBlock.NO_OPERATION, assertIs<VcsWriteResult.Blocked>(operationStep(VcsOperationStep.SKIP)).reason)
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.ABORT))
        assertNull(summary().operation)
        assertEquals(before, head(work))

        git(work, "merge", "feature", allowFailure = true)
        write(work, "a.txt", "both\n")
        assertIs<VcsWriteResult.Done>(markResolved("a.txt"))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.CONTINUE))

        assertNull(summary().operation)
        assertEquals(git(work, "rev-parse", "feature").trim(), git(work, "rev-parse", "HEAD^2").trim())
        val subject = git(work, "log", "-1", "--format=%s").trim()
        assertTrue(subject.startsWith("Merge branch 'feature'"), subject)
    }

    @Test
    fun `an operation step without a rebase or merge in progress does not run git`() = runBlocking {
        assertEquals(VcsWriteBlock.NO_OPERATION, assertIs<VcsWriteResult.Blocked>(operationStep(VcsOperationStep.CONTINUE)).reason)
    }

    @Test
    fun `cherry-pick makes a new commit with the message and no origin line`() = runBlocking {
        val picked = cherryPickSource()
        val before = head(work)

        assertIs<VcsWriteResult.Done>(cherryPick(picked))

        assertNotEquals(picked, head(work))
        assertEquals(before, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("second change", git(work, "log", "-1", "--format=%s").trim())
        assertFalse("cherry picked from" in git(work, "log", "-1", "--format=%B"))
        assertEquals("f2\n", work.resolve("f2.txt").readText())
        assertNull(summary().operation)
    }

    @Test
    fun `cherry-pick with record origin adds the cherry picked from line`() = runBlocking {
        val picked = cherryPickSource()

        val result = cherryPick(picked, recordOrigin = true)

        assertIs<VcsWriteResult.Done>(result)
        assertTrue("(cherry picked from commit $picked)" in git(work, "log", "-1", "--format=%B"))
    }

    @Test
    fun `cherry-pick without a commit stages the changes and ignores record origin`() = runBlocking {
        val picked = cherryPickSource()
        val before = head(work)

        assertIs<VcsWriteResult.Done>(cherryPick(picked, recordOrigin = true, noCommit = true))

        assertEquals(before, head(work))
        assertEquals(listOf("A  f2.txt"), statusLines())
        assertNull(summary().operation)
    }

    @Test
    fun `cherry-pick that conflicts stops in progress, and continue commits it`() = runBlocking {
        val picked = conflictingPick()
        val before = head(work)

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val failed = assertIs<VcsWriteResult.Failed>(cherryPick(picked, onOutput = output::add))

        assertEquals("git cherry-pick $picked", failed.terminalCommand)
        assertTrue(output.any { "CONFLICT" in it.text }, output.toString())
        assertEquals(VcsRepoOperation.CHERRY_PICK, summary().operation)
        assertTrue("UU a.txt" in statusLines(), statusLines().toString())

        write(work, "a.txt", "resolved\n")
        assertIs<VcsWriteResult.Done>(markResolved("a.txt"))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.CONTINUE))

        assertNull(summary().operation)
        assertEquals(before, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("feature change", git(work, "log", "-1", "--format=%s").trim())
        assertEquals("resolved\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `cherry-pick that conflicts can be aborted or skipped`() = runBlocking {
        val picked = conflictingPick()
        val before = head(work)

        assertIs<VcsWriteResult.Failed>(cherryPick(picked))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.ABORT))
        assertNull(summary().operation)
        assertEquals(before, head(work))
        assertEquals(emptyList(), statusLines())

        assertIs<VcsWriteResult.Failed>(cherryPick(picked))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.SKIP))
        assertNull(summary().operation)
        assertEquals(before, head(work))
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `cherry-pick of a commit the branch already has stops, and skip leaves nothing in progress`() = runBlocking {
        val picked = cherryPickSource()
        assertIs<VcsWriteResult.Done>(cherryPick(picked))
        val before = head(work)

        assertIs<VcsWriteResult.Failed>(cherryPick(picked))
        assertEquals(VcsRepoOperation.CHERRY_PICK, summary().operation)
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.SKIP))

        assertNull(summary().operation)
        assertEquals(before, head(work))
    }

    @Test
    fun `cherry-pick refuses a merge commit and changes nothing`() = runBlocking {
        setIdentity()
        git(work, "switch", "-q", "-c", "side")
        commit(work, "side change", "side.txt")
        git(work, "switch", "-q", "main")
        commit(work, "main change", "m.txt")
        git(work, "merge", "-q", "--no-ff", "-m", "merge side", "side", env = identity())
        val merge = head(work)
        git(work, "switch", "-q", "-c", "other", "HEAD~1")
        val before = head(work)

        assertIs<VcsWriteResult.Failed>(cherryPick(merge))

        assertEquals(before, head(work))
        assertNull(summary().operation)
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `cherry-pick that would overwrite an uncommitted change is refused and keeps the change`() = runBlocking {
        val picked = conflictingPick()
        val before = head(work)
        write(work, "a.txt", "dirty\n")

        assertIs<VcsWriteResult.Failed>(cherryPick(picked))

        assertEquals(before, head(work))
        assertNull(summary().operation)
        assertEquals("dirty\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `cherry-pick of something that is not an object id does not run git`() = runBlocking {
        assertEquals(VcsWriteBlock.UNAVAILABLE, assertIs<VcsWriteResult.Blocked>(cherryPick("feature")).reason)
        assertEquals(VcsWriteBlock.UNAVAILABLE, assertIs<VcsWriteResult.Blocked>(cherryPick("--abort")).reason)
    }

    @Test
    fun `revert makes a commit that undoes the changes, with the message and the commit's id`() = runBlocking {
        val target = revertTarget()
        val before = head(work)

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        assertIs<VcsWriteResult.Done>(revert(target, onOutput = output::add))

        assertEquals(before, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("Revert \"add f2\"", git(work, "log", "-1", "--format=%s").trim())
        assertTrue("This reverts commit $target." in git(work, "log", "-1", "--format=%B"))
        assertFalse(work.resolve("f2.txt").exists())
        assertNull(summary().operation)
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `revert without a commit stages the changes and leaves nothing in progress`() = runBlocking {
        val target = revertTarget()
        val before = head(work)

        assertIs<VcsWriteResult.Done>(revert(target, noCommit = true))

        assertEquals(before, head(work))
        assertEquals(listOf("D  f2.txt"), statusLines())
        assertNull(summary().operation)
        assertFalse(work.resolve(".git/REVERT_HEAD").exists())
    }

    @Test
    fun `revert that conflicts stops in progress, and continue commits it`() = runBlocking {
        val target = conflictingRevert()
        val before = head(work)

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val failed = assertIs<VcsWriteResult.Failed>(revert(target, onOutput = output::add))

        assertTrue(failed.terminalCommand.orEmpty().let { it.startsWith("git revert --no-edit ") && target in it }, failed.terminalCommand)
        assertTrue(output.any { "CONFLICT" in it.text }, output.toString())
        assertEquals(VcsRepoOperation.REVERT, summary().operation)
        assertTrue("UU a.txt" in statusLines(), statusLines().toString())

        write(work, "a.txt", "resolved\n")
        assertIs<VcsWriteResult.Done>(markResolved("a.txt"))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.CONTINUE))

        assertNull(summary().operation)
        assertEquals(before, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("Revert \"change a\"", git(work, "log", "-1", "--format=%s").trim())
        assertEquals("resolved\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `revert that conflicts can be aborted or skipped`() = runBlocking {
        val target = conflictingRevert()
        val before = head(work)

        assertIs<VcsWriteResult.Failed>(revert(target))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.ABORT))
        assertNull(summary().operation)
        assertEquals(before, head(work))
        assertEquals(emptyList(), statusLines())

        assertIs<VcsWriteResult.Failed>(revert(target))
        assertIs<VcsWriteResult.Done>(operationStep(VcsOperationStep.SKIP))
        assertNull(summary().operation)
        assertEquals(before, head(work))
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `revert without a commit that conflicts leaves the conflicts and nothing in progress`() = runBlocking {
        val target = conflictingRevert()
        val before = head(work)

        val failed = assertIs<VcsWriteResult.Failed>(revert(target, noCommit = true))

        assertTrue(failed.terminalCommand.orEmpty().let { it.startsWith("git revert --no-commit ") && target in it }, failed.terminalCommand)
        assertEquals(before, head(work))
        assertNull(summary().operation)
        assertTrue("UU a.txt" in statusLines(), statusLines().toString())
    }

    @Test
    fun `revert of a commit that is undone already fails and leaves nothing in progress`() = runBlocking {
        val target = revertTarget()
        assertIs<VcsWriteResult.Done>(revert(target))
        val before = head(work)

        assertIs<VcsWriteResult.Failed>(revert(target))

        assertEquals(before, head(work))
        assertNull(summary().operation)
    }

    @Test
    fun `revert refuses a merge commit and changes nothing`() = runBlocking {
        setIdentity()
        git(work, "switch", "-q", "-c", "side")
        commit(work, "side change", "side.txt")
        git(work, "switch", "-q", "main")
        commit(work, "main change", "m.txt")
        git(work, "merge", "-q", "--no-ff", "-m", "merge side", "side", env = identity())
        val merge = head(work)

        assertIs<VcsWriteResult.Failed>(revert(merge))

        assertEquals(merge, head(work))
        assertNull(summary().operation)
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `revert that would overwrite an uncommitted change is refused and keeps the change`() = runBlocking {
        val target = conflictingRevert()
        val before = head(work)
        write(work, "a.txt", "dirty\n")

        assertIs<VcsWriteResult.Failed>(revert(target))

        assertEquals(before, head(work))
        assertNull(summary().operation)
        assertEquals("dirty\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `revert of something that is not an object id does not run git`() = runBlocking {
        assertEquals(VcsWriteBlock.UNAVAILABLE, assertIs<VcsWriteResult.Blocked>(revert("main")).reason)
        assertEquals(VcsWriteBlock.UNAVAILABLE, assertIs<VcsWriteResult.Blocked>(revert("--abort")).reason)
    }

    @Test
    fun `soft reset moves the branch and keeps the commits' changes staged`() = runBlocking {
        val tip = resetScenario()

        assertIs<VcsWriteResult.Done>(reset(base, VcsResetMode.SOFT))

        assertEquals(base, head(work))
        assertEquals("main", git(work, "branch", "--show-current").trim())
        assertEquals(listOf("A  f2.txt", "M  a.txt"), statusLines())
        assertEquals("two\n", work.resolve("a.txt").readText())
        assertEquals(tip, git(work, "rev-parse", "ORIG_HEAD").trim())
    }

    @Test
    fun `mixed reset keeps the commits' changes in the working tree, unstaged`() = runBlocking {
        resetScenario()

        assertIs<VcsWriteResult.Done>(reset(base, VcsResetMode.MIXED))

        assertEquals(base, head(work))
        assertEquals(listOf(" M a.txt", "?? f2.txt"), statusLines())
        assertEquals("two\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `hard reset discards tracked changes and leaves untracked files, and the old tip stays reachable`() = runBlocking {
        val tip = resetScenario()
        write(work, "a.txt", "dirty\n")
        write(work, "untracked.txt", "keep\n")

        assertIs<VcsWriteResult.Done>(reset(base, VcsResetMode.HARD))

        assertEquals(base, head(work))
        assertEquals(listOf("?? untracked.txt"), statusLines())
        assertEquals("one\n", work.resolve("a.txt").readText())
        assertFalse(work.resolve("f2.txt").exists())
        assertEquals(tip, git(work, "rev-parse", "ORIG_HEAD").trim())

        assertIs<VcsWriteResult.Done>(reset(tip, VcsResetMode.HARD))

        assertEquals(tip, head(work))
        assertEquals("two\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `reset to something that is not an object id does not run git`() = runBlocking {
        val tip = resetScenario()

        assertEquals(VcsWriteBlock.UNAVAILABLE, assertIs<VcsWriteResult.Blocked>(reset("main", VcsResetMode.HARD)).reason)
        assertEquals(VcsWriteBlock.UNAVAILABLE, assertIs<VcsWriteResult.Blocked>(reset("--hard", VcsResetMode.SOFT)).reason)
        assertEquals(tip, head(work))
    }

    @Test
    fun `mark resolved records a deleted file`() = runBlocking {
        setIdentity()
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature change", "a.txt", "feature\n")
        git(work, "switch", "-q", "main")
        git(work, "rm", "-q", "a.txt")
        git(work, "commit", "-q", "-m", "delete", env = identity())
        git(work, "merge", "feature", allowFailure = true)
        assertTrue("DU a.txt" in statusLines(), statusLines().toString())

        work.resolve("a.txt").deleteExisting()
        assertIs<VcsWriteResult.Done>(markResolved("a.txt"))

        assertEquals("", git(work, "ls-files", "--unmerged"))
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `discard puts a file with staged and unstaged edits back as it is in HEAD`() = runBlocking {
        write(work, "a.txt", "staged\n")
        git(work, "add", "a.txt")
        write(work, "a.txt", "staged and unstaged\n")
        assertEquals(listOf("MM a.txt"), statusLines())

        assertIs<VcsWriteResult.Done>(discard("a.txt"))

        assertEquals("one\n", work.resolve("a.txt").readText())
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `discard of both paths undoes a staged rename and deletes the new name`() = runBlocking {
        git(work, "mv", "a.txt", "b.txt")
        write(work, "b.txt", "renamed and edited\n")
        assertTrue(statusLines().any { it.startsWith("R") }, statusLines().toString())

        assertIs<VcsWriteResult.Done>(discard("a.txt", "b.txt"))

        assertEquals("one\n", work.resolve("a.txt").readText())
        assertFalse(work.resolve("b.txt").exists())
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `discard brings back a deleted file and takes the path literally`() = runBlocking {
        commit(work, "glob names", "[x].txt", "bracket\n")
        write(work, "x.txt", "x\n")
        git(work, "add", "x.txt")
        git(work, "commit", "-q", "-m", "x", env = identity())
        work.resolve("[x].txt").deleteExisting()
        write(work, "x.txt", "edited\n")

        assertIs<VcsWriteResult.Done>(discard("[x].txt"))

        assertEquals("bracket\n", work.resolve("[x].txt").readText())
        assertEquals(listOf(" M x.txt"), statusLines())
    }

    @Test
    fun `remove deletes an untracked file and an untracked folder with its contents`() = runBlocking {
        write(work, "notes.txt", "notes\n")
        work.resolve("build/out").createDirectories()
        write(work, "build/out/app.bin", "bin\n")

        assertIs<VcsWriteResult.Done>(remove("notes.txt"))
        assertIs<VcsWriteResult.Done>(remove("build"))

        assertFalse(work.resolve("notes.txt").exists())
        assertFalse(work.resolve("build").exists())
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `remove drops a staged new file from the index, and leaves a tracked file's deletion unstaged`() = runBlocking {
        write(work, "new.txt", "new\n")
        git(work, "add", "new.txt")

        assertIs<VcsWriteResult.Done>(remove("new.txt"))
        assertIs<VcsWriteResult.Done>(remove("a.txt"))

        assertFalse(work.resolve("new.txt").exists())
        assertEquals(listOf(" D a.txt"), statusLines())
    }

    @Test
    fun `remove takes a staged new file that is already gone, and the new name of a rename, out of the index`() = runBlocking {
        write(work, "new.txt", "new\n")
        git(work, "add", "new.txt")
        work.resolve("new.txt").deleteExisting()
        assertEquals(listOf("AD new.txt"), statusLines())

        assertIs<VcsWriteResult.Done>(remove("new.txt"))
        assertEquals(emptyList(), statusLines())

        git(work, "mv", "a.txt", "b.txt")
        assertIs<VcsWriteResult.Done>(remove("b.txt"))

        assertFalse(work.resolve("b.txt").exists())
        assertEquals(listOf("D  a.txt"), statusLines())
    }

    @Test
    fun `remove deletes a symbolic link to a folder and keeps what it points to`() = runBlocking {
        val outside = root.resolve("outside").createDirectories()
        write(outside, "keep.txt", "keep\n")
        val link = runCatching { Files.createSymbolicLink(work.resolve("link"), outside) }.getOrNull()
        assumeTrue(link != null, "symbolic links not supported")

        assertIs<VcsWriteResult.Done>(remove("link"))

        assertFalse(Files.exists(work.resolve("link"), LinkOption.NOFOLLOW_LINKS))
        assertEquals("keep\n", outside.resolve("keep.txt").readText())
    }

    @Test
    fun `remove refuses a path outside the repository and the repository itself`() = runBlocking {
        write(root, "sibling.txt", "sibling\n")

        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), remove("../sibling.txt"))
        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), remove("."))
        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), remove(".git"))

        assertTrue(root.resolve("sibling.txt").exists())
        assertTrue(work.resolve(".git").exists())
    }

    @Test
    fun `force push replaces a rewritten branch, which a plain push cannot`() = runBlocking {
        git(work, "config", "push.default", "simple")
        commit(work, "local work", "l.txt")
        git(work, "push", "-q", env = identity())
        git(work, "commit", "-q", "--amend", "-m", "amended", env = identity())

        assertIs<VcsWriteResult.Failed>(provider().use { it.repository.push(work) })
        assertIs<VcsWriteResult.Done>(provider().use { it.repository.push(work, force = true) })

        assertEquals(head(work), remoteHead("main"))
    }

    @Test
    fun `force push refuses when someone else pushed since the last fetch`() = runBlocking {
        git(work, "config", "push.default", "simple")
        commit(work, "local work", "l.txt")
        git(work, "push", "-q", env = identity())
        pushToMainFromOtherClone()
        val theirs = remoteHead("main")
        git(work, "commit", "-q", "--amend", "-m", "amended", env = identity())

        val failed = assertIs<VcsWriteResult.Failed>(provider().use { it.repository.push(work, force = true) })

        assertTrue(failed.terminalCommand?.startsWith("git push --force-with-lease") == true, failed.terminalCommand)
        assertTrue("stale info" in failed.message, failed.message)
        assertEquals(theirs, remoteHead("main"))
    }

    @Test
    fun `force push refuses commits that were fetched but are not in the branch`() = runBlocking {
        assumeTrue(GitRepoWriter.isAtLeast(git(work, "version"), 2, 30) == true, "git older than 2.30")
        git(work, "config", "push.default", "simple")
        commit(work, "local work", "l.txt")
        git(work, "push", "-q", env = identity())
        pushToMainFromOtherClone()
        val theirs = remoteHead("main")
        git(work, "commit", "-q", "--amend", "-m", "amended", env = identity())
        git(work, "fetch", "-q", env = identity())

        val failed = assertIs<VcsWriteResult.Failed>(provider().use { it.repository.push(work, force = true) })

        assertEquals("git push --force-with-lease --force-if-includes", failed.terminalCommand)
        assertEquals(theirs, remoteHead("main"))
    }

    @Test
    fun `force push of a branch without an upstream publishes it`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature work", "f.txt")

        assertIs<VcsWriteResult.Done>(provider().use { it.repository.push(work, force = true) })

        assertEquals(head(work), remoteHead("feature"))
        assertEquals("origin/feature", summary().upstream?.shortName)
    }

    @Test
    fun `switch to a local branch carries uncommitted changes along`() = runBlocking {
        git(work, "switch", "-q", "-c", "other")
        commit(work, "other work", "o.txt")
        git(work, "switch", "-q", "main")
        write(work, "a.txt", "changed\n")

        val done = assertIs<VcsWriteResult.Done>(switchBranch(VcsSwitchTarget.Local("other")))

        assertNotNull(done.message)
        assertEquals("other", summary().branch)
        assertTrue(work.resolve("o.txt").exists())
        assertEquals("changed\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `switch that would overwrite uncommitted changes fails and changes nothing`() = runBlocking {
        git(work, "switch", "-q", "-c", "other")
        commit(work, "other a", "a.txt", "other\n")
        git(work, "switch", "-q", "main")
        write(work, "a.txt", "mine\n")

        val failed = assertIs<VcsWriteResult.Failed>(switchBranch(VcsSwitchTarget.Local("other")))

        assertEquals("git switch --no-guess other", failed.terminalCommand)
        assertTrue("a.txt" in failed.message, failed.message)
        assertEquals("main", summary().branch)
        assertEquals("mine\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `switch to a remote branch creates a local branch that tracks it`() = runBlocking {
        git(work, "push", "-q", "origin", "main:feature")
        git(work, "fetch", "-q")

        assertIs<VcsWriteResult.Done>(switchBranch(VcsSwitchTarget.Remote("refs/remotes/origin/feature")))

        val summary = summary()
        assertEquals("feature", summary.branch)
        assertEquals("origin/feature", summary.upstream?.shortName)
    }

    @Test
    fun `switch creates a new branch at a commit`() = runBlocking {
        commit(work, "second")

        assertIs<VcsWriteResult.Done>(switchBranch(VcsSwitchTarget.New("topic", base)))

        assertEquals("topic", summary().branch)
        assertEquals(base, head(work))
    }

    @Test
    fun `switch to a commit detaches HEAD there and carries uncommitted changes along`() = runBlocking {
        commit(work, "second", "b.txt")
        write(work, "a.txt", "changed\n")

        assertIs<VcsWriteResult.Done>(switchBranch(VcsSwitchTarget.Detached(base)))

        val summary = summary()
        assertNull(summary.branch)
        assertEquals(base, summary.headOid)
        assertFalse(work.resolve("b.txt").exists())
        assertEquals("changed\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `switch to a commit that would overwrite uncommitted changes fails and changes nothing`() = runBlocking {
        commit(work, "second", "a.txt", "second\n")
        val second = head(work)
        write(work, "a.txt", "mine\n")

        val failed = assertIs<VcsWriteResult.Failed>(switchBranch(VcsSwitchTarget.Detached(base)))

        assertTrue(failed.terminalCommand.orEmpty().let { it.startsWith("git switch --detach ") && base in it }, failed.terminalCommand)
        assertTrue("a.txt" in failed.message, failed.message)
        assertEquals("main", summary().branch)
        assertEquals(second, head(work))
        assertEquals("mine\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `switch to a commit runs no git when it is not an object id`() = runBlocking {
        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), switchBranch(VcsSwitchTarget.Detached("HEAD")))
        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), switchBranch(VcsSwitchTarget.Detached("--orphan")))

        assertEquals("main", summary().branch)
    }

    @Test
    fun `switch runs no git when a branch name or start point is not valid`() = runBlocking {
        git(work, "switch", "-q", "-c", "previous")
        git(work, "switch", "-q", "main")
        val invalid = VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)

        assertEquals(invalid, switchBranch(VcsSwitchTarget.New("bad..name", base)))
        assertEquals(invalid, switchBranch(VcsSwitchTarget.New("-x", base)))
        assertEquals(invalid, switchBranch(VcsSwitchTarget.Local("@{-1}")))
        assertEquals(invalid, switchBranch(VcsSwitchTarget.Remote("refs/heads/previous")))
        assertEquals(invalid, switchBranch(VcsSwitchTarget.Remote("refs/remotes/origin/a b")))
        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), switchBranch(VcsSwitchTarget.New("topic", "HEAD")))

        assertEquals("main", summary().branch)
        assertEquals(listOf("main", "previous"), git(work, "branch", "--format=%(refname:short)").lines().filter(String::isNotBlank))
    }

    @Test
    fun `delete branch deletes a merged branch and one with commits that are nowhere else, and keeps the checked-out one`() = runBlocking {
        git(work, "branch", "merged")
        git(work, "switch", "-q", "-c", "topic")
        commit(work, "topic work", "t.txt")
        git(work, "switch", "-q", "main")

        assertEquals(VcsWriteResult.Done(), deleteBranch("merged"))
        assertEquals(VcsWriteResult.Done(), deleteBranch("topic"))
        val checkedOut = assertIs<VcsWriteResult.Failed>(deleteBranch("main"))
        assertEquals("git branch -D main", checkedOut.terminalCommand)
        val invalid = VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        assertEquals(invalid, deleteBranch("-x"))
        assertEquals(invalid, deleteBranch("@{-1}"))

        assertEquals(listOf("main"), localBranches())
    }

    @Test
    fun `rename branch renames a branch and the checked-out one, which keeps its upstream, and refuses a taken name, a missing branch and a bad name`() = runBlocking {
        git(work, "branch", "topic")
        git(work, "branch", "other")

        assertEquals(VcsWriteResult.Done(), renameBranch("topic", "topic-2"))
        assertEquals(listOf("main", "other", "topic-2"), localBranches())

        git(work, "push", "-q", "-u", "origin", "main")
        assertEquals(VcsWriteResult.Done(), renameBranch("main", "trunk"))
        assertEquals("trunk", git(work, "branch", "--show-current").trim())
        assertEquals("origin/main", git(work, "rev-parse", "--abbrev-ref", "trunk@{upstream}").trim())
        assertEquals("", git(work, "branch", "--list", "main").trim())
        assertEquals("origin/main", git(work, "branch", "-r", "--list", "origin/main").trim())

        // -m, not -M: a branch that is there is not overwritten.
        val taken = assertIs<VcsWriteResult.Failed>(renameBranch("other", "topic-2"))
        assertEquals("git branch -m other topic-2", taken.terminalCommand)
        assertIs<VcsWriteResult.Failed>(renameBranch("nope", "elsewhere"))
        val invalid = VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        assertEquals(invalid, renameBranch("other", "my topic"))
        assertEquals(invalid, renameBranch("other", "-x"))
        assertEquals(invalid, renameBranch("-x", "elsewhere"))

        assertEquals(listOf("other", "topic-2", "trunk"), localBranches())
    }

    @Test
    fun `delete remote branch deletes it and its remote-tracking branch, and keeps the local branch`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature work", "f.txt")
        git(work, "push", "-q", "-u", "origin", "feature")
        git(work, "switch", "-q", "main")

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        assertIs<VcsWriteResult.Done>(deleteRemoteBranch(remoteRef("origin/feature"), output::add))

        assertEquals("", remoteHead("feature"))
        assertEquals("", git(work, "branch", "-r", "--list", "origin/feature").trim())
        assertTrue(output.any { "[deleted]" in it.text }, output.toString())
        assertEquals(listOf("feature", "main"), localBranches())
    }

    @Test
    fun `delete remote branch still works once the local branch that tracked it is deleted`() = runBlocking {
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature work", "f.txt")
        git(work, "push", "-q", "-u", "origin", "feature")
        git(work, "switch", "-q", "main")
        val remote = remoteRef("origin/feature")

        assertEquals(VcsWriteResult.Done(), deleteBranch("feature"))
        assertIs<VcsWriteResult.Done>(deleteRemoteBranch(remote))

        assertEquals("", remoteHead("feature"))
        assertEquals(listOf("main"), localBranches())
    }

    @Test
    fun `delete remote branch refuses when someone pushed to it since the last fetch, or it is already gone`() = runBlocking {
        git(work, "push", "-q", "origin", "main:moved", "main:gone")
        git(work, "fetch", "-q")
        val moved = remoteRef("origin/moved")
        val gone = remoteRef("origin/gone")
        git(root, "clone", "-q", "remote.git", "other")
        val other = root.resolve("other")
        git(other, "switch", "-q", "moved")
        commit(other, "their work", "o.txt")
        git(other, "push", "-q", "origin", "moved")
        git(other, "push", "-q", "origin", "--delete", "gone")
        val theirs = remoteHead("moved")

        val stale = assertIs<VcsWriteResult.Failed>(deleteRemoteBranch(moved))
        assertEquals("git push --delete '--force-with-lease=moved:${moved.oid}' origin moved", stale.terminalCommand)
        assertTrue("stale info" in stale.message, stale.message)
        assertEquals(theirs, remoteHead("moved"))

        val missing = assertIs<VcsWriteResult.Failed>(deleteRemoteBranch(gone))
        assertTrue("remote ref does not exist" in missing.message, missing.message)
    }

    @Test
    fun `delete remote branch finds a remote with a slash in its name, and runs no git for a ref outside a remote`() = runBlocking {
        git(work, "remote", "add", "team/eu", root.resolve("remote.git").toString())
        git(work, "push", "-q", "team/eu", "main:topic")
        git(work, "fetch", "-q", "team/eu")

        assertIs<VcsWriteResult.Done>(deleteRemoteBranch(remoteRef("team/eu/topic")))
        assertEquals("", remoteHead("topic"))

        val oid = head(work)
        val invalid = VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        assertEquals(invalid, deleteRemoteBranch(VcsRef("main", "refs/heads/main", oid)))
        assertEquals(invalid, deleteRemoteBranch(VcsRef("nowhere/main", "refs/remotes/nowhere/main", oid)))
        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), deleteRemoteBranch(VcsRef("origin/main", "refs/remotes/origin/main", "main")))
        assertEquals(oid, remoteHead("main"))
    }

    @Test
    fun `tag remote is the checked-out branch's remote, else origin, else none`() = runBlocking {
        git(work, "remote", "add", "backup", root.resolve("remote.git").toString())
        assertEquals("origin", tagRemote(work))
        git(work, "config", "branch.main.remote", "backup")
        assertEquals("backup", tagRemote(work))
        git(work, "switch", "-q", "-c", "topic")
        assertEquals("origin", tagRemote(work))

        val lone = root.resolve("lone")
        git(root, "init", "-q", "lone")
        assertNull(tagRemote(lone))
    }

    @Test
    fun `push tag pushes it, never forced, and delete tag removes it from the remote and here`() = runBlocking {
        git(work, "tag", "v1")
        val tagged = head(work)
        val output = CopyOnWriteArrayList<VcsOutputLine>()

        assertIs<VcsWriteResult.Done>(pushTag("origin", "v1", output::add))
        assertEquals(tagged, remoteTag("v1"))
        assertTrue(output.any { "v1" in it.text }, output.toString())

        commit(work, "moved on")
        git(work, "tag", "-f", "v1")
        val refused = assertIs<VcsWriteResult.Failed>(pushTag("origin", "v1"))
        assertEquals("git push origin refs/tags/v1", refused.terminalCommand)
        assertTrue("rejected" in refused.message, refused.message)
        assertEquals(tagged, remoteTag("v1"))

        assertIs<VcsWriteResult.Done>(deleteRemoteTag("origin", "v1"))
        assertEquals("", remoteTag("v1"))
        // With the full ref name, the remote only warns that the tag is already gone.
        assertIs<VcsWriteResult.Done>(deleteRemoteTag("origin", "v1"))
        assertIs<VcsWriteResult.Done>(deleteTag("v1"))
        assertEquals("", git(work, "tag", "--list", "v1").trim())
    }

    @Test
    fun `tag writes run no git for an invalid tag name or an unknown remote`() = runBlocking {
        git(work, "tag", "v1")
        val invalid = VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)

        assertEquals(invalid, deleteTag("-x"))
        assertEquals(invalid, deleteTag("bad..name"))
        assertEquals(invalid, pushTag("nowhere", "v1"))
        assertEquals(invalid, pushTag("--all", "v1"))
        assertEquals(invalid, deleteRemoteTag("origin", "bad..name"))
        assertEquals("", remoteTag("v1"))
        assertEquals("v1", git(work, "tag", "--list", "v1").trim())
    }

    @Test
    fun `create tag makes a lightweight tag at the commit, or an annotated one with a message`() = runBlocking {
        setIdentity()
        val first = head(work)
        commit(work, "second")

        assertIs<VcsWriteResult.Done>(createTag("v1", first))
        assertEquals("commit", git(work, "cat-file", "-t", "refs/tags/v1").trim())
        assertEquals(first, tags().single { it.fullName == "refs/tags/v1" }.oid)

        assertIs<VcsWriteResult.Done>(createTag("v2", first, "Release 2\n\nSecond line"))
        assertEquals("tag", git(work, "cat-file", "-t", "refs/tags/v2").trim())
        assertEquals("Release 2", git(work, "for-each-ref", "--format=%(contents:subject)", "refs/tags/v2").trim())
        assertEquals(first, tags().single { it.fullName == "refs/tags/v2" }.oid)

        assertIs<VcsWriteResult.Done>(createTag("v3", first, "  \n "))
        assertEquals("commit", git(work, "cat-file", "-t", "refs/tags/v3").trim())
    }

    @Test
    fun `create tag refuses a tag that exists, and runs no git for an invalid name or commit`() = runBlocking {
        val first = head(work)
        assertIs<VcsWriteResult.Done>(createTag("v1", first))
        commit(work, "second")

        val taken = assertIs<VcsWriteResult.Failed>(createTag("v1", head(work)))
        assertTrue("already exists" in taken.message, taken.message)
        assertTrue(taken.terminalCommand.orEmpty().startsWith("git tag v1 "), taken.terminalCommand)
        assertEquals(first, tags().single { it.fullName == "refs/tags/v1" }.oid)

        val invalid = VcsWriteResult.Blocked(VcsWriteBlock.INVALID_NAME)
        assertEquals(invalid, createTag("-x", first))
        assertEquals(invalid, createTag("bad..name", first))
        assertEquals(invalid, createTag("", first))
        val unavailable = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)
        assertEquals(unavailable, createTag("v2", "main"))
        assertEquals(unavailable, createTag("v2", "--all"))
        assertEquals("v1", git(work, "tag", "--list").trim())
    }

    @Test
    fun `a created tag can be published to the remote`() = runBlocking {
        val tagged = head(work)

        assertIs<VcsWriteResult.Done>(createTag("v1", tagged))
        assertEquals("", remoteTag("v1"))
        assertIs<VcsWriteResult.Done>(pushTag("origin", "v1"))

        assertEquals(tagged, remoteTag("v1"))
    }

    @Test
    fun `stash push saves tracked and untracked changes and leaves a clean working tree`() = runBlocking {
        setIdentity()
        write(work, "a.txt", "changed\n")
        write(work, "new.txt", "new\n")

        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Push()))

        assertEquals(0, uncommittedCount())
        assertEquals(1, summary().stashCount)
        assertEquals("one\n", work.resolve("a.txt").readText())
        assertFalse(work.resolve("new.txt").exists())
        git(work, "stash", "pop", "-q")
        assertEquals("changed\n", work.resolve("a.txt").readText())
        assertEquals("new\n", work.resolve("new.txt").readText())
    }

    @Test
    fun `stash push with nothing to stash is blocked and saves nothing`() = runBlocking {
        setIdentity()
        val nothing = VcsWriteResult.Blocked(VcsWriteBlock.NOTHING_TO_STASH)

        assertEquals(nothing, stash(VcsStashCommand.Push()))
        assertEquals(0, summary().stashCount)
        write(work, "a.txt", "changed\n")
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Push(message = "saved")))
        assertEquals(nothing, stash(VcsStashCommand.Push()))
        assertEquals(1, summary().stashCount)
    }

    @Test
    fun `stash list has each stash's object id, parent, time and description, newest first`() = runBlocking {
        assertEquals(emptyList(), stashes())
        write(work, "a.txt", "first\n")
        val firstEnv = identity()
        git(work, "stash", "push", "-q", "-m", "first change", env = firstEnv)
        write(work, "a.txt", "second\n")
        git(work, "stash", "push", "-q", "--include-untracked", env = identity())

        val stashes = stashes()

        assertEquals(listOf(0, 1), stashes.map { it.index })
        assertEquals(listOf(git(work, "rev-parse", "stash@{0}").trim(), git(work, "rev-parse", "stash@{1}").trim()), stashes.map { it.oid })
        // The commit each was saved on, not its index or untracked-files commit.
        val head = git(work, "rev-parse", "HEAD").trim()
        assertEquals(listOf(head, head), stashes.map { it.parentOid })
        assertTrue(stashes[0].message.startsWith("WIP on main: "), stashes[0].message)
        assertEquals("On main: first change", stashes[1].message)
        assertEquals(firstEnv.getValue("GIT_COMMITTER_DATE").substringBefore(' ').toLong(), stashes[1].time)
    }

    @Test
    fun `stash pop restores tracked and untracked changes and drops the stash`() = runBlocking {
        setIdentity()
        write(work, "a.txt", "changed\n")
        write(work, "new.txt", "new\n")
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Push(message = "saved")))
        val saved = stashes().single()
        assertEquals("On main: saved", saved.message)

        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Pop(saved)))

        assertEquals(emptyList(), stashes())
        assertEquals("changed\n", work.resolve("a.txt").readText())
        assertEquals("new\n", work.resolve("new.txt").readText())
    }

    @Test
    fun `stash apply keeps the stash, drop deletes it without restoring it, and push can leave untracked files`() = runBlocking {
        setIdentity()
        write(work, "a.txt", "changed\n")
        write(work, "new.txt", "new\n")
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Push(shouldIncludeUntracked = false)))
        assertEquals("one\n", work.resolve("a.txt").readText())
        assertEquals("new\n", work.resolve("new.txt").readText())
        val saved = stashes().single()

        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Apply(saved)))
        assertEquals("changed\n", work.resolve("a.txt").readText())
        assertEquals(listOf(saved), stashes())

        git(work, "checkout", "-q", "--", "a.txt")
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Drop(saved)))
        assertEquals(emptyList(), stashes())
        assertEquals("one\n", work.resolve("a.txt").readText())
    }

    @Test
    fun `stash writes run no git when stash@{n} is no longer the listed stash`() = runBlocking {
        setIdentity()
        write(work, "a.txt", "first\n")
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Push(message = "first")))
        val first = stashes().single()
        write(work, "a.txt", "second\n")
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Push(message = "second")))
        val moved = VcsWriteResult.Blocked(VcsWriteBlock.STASH_MOVED)
        val unavailable = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

        assertEquals(moved, stash(VcsStashCommand.Drop(first)))
        assertEquals(moved, stash(VcsStashCommand.Pop(first)))
        assertEquals(moved, stash(VcsStashCommand.Apply(first)))
        assertEquals(moved, stash(VcsStashCommand.Drop(first.copy(index = 2))))
        assertEquals(unavailable, stash(VcsStashCommand.Drop(first.copy(index = -1))))
        assertEquals(unavailable, stash(VcsStashCommand.Drop(first.copy(oid = "HEAD"))))
        assertEquals(listOf("On main: second", "On main: first"), stashes().map { it.message })
        assertEquals("one\n", work.resolve("a.txt").readText())

        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Drop(first.copy(index = 1))))
        val second = stashes().single()
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Drop(second)))
        assertEquals(moved, stash(VcsStashCommand.Drop(second)))
    }

    @Test
    fun `stash apply and pop that conflict report the conflicting file and keep the stash`() = runBlocking {
        setIdentity()
        write(work, "a.txt", "stashed\n")
        assertIs<VcsWriteResult.Done>(stash(VcsStashCommand.Push()))
        val saved = stashes().single()
        commit(work, "change a", "a.txt", "committed\n")

        val applied = assertIs<VcsWriteResult.Failed>(stash(VcsStashCommand.Apply(saved)))

        assertEquals("git stash apply 'stash@{0}'", applied.terminalCommand)
        assertTrue("a.txt" in applied.message, applied.message)
        assertTrue("<<<<<<<" in work.resolve("a.txt").readText())
        git(work, "reset", "-q", "--hard")

        val popped = assertIs<VcsWriteResult.Failed>(stash(VcsStashCommand.Pop(saved)))

        assertEquals("git stash pop 'stash@{0}'", popped.terminalCommand)
        assertTrue("a.txt" in popped.message, popped.message)
        assertEquals(listOf(saved), stashes())
    }

    @Test
    fun `commit takes only the given files as they are in the working tree and keeps other staged changes staged`() = runBlocking {
        setIdentity()
        commit(work, "brackets", "a[1].txt", "one\n")
        commit(work, "plain", "a1.txt", "one\n")
        write(work, "a.txt", "staged\n")
        git(work, "add", "a.txt")
        write(work, "a.txt", "working\n")
        write(work, "a[1].txt", "two\n")
        write(work, "a1.txt", "two\n")
        write(work, "b.txt", "staged\n")
        git(work, "add", "b.txt")
        write(work, "new.txt", "new\n")
        write(work, "left.txt", "left\n")
        val before = head(work)

        val result = commitWith("Fix the thing\n\n#123 stays\n", listOf("a.txt", "a[1].txt", "new.txt"), addFirst = listOf("new.txt"))

        assertIs<VcsWriteResult.Done>(result)
        assertEquals(before, git(work, "rev-parse", "HEAD~1").trim())
        assertEquals("Fix the thing\n\n#123 stays", git(work, "log", "-1", "--format=%B").trim())
        assertEquals(listOf("a.txt", "a[1].txt", "new.txt"), committedFiles())
        assertEquals("working\n", git(work, "show", "HEAD:a.txt"))
        assertEquals(listOf(" M a1.txt", "?? left.txt", "A  b.txt"), statusLines())
    }

    @Test
    fun `commit takes both paths of a rename and a deletion, and needs at least one path`() = runBlocking {
        setIdentity()
        git(work, "mv", "a.txt", "renamed.txt")
        work.resolve("c0.txt").deleteExisting()

        assertIs<VcsWriteResult.Done>(commitWith("Rename and delete", listOf("a.txt", "renamed.txt", "c0.txt")))

        assertEquals(listOf("renamed.txt"), git(work, "ls-tree", "-r", "--name-only", "HEAD").lines().filter(String::isNotBlank))
        assertEquals(emptyList(), statusLines())
        val before = head(work)
        write(work, "renamed.txt", "changed\n")
        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), commitWith("Nothing", emptyList()))
        assertEquals(before, head(work))
    }

    @Test
    fun `a failing pre-commit hook fails the commit with its output and keeps the added files staged`() = runBlocking {
        setIdentity()
        hook("pre-commit", "echo 'lint: new.txt is not formatted' >&2\nexit 1")
        write(work, "new.txt", "new\n")
        val before = head(work)

        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val failed = assertIs<VcsWriteResult.Failed>(commitWith("Add new", listOf("new.txt"), addFirst = listOf("new.txt"), onOutput = output::add))

        assertTrue("lint: new.txt is not formatted" in failed.message, failed.message)
        assertEquals(listOf("lint: new.txt is not formatted"), output.map { it.text })
        assertNull(failed.stopReason)
        assertEquals("git --literal-pathspecs commit --only -m 'Add new' -- new.txt", failed.terminalCommand)
        assertEquals(before, head(work))
        assertEquals(listOf("A  new.txt"), statusLines())
        assertEquals(emptyList(), work.resolve(".git").listDirectoryEntries("*.lock"))
    }

    @Test
    fun `commit passes on the hooks' output while they run, then git's own`() = runBlocking {
        setIdentity()
        val go = root.resolve("go")
        hook("pre-commit", "echo 'lint: checking new.txt'\nwhile [ ! -e '$go' ]; do sleep 0.05; done\necho 'lint: done' >&2")
        write(work, "new.txt", "new\n")
        val output = CopyOnWriteArrayList<VcsOutputLine>()
        val firstLine = CompletableDeferred<String>()

        val commit = async(Dispatchers.Default) {
            commitWith("Add new", listOf("new.txt"), addFirst = listOf("new.txt")) { line ->
                output += line
                firstLine.complete(line.text)
            }
        }
        // The hook still waits, so its first line arrived before git ended.
        assertEquals("lint: checking new.txt", withTimeout(10_000) { firstLine.await() })
        go.createFile()

        assertIs<VcsWriteResult.Done>(commit.await())
        val texts = output.map { it.text }
        assertEquals(listOf("lint: checking new.txt", "lint: done"), texts.take(2))
        assertTrue(texts.any { "Add new" in it }, texts.toString())
    }

    @Test
    fun `commit with no change in the given files fails with git's status and no hints`() = runBlocking {
        setIdentity()
        write(work, "c0.txt", "changed\n")
        val before = head(work)

        val failed = assertIs<VcsWriteResult.Failed>(commitWith("Nothing here", listOf("a.txt")))

        assertTrue("c0.txt" in failed.message, failed.message)
        assertFalse("git add" in failed.message, failed.message)
        assertEquals(before, head(work))
    }

    @Test
    fun `paths that do not fit one command line are added in parts and committed from a file`() = runBlocking {
        setIdentity()
        val names = (1..300).map { "f%03d-%s.txt".format(it, "x".repeat(65)) }
        names.forEach { write(work, it, "$it\n") }
        hook("pre-commit", "exit 1")
        val before = head(work)

        val failed = assertIs<VcsWriteResult.Failed>(commitWith("Many files", names, addFirst = names))

        assertNull(failed.terminalCommand)
        assertEquals(before, head(work))
        assertEquals(names.map { "A  $it" }, statusLines())
        work.resolve(".git/hooks/pre-commit").deleteExisting()

        assertIs<VcsWriteResult.Done>(commitWith("Many files", names, addFirst = names))

        assertEquals(names, committedFiles())
        assertEquals(emptyList(), statusLines())
    }

    @Test
    fun `cancelling a commit stops its hook, and git removes its locks and commits nothing`() = runBlocking {
        setIdentity()
        val pids = slowPreCommitHook()
        write(work, "new.txt", "new\n")
        val before = head(work)

        provider().use { provider ->
            val commit = launch(Dispatchers.Default) { provider.repository.commit(work, "Slow", listOf("new.txt"), listOf("new.txt")) }
            val hookPids = awaitPids(pids)
            val cancelledAt = System.nanoTime()
            commit.cancelAndJoin()

            assertTrue(System.nanoTime() - cancelledAt < 5_000_000_000L, "the commit took more than 5 s to stop")
            hookPids.forEach { assertStops(it) }
        }
        assertEquals(before, head(work))
        assertEquals(listOf("A  new.txt"), statusLines())
        assertEquals(emptyList(), work.resolve(".git").listDirectoryEntries("*.lock"))
    }

    @Test
    fun `closing the provider during a commit stops its hook, and git removes its locks`() = runBlocking {
        setIdentity()
        val pids = slowPreCommitHook()
        write(work, "a.txt", "changed\n")
        val before = head(work)
        val provider = provider()

        val commit = async(Dispatchers.Default) { provider.repository.commit(work, "Slow", listOf("a.txt"), emptyList()) }
        val hookPids = awaitPids(pids)
        provider.close()

        assertEquals(VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE), withTimeout(5_000) { commit.await() })
        hookPids.forEach { assertStops(it) }
        assertEquals(before, head(work))
        assertEquals(listOf(" M a.txt"), statusLines())
        assertEquals(emptyList(), work.resolve(".git").listDirectoryEntries("*.lock"))
    }

    @Test
    fun `writes after the provider closed are unavailable and run no git`() = runBlocking {
        setIdentity()
        write(work, "a.txt", "stashed\n")
        git(work, "stash", "push", "-q")
        val saved = stashes().single()
        git(work, "branch", "other")
        write(work, "a.txt", "changed\n")
        val closed = provider().apply { close() }
        val unavailable = VcsWriteResult.Blocked(VcsWriteBlock.UNAVAILABLE)

        assertEquals(unavailable, closed.repository.switchBranch(work, VcsSwitchTarget.Local("other")))
        assertEquals(unavailable, closed.repository.stash(work, VcsStashCommand.Push()))
        assertEquals(unavailable, closed.repository.stash(work, VcsStashCommand.Drop(saved)))
        assertEquals(VcsRepoResult.Unavailable, closed.repository.stashes(work))
        assertEquals(unavailable, closed.repository.commit(work, "Closed", listOf("a.txt"), emptyList()))
        assertEquals("main", summary().branch)
        assertEquals(1, uncommittedCount())
        assertEquals(listOf(saved), stashes())
    }

    @Test
    fun `terminal commands keep plain words, quote the rest, and leave out what no shell quoting makes safe`() {
        assertEquals("git switch --no-guess feature/ünï-1.2_x", GitRepoWriter.terminalCommand(listOf("git", "switch", "--no-guess", "feature/ünï-1.2_x")))
        assertEquals("git switch -c 'a+b@c' '15918d7'", GitRepoWriter.terminalCommand(listOf("git", "switch", "-c", "a+b@c", "15918d7")))
        listOf("1.50", "\$HOME", "a`b", "x;y", "#x", "a,b", "{x}", "(x)", "a\u00A0b").forEach { assertEquals("'$it'", GitRepoWriter.shellWord(it), it) }
        assertEquals("''", GitRepoWriter.shellWord(""))
        listOf("it's", "a\u2019b", "a\"b", "a\\b", "a&b", "a|b", "a<b", "a>b", "a^b", "a%b", "a!b", "a\nb", "a\rb", "a\u0000b", "a\u200Eb", "a\u2028b")
            .forEach { assertNull(GitRepoWriter.shellWord(it), it) }
        assertNull(GitRepoWriter.terminalCommand(listOf("git", "switch", "a&b")))
    }

    @Test
    fun `commit terminal command has the message only when it is one line that every shell reads back`() {
        assertEquals("git --literal-pathspecs commit --only -m 'Fix it' -- a.txt 'b c.txt'", GitRepoWriter.commitCommand("Fix it\n", listOf("a.txt", "b c.txt")))
        assertEquals("git --literal-pathspecs commit --only -m Fix -- a.txt", GitRepoWriter.commitCommand("Fix", listOf("a.txt")))
        listOf("Fix it\n\nBecause", "Don't", "  ").forEach { assertEquals("git --literal-pathspecs commit --only -- a.txt", GitRepoWriter.commitCommand(it, listOf("a.txt")), it) }
        assertNull(GitRepoWriter.commitCommand("Fix", listOf("a&b.txt")))
    }

    @Test
    fun `git version output tells whether git has switch`() {
        assertEquals(false, GitRepoWriter.hasSwitch("git version 2.22.5\n"))
        assertEquals(true, GitRepoWriter.hasSwitch("git version 2.23.0"))
        assertEquals(true, GitRepoWriter.hasSwitch("git version 2.39.5 (Apple Git-154)"))
        assertEquals(true, GitRepoWriter.hasSwitch("git version 3.0.0"))
        assertEquals(false, GitRepoWriter.hasSwitch("git version 1.8.3.1"))
        assertNull(GitRepoWriter.hasSwitch("not git"))
        assertEquals(true, GitRepoWriter.isAtLeast("git version 2.30.0", 2, 30))
        assertEquals(false, GitRepoWriter.isAtLeast("git version 2.29.2", 2, 30))
        assertNull(GitRepoWriter.isAtLeast("not git", 2, 30))
    }

    @Test
    fun `write output drops progress lines and keeps the last state of a redrawn line`() {
        val stderr = "remote: Enumerating objects: 5, done.        \n" +
            "remote: Counting objects:  50% (2/4)        \rremote: Counting objects: 100% (4/4), done.        \n" +
            "remote: Total 3 (delta 0), reused 0 (delta 0), pack-reused 0        \n" +
            "Receiving objects:  33% (1/3)\rReceiving objects: 100% (3/3), done.\n" +
            "From ../remote\n" +
            "   1111111..2222222  main       -> origin/main\n" +
            "error: cannot lock ref 'refs/remotes/origin/x'\r\n"
        val long = (1..30).joinToString("\n") { "line $it" }

        assertEquals(
            "From ../remote\n   1111111..2222222  main       -> origin/main\nerror: cannot lock ref 'refs/remotes/origin/x'",
            GitRepoWriter.cleanOutput(stderr),
        )
        assertEquals("…\n" + (11..30).joinToString("\n") { "line $it" }, GitRepoWriter.cleanOutput(long))
    }

    private class LogPage(val commits: List<VcsCommit>, val nextSkip: Int?, val end: VcsLogEvent.End) {
        val subjects: List<String> get() = commits.map { it.subject }
    }

    private suspend fun log(query: VcsLogQuery, skip: Int = 0, limit: Int = 100): LogPage = provider().use { provider ->
        val events = provider.repository.log(query, skip, limit).toList()
        val batches = events.filterIsInstance<VcsLogEvent.Commits>()
        LogPage(batches.flatMap { it.commits }, batches.lastOrNull()?.nextSkip, assertIs<VcsLogEvent.End>(events.last()))
    }

    private suspend fun commitFiles(id: String, parent: String?, folder: String? = null): List<VcsChangedFile> = provider().use { provider ->
        assertIs<VcsRepoResult.Ok<List<VcsChangedFile>>>(provider.repository.commitFiles(work, id, parent, folder)).value
    }

    private suspend fun rangeFiles(from: VcsDiffSide, to: VcsDiffSide, repo: Path = work): Map<String, VcsChangedFile> = provider(repo).use { provider ->
        assertIs<VcsRepoResult.Ok<List<VcsChangedFile>>>(provider.repository.rangeFiles(repo, from, to)).value.associateBy { it.path }
    }

    private suspend fun rangePatch(
        from: VcsDiffSide,
        to: VcsDiffSide,
        paths: List<String>,
        limits: GitDiffConfig = GitDiffConfig(),
        repo: Path = work,
    ): VcsCommitPatch = provider(repo).use { provider ->
        provider.repository.rangePatch(repo, from, to, paths, limits)
    }

    private fun VcsCommitPatch.text(): String = assertIs<VcsCommitPatch.Text>(this).patch

    private fun since(exclude: String, folder: String? = null) = VcsLogQuery(work, head(work), exclude, folder)

    private suspend fun summary(repo: Path = work, savedBase: String? = null): VcsRepoSummary = provider(repo).use { provider ->
        assertIs<VcsRepoResult.Ok<VcsRepoSummary>>(provider.repository.summary(repo, savedBase)).value
    }

    private suspend fun uncommittedCount(repo: Path = work): Int = provider(repo).use { provider ->
        assertIs<VcsRepoResult.Ok<Int>>(provider.repository.uncommittedCount(repo)).value
    }

    private suspend fun worktreeStatus(repo: Path = work): List<VcsWorktreeEntry> = provider(repo).use { provider ->
        assertIs<VcsRepoResult.Ok<List<VcsWorktreeEntry>>>(provider.repository.worktreeStatus(repo)).value
    }

    private suspend fun switchBranch(target: VcsSwitchTarget): VcsWriteResult = provider().use { it.repository.switchBranch(work, target) }

    private suspend fun deleteBranch(name: String): VcsWriteResult = provider().use { it.repository.deleteBranch(work, name) }

    private suspend fun renameBranch(oldName: String, newName: String): VcsWriteResult = provider().use { it.repository.renameBranch(work, oldName, newName) }

    private suspend fun deleteRemoteBranch(ref: VcsRef, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = provider().use {
        it.repository.deleteRemoteBranch(work, ref, onOutput)
    }

    private suspend fun tagRemote(repo: Path): String? = provider(repo).use { provider ->
        assertIs<VcsRepoResult.Ok<String?>>(provider.repository.tagRemote(repo)).value
    }

    private suspend fun pushTag(remote: String, name: String, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = provider().use {
        it.repository.pushTag(work, remote, name, onOutput)
    }

    private suspend fun deleteTag(name: String): VcsWriteResult = provider().use { it.repository.deleteTag(work, name) }

    private suspend fun createTag(name: String, oid: String, message: String? = null): VcsWriteResult = provider().use { it.repository.createTag(work, name, oid, message) }

    private suspend fun deleteRemoteTag(remote: String, name: String): VcsWriteResult = provider().use { it.repository.deleteRemoteTag(work, remote, name) }

    /** The commit the tag [name] points to on `origin`, or "" when it has none. */
    private fun remoteTag(name: String) = git(work, "ls-remote", "origin", "refs/tags/$name").substringBefore('\t').trim()

    /** The remote-tracking branch [shortName], such as `origin/main`, where the last fetch or push left it. */
    private fun remoteRef(shortName: String) = VcsRef(shortName, "refs/remotes/$shortName", git(work, "rev-parse", "refs/remotes/$shortName").trim())

    private fun localBranches(): List<String> = git(work, "branch", "--format=%(refname:short)").lines().filter(String::isNotBlank)

    private suspend fun pull(mode: VcsPullMode, onOutput: (VcsOutputLine) -> Unit = {}, autostash: Boolean = false): VcsWriteResult = provider().use {
        it.repository.pull(work, mode, autostash, onOutput)
    }

    private suspend fun rebase(onto: String, branch: String? = null, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = provider().use {
        it.repository.rebase(work, onto, branch, onOutput)
    }

    private suspend fun operationStep(step: VcsOperationStep): VcsWriteResult = provider().use { it.repository.operationStep(work, step) }

    private suspend fun cherryPick(
        oid: String,
        recordOrigin: Boolean = false,
        noCommit: Boolean = false,
        onOutput: (VcsOutputLine) -> Unit = {},
    ): VcsWriteResult = provider().use { it.repository.cherryPick(work, oid, recordOrigin, noCommit, onOutput) }

    private suspend fun revert(oid: String, noCommit: Boolean = false, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = provider().use { it.repository.revert(work, oid, noCommit, onOutput) }

    private suspend fun reset(oid: String, mode: VcsResetMode, onOutput: (VcsOutputLine) -> Unit = {}): VcsWriteResult = provider().use { it.repository.reset(work, oid, mode, onOutput) }

    /** "add f2" and "change a" on `main` after the first commit ([base]); returns the new tip. */
    private fun resetScenario(): String {
        setIdentity()
        commit(work, "add f2", "f2.txt", "f2\n")
        commit(work, "change a", "a.txt", "two\n")
        return head(work)
    }

    /** "add f2" on `main`, which adds `f2.txt`, so reverting it applies cleanly; returns its id. */
    private fun revertTarget(): String {
        setIdentity()
        commit(work, "add f2", "f2.txt", "f2\n")
        return head(work)
    }

    /** "change a" and then "change a again" on `main`, both to `a.txt`, so reverting the first conflicts; returns its id. */
    private fun conflictingRevert(): String {
        setIdentity()
        commit(work, "change a", "a.txt", "two\n")
        val target = head(work)
        commit(work, "change a again", "a.txt", "three\n")
        return target
    }

    /** `main` checked out; returns the tip of `feature`, whose "second change" adds `f2.txt` and so applies cleanly. */
    private fun cherryPickSource(): String {
        conflictingFeature()
        val picked = head(work)
        git(work, "switch", "-q", "main")
        return picked
    }

    /** `main` checked out; returns "feature change", which changes `a.txt` as `main` does, so picking it conflicts. */
    private fun conflictingPick(): String {
        conflictingFeature()
        val picked = git(work, "rev-parse", "HEAD~1").trim()
        git(work, "switch", "-q", "main")
        return picked
    }

    private suspend fun markResolved(vararg paths: String): VcsWriteResult = provider().use { it.repository.markResolved(work, paths.toList()) }

    private suspend fun discard(vararg paths: String): VcsWriteResult = provider().use { it.repository.discardChanges(work, paths.toList()) }

    private suspend fun remove(path: String): VcsWriteResult = provider().use { it.repository.removePath(work, path) }

    /**
     * `feature` with two commits on [base]: "feature change" to `a.txt`, which conflicts with `main`'s, then "second
     * change". Checks `feature` out and returns `main`'s commit.
     */
    private fun conflictingFeature(): String {
        setIdentity()
        git(work, "switch", "-q", "-c", "feature")
        commit(work, "feature change", "a.txt", "feature\n")
        commit(work, "second change", "f2.txt", "f2\n")
        git(work, "switch", "-q", "main")
        commit(work, "main change", "a.txt", "main\n")
        val main = head(work)
        git(work, "switch", "-q", "feature")
        return main
    }

    private suspend fun pullMode(): VcsPullMode? = provider().use { provider ->
        assertIs<VcsRepoResult.Ok<VcsPullMode?>>(provider.repository.pullMode(work)).value
    }

    private suspend fun stash(command: VcsStashCommand): VcsWriteResult = provider().use { it.repository.stash(work, command) }

    private suspend fun commitWith(
        message: String,
        paths: List<String>,
        addFirst: List<String> = emptyList(),
        onOutput: (VcsOutputLine) -> Unit = {},
    ): VcsWriteResult = provider().use { it.repository.commit(work, message, paths, addFirst, onOutput) }

    /** The files the last commit changed, in git's order. */
    private fun committedFiles(): List<String> = git(work, "show", "--name-only", "--format=", "HEAD").lines().filter(String::isNotBlank)

    private fun statusLines(): List<String> = git(work, "status", "--porcelain").lines().filter(String::isNotBlank).sorted()

    private fun hook(name: String, script: String) {
        val file = work.resolve(".git/hooks/$name")
        file.writeText("#!/bin/sh\n$script\n")
        assertTrue(file.toFile().setExecutable(true))
    }

    /** A pre-commit hook that writes its own pid and its child's to the returned file, then waits for the child. */
    private fun slowPreCommitHook(): Path {
        val pids = root.resolve("hook.pids")
        hook("pre-commit", "sleep 30 &\necho \"\$\$ \$!\" > '$pids'\nwait")
        return pids
    }

    private suspend fun awaitPids(file: Path): List<Long> = withTimeout(10_000) {
        var pids = emptyList<Long>()
        while (pids.size != 2) {
            delay(20.milliseconds)
            pids = if (file.exists()) file.readText().trim().split(' ').mapNotNull(String::toLongOrNull) else emptyList()
        }
        pids
    }

    private suspend fun assertStops(pid: Long) {
        val deadline = System.nanoTime() + 3_000_000_000L
        while (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
            assertTrue(System.nanoTime() < deadline, "process $pid still runs")
            delay(20.milliseconds)
        }
    }

    private suspend fun stashes(): List<VcsStash> = provider().use { provider ->
        assertIs<VcsRepoResult.Ok<List<VcsStash>>>(provider.repository.stashes(work)).value
    }

    private suspend fun tags(): List<VcsTag> = provider().use { provider ->
        assertIs<VcsRepoResult.Ok<List<VcsTag>>>(provider.repository.tags(work)).value
    }

    /** `git stash` commits, so it needs an identity in the repository's config. */
    private fun setIdentity() {
        git(work, "config", "user.name", "Test Author")
        git(work, "config", "user.email", "test@example.com")
    }

    private fun provider(workspace: Path = work) = GitWorkspaceStatusProvider(workspace, GitStatusConfig())

    private fun pushToMainFromOtherClone(file: String = "u.txt", text: String = "upstream change\n") {
        git(root, "clone", "-q", "remote.git", "other")
        val other = root.resolve("other")
        commit(other, "upstream change", file, text)
        git(other, "push", "-q", "origin", "main")
    }

    private fun head(repo: Path) = git(repo, "rev-parse", "HEAD").trim()

    /** The commit of [branch] on `origin`, read without opening the bare repository, which `safe.bareRepository` may refuse. */
    private fun remoteHead(branch: String) = git(work, "ls-remote", "origin", "refs/heads/$branch").substringBefore('\t').trim()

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
