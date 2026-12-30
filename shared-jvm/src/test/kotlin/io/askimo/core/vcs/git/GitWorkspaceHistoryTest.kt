/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.config.GitDiffConfig
import io.askimo.core.config.GitStatusConfig
import io.askimo.core.vcs.VcsCommit
import io.askimo.core.vcs.VcsCommitPatch
import io.askimo.core.vcs.VcsHistoryCursor
import io.askimo.core.vcs.VcsHistoryEnd
import io.askimo.core.vcs.VcsHistoryEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * File history against real repositories. The expected list is `git log --follow`, which Askimo must match
 * without using it for the walk (see [GitFileHistory]). The one exception: older git's `--follow` follows one path in
 * date order, so it misses an edit to the old name on a side branch when that edit is newer than the rename (newer git,
 * e.g. 2.56, lists it). The walk always lists it.
 *
 * Why the walk must not page with `git log --follow --skip`: `--skip` counts the commits git walks, not the ones
 * it shows, so `--follow --skip=1 -n 2 -- b.txt` can skip a commit that never touched the file and return the
 * wrong page. The "resumed pages" test guards the segment cursor that replaces it.
 */
class GitWorkspaceHistoryTest {
    @TempDir
    lateinit var tempDir: Path

    private lateinit var repo: Path

    @BeforeEach
    fun setUp() {
        assumeTrue(GitCommandRunner(5_000).gitExecutable != null, "git not installed")
        repo = tempDir.toRealPath()
        git("init", "-q", "-b", "main")
    }

    @Test
    fun `lists the same commits as git log --follow for a file renamed twice`() = runBlocking {
        val path = renamedTwice()

        provider().use { provider ->
            val commits = provider.allCommits(repo.resolve(path))

            assertEquals(followLog(path), commits.map { it.id })
            assertEquals(listOf("src/c.txt", "src/c.txt", "b.txt", "b.txt", "a.txt", "a.txt"), commits.map { it.path })
            assertEquals(listOf(null, "b.txt", null, "a.txt", null, null), commits.map { it.previousPath })
        }
    }

    @Test
    fun `lists the same commits as git log --follow for a copy whose source still exists`() = runBlocking {
        write("orig.txt", lines(1..30))
        commit("add orig")
        write("orig.txt", lines(1..31))
        commit("edit orig")
        write("copy.txt", lines(1..31) + "copy only\n")
        commit("copy orig")
        write("copy.txt", lines(1..31) + "copy edited\n")
        commit("edit copy")
        write("orig.txt", lines(1..32))
        commit("edit orig again")

        provider().use { provider ->
            assertEquals(followLog("copy.txt"), provider.allCommits(repo.resolve("copy.txt")).map { it.id })
        }
    }

    @Test
    fun `lists the same commits as git log --follow for a file deleted and added again`() = runBlocking {
        write("f.txt", lines(1..10))
        commit("add f")
        write("f.txt", lines(1..11))
        commit("edit f")
        repo.resolve("f.txt").deleteExisting()
        commit("delete f")
        write("other.txt", "unrelated\n")
        commit("unrelated")
        write("f.txt", "brand new\n")
        commit("add f again")

        provider().use { provider ->
            assertEquals(followLog("f.txt"), provider.allCommits(repo.resolve("f.txt")).map { it.id })
        }
    }

    @Test
    fun `lists a side-branch edit of the old name that is older than the rename, like git log --follow`() = runBlocking<Unit> {
        val ids = sideEditOfOldName(sideFirst = true)

        provider().use { provider ->
            val commits = provider.allCommits(repo.resolve("new.txt"))

            assertEquals(followLog("new.txt"), commits.map { it.id })
            assertEquals(ids.of("E", "R", "S", "A"), commits.map { it.id })
            assertEquals(listOf("new.txt", "new.txt", "old.txt", "old.txt"), commits.map { it.path })
            assertEquals(listOf(null, "old.txt", null, null), commits.map { it.previousPath })
        }
    }

    @Test
    fun `lists a side-branch edit of the old name that is newer than the rename, which some git versions' --follow misses`() = runBlocking<Unit> {
        val ids = sideEditOfOldName(sideFirst = false)

        provider().use { provider ->
            val commits = provider.allCommits(repo.resolve("new.txt")).map { it.id }

            assertEquals(ids.of("E", "R", "S", "A"), commits)
            // Older git omits S from `--follow`; newer git (e.g. 2.56) lists it. Either way the walk covers `--follow`.
            assertTrue(commits.containsAll(followLog("new.txt")))
        }
    }

    @Test
    fun `leaves out a newer file that reuses the old name, also when paging`() = runBlocking<Unit> {
        val ids = sideEditOfOldName(sideFirst = false)
        write("old.txt", "unrelated\n")
        commit("X: add an unrelated old.txt")
        write("old.txt", "unrelated\nmore\n")
        commit("Y: edit the unrelated old.txt")

        val commits = provider().use { it.allCommits(repo.resolve("new.txt")) }
        assertEquals(ids.of("E", "R", "S", "A"), commits.map { it.id })
        val paged = provider().use { it.pagedCommits(repo.resolve("new.txt"), pageSize = 1) }
        assertEquals(commits.map { it.id }, paged.map { it.id })
    }

    @Test
    fun `resumed pages match the uninterrupted list`() = runBlocking {
        val path = renamedTwice()
        val file = repo.resolve(path)
        val expected = followLog(path)

        for (pageSize in listOf(1, 2, 3)) {
            // A fresh provider per run: the history cache would otherwise serve the first page from memory.
            provider().use { provider ->
                assertEquals(expected, provider.pagedCommits(file, pageSize).map { it.id }, "page size $pageSize")
            }
        }
    }

    @Test
    fun `reopening shows the cached commits and cursor without walking again`() = runBlocking {
        val path = renamedTwice()
        val file = repo.resolve(path)

        provider().use { provider ->
            val first = provider.fileHistory(file, limit = 2).toList()
            val reopened = provider.fileHistory(file, limit = 2).toList()

            assertEquals(first.commits(), reopened.commits())
            assertEquals(1, reopened.filterIsInstance<VcsHistoryEvent.Commits>().size)
            assertEquals(first.last(), reopened.last())
            assertEquals(VcsHistoryEnd.LIMIT, assertIs<VcsHistoryEvent.End>(reopened.last()).reason)
        }
    }

    @Test
    fun `the limit returns a cursor pinned to HEAD, so a new commit does not change the next page`() = runBlocking {
        val path = renamedTwice()
        val file = repo.resolve(path)

        val expected = followLog(path)
        provider().use { provider ->
            val first = provider.fileHistory(file, limit = 2).toList()
            val end = assertIs<VcsHistoryEvent.End>(first.last())
            assertEquals(VcsHistoryEnd.LIMIT, end.reason)
            val cursor = assertNotNull(end.cursor)

            write(path, "changed after the first page\n")
            commit("new HEAD")
            val rest = provider.pagedCommits(file, pageSize = 100, from = cursor)

            assertEquals(expected, first.commits().map { it.id } + rest.map { it.id })
        }
    }

    @Test
    fun `patches cover a root commit, a merge against its first parent and a cut patch with totals`() = runBlocking {
        write("p.txt", "one\n")
        commit("root")
        val root = head()
        git("checkout", "-q", "-b", "side")
        write("p.txt", "one\nfrom side\n")
        commit("side change")
        git("checkout", "-q", "main")
        write("other.txt", "main change\n")
        commit("main change")
        val mainTip = head()
        git("-c", "user.name=T", "-c", "user.email=t@example.com", "merge", "-q", "--no-ff", "-m", "merge side", "side")
        val merge = head()
        write("p.txt", lines(1..100))
        commit("big")
        val big = head()

        provider().use { provider ->
            val rootPatch = assertIs<VcsCommitPatch.Text>(provider.commitPatch(repo, root, null, listOf("p.txt"), GitDiffConfig()))
            assertTrue("new file mode" in rootPatch.patch && "+one" in rootPatch.patch, rootPatch.patch)

            val mergePatch = assertIs<VcsCommitPatch.Text>(provider.commitPatch(repo, merge, mainTip, listOf("p.txt"), GitDiffConfig()))
            assertTrue("+from side" in mergePatch.patch, mergePatch.patch)

            val cut = assertIs<VcsCommitPatch.Text>(provider.commitPatch(repo, big, merge, listOf("p.txt"), GitDiffConfig(maxPatchLines = 10)))
            assertTrue(cut.isTruncated)
            assertEquals(10, cut.patch.lines().dropLast(1).size)
            assertTrue(cut.patch.endsWith("\n"))
            assertEquals(100, cut.added)
            assertEquals(2, cut.removed)

            val details = assertNotNull(provider.commit(repo, merge, "p.txt"))
            assertEquals(listOf(mainTip, head("side")), details.parentIds)
            assertEquals("merge side", details.subject)
            assertNull(provider.commit(repo, "not-an-id", "p.txt"))
        }
    }

    @Test
    fun `untracked files are not tracked and cancelling the flow stops the walk`() = runBlocking {
        write("tracked.txt", "x\n")
        commit("tracked")
        write("untracked.txt", "new\n")

        provider().use { provider ->
            val untracked = provider.fileHistory(repo.resolve("untracked.txt")).toList()
            assertEquals(VcsHistoryEnd.NOT_TRACKED, assertIs<VcsHistoryEvent.End>(untracked.single()).reason)

            val first = withTimeout(10.seconds) { provider.fileHistory(repo.resolve("tracked.txt")).first() }
            assertIs<VcsHistoryEvent.Commits>(first)
        }
    }

    @Test
    fun `a silent git is stopped by the idle timeout and by interrupting the caller`() {
        val runner = GitCommandRunner(5_000)
        val slow = listOf("-c", "alias.slow=!sleep 20", "slow")
        val record = { _: ByteArray, _: Boolean -> true }

        val idleStart = System.nanoTime()
        val idle = runner.streamRecords(repo, slow, 300, 0x1E, 0x1F, 1024, record)
        assertEquals(GitStreamResult.TimedOut, idle)
        assertTrue(System.nanoTime() - idleStart < 10_000_000_000L, "idle timeout took too long")

        var cancelled: GitStreamResult? = null
        val worker = Thread { cancelled = runner.streamRecords(repo, slow, 60_000, 0x1E, 0x1F, 1024, record) }
        worker.start()
        Thread.sleep(300)
        worker.interrupt()
        worker.join(10_000)
        assertEquals(GitStreamResult.Cancelled, cancelled)
    }

    private fun renamedTwice(): String {
        write("a.txt", lines(1..20))
        commit("add a")
        write("a.txt", lines(1..21))
        commit("edit a")
        write("unrelated.txt", "noise\n")
        commit("unrelated")
        git("mv", "a.txt", "b.txt")
        commit("rename a to b")
        write("b.txt", lines(1..22))
        commit("edit b")
        repo.resolve("src").createDirectories()
        git("mv", "b.txt", "src/c.txt")
        write("src/c.txt", lines(1..22) + "tweak\n")
        commit("move b to src/c")
        write("src/c.txt", lines(1..23))
        commit("edit c")
        return "src/c.txt"
    }

    /**
     * `old.txt` is renamed to `new.txt` on main while a side branch edits `old.txt`; the side branch is merged after the
     * rename, then `new.txt` is edited. [sideFirst] dates the side edit before the rename. Returns commit ids by letter.
     */
    private fun sideEditOfOldName(sideFirst: Boolean): Map<String, String> {
        val ids = mutableMapOf<String, String>()
        write("old.txt", lines(1..30))
        commit("A: add old.txt")
        ids["A"] = head()
        git("branch", "side")
        val steps = listOf(
            {
                git("mv", "old.txt", "new.txt")
                commit("R: rename old.txt to new.txt")
                ids["R"] = head()
            },
            {
                git("checkout", "-q", "side")
                write("old.txt", lines(1..30).replace("line 5\n", "line 5 on side\n"))
                commit("S: edit old.txt on side")
                ids["S"] = head()
                git("checkout", "-q", "main")
            },
        )
        (if (sideFirst) steps.reversed() else steps).forEach { it() }
        merge("side")
        write("new.txt", lines(1..30).replace("line 5\n", "line 5 on side\n") + "line 31\n")
        commit("E: edit new.txt")
        ids["E"] = head()
        return ids
    }

    private fun Map<String, String>.of(vararg letters: String) = letters.map { getValue(it) }

    private fun provider() = GitWorkspaceStatusProvider(repo, GitStatusConfig())

    private suspend fun GitWorkspaceStatusProvider.allCommits(file: Path): List<VcsCommit> {
        val events = fileHistory(file, limit = 10_000).toList()
        assertEquals(VcsHistoryEnd.COMPLETE, assertIs<VcsHistoryEvent.End>(events.last()).reason)
        return events.commits()
    }

    private suspend fun GitWorkspaceStatusProvider.pagedCommits(file: Path, pageSize: Int, from: VcsHistoryCursor? = null): List<VcsCommit> {
        val commits = mutableListOf<VcsCommit>()
        var cursor = from
        var first = from == null
        while (first || cursor != null) {
            first = false
            val events = fileHistory(file, cursor, pageSize).toList()
            val end = assertIs<VcsHistoryEvent.End>(events.last())
            val page = events.commits()
            assertTrue(page.size <= pageSize)
            commits += page
            cursor = end.cursor
            if (end.reason == VcsHistoryEnd.COMPLETE) break
            assertEquals(VcsHistoryEnd.LIMIT, end.reason)
        }
        return commits
    }

    private fun List<VcsHistoryEvent>.commits() = filterIsInstance<VcsHistoryEvent.Commits>().flatMap { it.commits }

    private fun followLog(path: String) = git("log", "--follow", "--format=%H", "--", path).lines().filter { it.isNotBlank() }

    private fun head(rev: String = "HEAD") = git("rev-parse", rev).trim()

    private fun lines(range: IntRange) = range.joinToString("") { "line $it\n" }

    private fun write(path: String, text: String) = repo.resolve(path).writeText(text)

    private var tick = 0

    private fun commit(message: String) {
        git("add", "-A")
        val date = "${1_700_000_000 + tick++ * 60} +0000"
        git(
            "-c", "user.name=Test Author", "-c", "user.email=test@example.com",
            "commit", "-q", "-m", message,
            env = mapOf("GIT_AUTHOR_DATE" to date, "GIT_COMMITTER_DATE" to date),
        )
    }

    private fun merge(branch: String) {
        val date = "${1_700_000_000 + tick++ * 60} +0000"
        git(
            "-c", "user.name=Test Author", "-c", "user.email=test@example.com",
            "merge", "-q", "--no-ff", branch, "-m", "M: merge $branch",
            env = mapOf("GIT_AUTHOR_DATE" to date, "GIT_COMMITTER_DATE" to date),
        )
    }

    private fun git(vararg args: String, env: Map<String, String> = emptyMap()): String {
        val builder = ProcessBuilder(listOf("git") + args).directory(repo.toFile()).redirectErrorStream(true)
        builder.environment().putAll(env)
        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $output" }
        return output
    }
}
