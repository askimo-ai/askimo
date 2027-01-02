/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.changes.service

import io.askimo.core.agent.changes.domain.AgentFileChange
import io.askimo.core.agent.changes.domain.AgentFileChangeKind
import io.askimo.core.agent.changes.domain.RestoreResult
import io.askimo.core.agent.changes.domain.UntrackedReason
import io.askimo.core.config.AgentChangesConfig
import io.askimo.core.vcs.git.GitCommandRunner
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceChangeTrackerTest {
    @TempDir
    lateinit var temp: Path

    private lateinit var workspace: Path
    private var config = AgentChangesConfig()
    private val trackers = mutableListOf<WorkspaceChangeTracker>()

    @BeforeEach
    fun setUp() {
        workspace = temp.resolve("workspace").createDirectories()
    }

    @AfterEach
    fun tearDown() {
        trackers.forEach { it.close() }
    }

    @Test
    fun `lists added, modified and deleted files of a repository without touching its index or objects`() = runBlocking {
        assumeGit()
        initRepo(workspace)
        workspace.resolve("keep.txt").writeText("keep\n")
        workspace.resolve("edit.txt").writeText("before\n")
        workspace.resolve("gone.txt").writeText("gone\n")
        commitAll(workspace)
        workspace.resolve("staged.txt").writeText("staged\n")
        git(workspace, "add", "staged.txt")
        val indexBefore = workspace.resolve(".git/index").readBytes()
        val objectsBefore = objectCount(workspace)
        val statusBefore = git(workspace, "status", "--porcelain")

        val tracker = tracker()
        val baseline = tracker.begin()
        workspace.resolve("edit.txt").writeText("after\n")
        Files.delete(workspace.resolve("gone.txt"))
        workspace.resolve("dir").createDirectories().resolve("new.txt").writeText("new\n")
        val result = tracker.finish(baseline)

        assertEquals(
            listOf("dir/new.txt" to AgentFileChangeKind.ADDED, "edit.txt" to AgentFileChangeKind.MODIFIED, "gone.txt" to AgentFileChangeKind.DELETED),
            result.changes.map { it.path to it.kind },
        )
        assertTrue(result.untrackedAreas.isEmpty())
        assertContentEquals(indexBefore, workspace.resolve(".git/index").readBytes())
        assertEquals(objectsBefore, objectCount(workspace))
        val statusAfter = git(workspace, "status", "--porcelain")
        assertEquals(statusBefore.lines().filter { "staged.txt" in it }, statusAfter.lines().filter { "staged.txt" in it })
    }

    @Test
    fun `restores every kind of change and refuses a file changed since the review`() = runBlocking {
        assumeGit()
        initRepo(workspace)
        workspace.resolve("edit.txt").writeText("before\n")
        workspace.resolve("gone.txt").writeText("gone\n")
        commitAll(workspace)

        val tracker = tracker()
        val baseline = tracker.begin()
        workspace.resolve("edit.txt").writeText("after\n")
        Files.delete(workspace.resolve("gone.txt"))
        workspace.resolve("new.txt").writeText("new\n")
        val changes = tracker.finish(baseline).changes.associateBy { it.path }

        workspace.resolve("edit.txt").writeText("user edit\n")
        assertEquals(RestoreResult.ChangedSinceReview, tracker.restore(changes.getValue("edit.txt")))
        assertEquals("user edit\n", workspace.resolve("edit.txt").readText())
        assertEquals(RestoreResult.Restored, tracker.restore(changes.getValue("edit.txt"), force = true))
        assertEquals("before\n", workspace.resolve("edit.txt").readText())

        assertEquals(RestoreResult.Restored, tracker.restore(changes.getValue("gone.txt")))
        assertEquals("gone\n", workspace.resolve("gone.txt").readText())

        assertEquals(RestoreResult.Restored, tracker.restore(changes.getValue("new.txt")))
        assertFalse(workspace.resolve("new.txt").exists())
    }

    @Test
    fun `restores exact bytes and the execute bit even when gitattributes convert line endings`() = runBlocking {
        assumeGit()
        initRepo(workspace)
        workspace.resolve(".gitattributes").writeText("*.txt text eol=lf\n")
        commitAll(workspace)
        val original = "one\r\ntwo\r\n".toByteArray()
        workspace.resolve("crlf.txt").writeBytes(original)
        val script = workspace.resolve("run.sh").apply { writeText("#!/bin/sh\n") }
        assumeTrue(runCatching { Files.getPosixFilePermissions(script) }.isSuccess, "POSIX permissions not supported")
        Files.setPosixFilePermissions(script, Files.getPosixFilePermissions(script) + PosixFilePermission.OWNER_EXECUTE)

        val tracker = tracker()
        val baseline = tracker.begin()
        workspace.resolve("crlf.txt").writeText("changed\n")
        Files.delete(script)
        val changes = tracker.finish(baseline).changes.associateBy { it.path }

        tracker.restore(changes.getValue("crlf.txt"))
        tracker.restore(changes.getValue("run.sh"))

        assertContentEquals(original, workspace.resolve("crlf.txt").readBytes())
        assertTrue(PosixFilePermission.OWNER_EXECUTE in Files.getPosixFilePermissions(script))
        assertContentEquals(original, tracker.readSnapshot(changes.getValue("crlf.txt").baseline!!, 1024))
    }

    @Test
    fun `leaves out ignored files and untracked files over the size limit`() = runBlocking {
        assumeGit()
        config = config.copy(maxUntrackedFileBytes = 1024)
        initRepo(workspace)
        workspace.resolve(".gitignore").writeText("*.log\n")
        commitAll(workspace)
        workspace.resolve("big.bin").writeBytes(ByteArray(4096))

        val tracker = tracker()
        val baseline = tracker.begin()
        workspace.resolve("app.log").writeText("log\n")
        workspace.resolve("big.bin").writeBytes(ByteArray(8192) { 1 })
        workspace.resolve("small.txt").writeText("small\n")
        val result = tracker.finish(baseline)

        assertEquals(listOf("small.txt"), result.changes.map { it.path })
    }

    @Test
    fun `tracks only the workspace when it sits inside a repository`() = runBlocking {
        assumeGit()
        val repo = temp.resolve("repo").createDirectories()
        initRepo(repo)
        val inner = repo.resolve("module").createDirectories()
        inner.resolve("a.txt").writeText("a\n")
        repo.resolve("outside.txt").writeText("outside\n")
        commitAll(repo)
        workspace = inner

        val tracker = tracker()
        val baseline = tracker.begin()
        inner.resolve("a.txt").writeText("changed\n")
        repo.resolve("outside.txt").writeText("changed\n")
        val result = tracker.finish(baseline)

        assertEquals(listOf("a.txt"), result.changes.map { it.path })
    }

    @Test
    fun `tracks nested repositories and loose files of a folder that is not a repository`() = runBlocking {
        assumeGit()
        val nested = workspace.resolve("service").createDirectories()
        initRepo(nested)
        nested.resolve("main.txt").writeText("main\n")
        commitAll(nested)
        workspace.resolve("notes.txt").writeText("notes\n")
        workspace.resolve("node_modules").createDirectories().resolve("dep.js").writeText("dep\n")

        val tracker = tracker()
        val baseline = tracker.begin()
        nested.resolve("main.txt").writeText("changed\n")
        workspace.resolve("notes.txt").writeText("changed\n")
        workspace.resolve("node_modules/dep.js").writeText("changed\n")
        val result = tracker.finish(baseline)

        assertEquals(listOf("notes.txt", "service/main.txt"), result.changes.map { it.path })
        val notes = result.changes.first { it.path == "notes.txt" }
        assertEquals(RestoreResult.Restored, tracker.restore(notes))
        assertEquals("notes\n", workspace.resolve("notes.txt").readText())
    }

    @Test
    fun `reports a copied folder over its file limit as untracked`() = runBlocking {
        config = config.copy(maxCopyFiles = 2)
        repeat(3) { workspace.resolve("f$it.txt").writeText("$it\n") }

        val tracker = tracker()
        val baseline = tracker.begin()
        workspace.resolve("f0.txt").writeText("changed\n")
        val result = tracker.finish(baseline)

        assertTrue(result.changes.isEmpty())
        assertEquals(listOf(UntrackedReason.TOO_LARGE), result.untrackedAreas.map { it.reason })
    }

    @Test
    fun `a change restored through one turn's snapshot is still restorable after later turns`() = runBlocking {
        workspace.resolve("a.txt").writeText("v1\n")
        val tracker = tracker()
        val first = tracker.begin()
        workspace.resolve("a.txt").writeText("v2\n")
        val firstChange: AgentFileChange = tracker.finish(first).changes.single()
        val second = tracker.begin()
        workspace.resolve("a.txt").writeText("v3\n")
        tracker.finish(second)

        assertEquals(RestoreResult.Restored, tracker.restore(firstChange, force = true))
        assertEquals("v1\n", workspace.resolve("a.txt").readText())
    }

    @Test
    fun `deleting leftovers keeps the snapshots of an open tracker`() = runBlocking {
        val stores = temp.resolve("stores")
        val stale = stores.resolve("stale").createDirectories()
        stale.resolve("blob").writeText("old")
        workspace.resolve("a.txt").writeText("v1\n")
        val live = WorkspaceChangeTracker(workspace, stores.resolve("live"), { config }, GitCommandRunner(30_000)).also { trackers += it }
        val baseline = live.begin()
        workspace.resolve("a.txt").writeText("v2\n")
        val change = live.finish(baseline).changes.single()

        WorkspaceChangeTracker.deleteLeftoversIn(stores)

        assertFalse(stale.exists())
        assertEquals(RestoreResult.Restored, live.restore(change))
        assertEquals("v1\n", workspace.resolve("a.txt").readText())
    }

    private fun tracker(): WorkspaceChangeTracker = WorkspaceChangeTracker(workspace, temp.resolve("store-${trackers.size}"), { config }, GitCommandRunner(30_000))
        .also { trackers += it }

    private fun assumeGit() {
        val runner = GitCommandRunner(5_000)
        assumeTrue(runner.gitExecutable != null, "git not installed")
        assumeTrue(GitSnapshotArea.isSupportedVersion(git(temp, "version")), "git 2.40 or newer required")
    }

    private fun initRepo(dir: Path) {
        git(dir, "init", "-q")
        git(dir, "config", "user.email", "test@example.com")
        git(dir, "config", "user.name", "Test")
        git(dir, "config", "commit.gpgsign", "false")
    }

    private fun commitAll(dir: Path) {
        git(dir, "add", "-A")
        git(dir, "commit", "-q", "--allow-empty", "-m", "commit")
    }

    private fun objectCount(repo: Path): Long = Files.walk(repo.resolve(".git/objects")).use { paths -> paths.filter { Files.isRegularFile(it) }.count() }

    private fun git(dir: Path, vararg args: String): String {
        val process = ProcessBuilder(listOf("git") + args).directory(dir.toFile()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $output" }
        return output
    }
}
