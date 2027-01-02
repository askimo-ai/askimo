/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs each case on both backends. Ripgrep cases need a binary: set `ASKIMO_SEARCH_RG` or pass
 * `-Paskimo.search.rg=<path>`; without one they are skipped.
 */
class WorkspaceSearchEngineTest {
    @TempDir
    lateinit var root: Path

    private val ripgrep: Path? = System.getProperty(RipgrepLocator.PATH_PROPERTY)?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }

    private fun searcher(backend: SearchBackend, settings: WorkspaceSearchSettings = WorkspaceSearchSettings()): DefaultWorkspaceSearcher {
        if (backend == SearchBackend.RIPGREP) {
            assumeTrue(ripgrep != null, "Set ASKIMO_SEARCH_RG or -Paskimo.search.rg to run the ripgrep cases")
        }
        return DefaultWorkspaceSearcher({ settings }) {
            if (backend == SearchBackend.RIPGREP) RipgrepLocation.Found(ripgrep!!) else RipgrepLocation.Unavailable("test")
        }
    }

    private fun write(relative: String, text: String): Path = root.resolve(relative).also {
        it.parent.createDirectories()
        it.writeText(text)
    }

    private fun request(
        query: String,
        mode: SearchMode = SearchMode.LITERAL,
        caseSensitive: Boolean = false,
        wholeWord: Boolean = false,
        include: List<String> = emptyList(),
        exclude: List<String> = emptyList(),
        scope: String? = null,
    ) = WorkspaceSearchRequest(root, query, mode, caseSensitive, wholeWord, include, exclude, scope?.let(root::resolve))

    private fun run(
        backend: SearchBackend,
        request: WorkspaceSearchRequest,
        buffers: List<OpenBufferSnapshot> = emptyList(),
        settings: WorkspaceSearchSettings = WorkspaceSearchSettings(),
    ): List<WorkspaceSearchEvent> = runBlocking {
        withTimeout(30_000) { searcher(backend, settings).search(request, buffers).toList() }
    }

    private fun relative(path: Path) = root.toAbsolutePath().normalize().relativize(path).invariantSeparatorsPathString

    /** Relative path to (line, start column) pairs. */
    private fun List<WorkspaceSearchEvent>.hits(): Map<String, List<Pair<Int, Int>>> = filterIsInstance<WorkspaceSearchEvent.FileMatches>()
        .associate { relative(it.file) to it.matches.map { m -> m.line to m.startColumn } }

    private fun List<WorkspaceSearchEvent>.completed() = filterIsInstance<WorkspaceSearchEvent.Completed>().single()

    private fun List<WorkspaceSearchEvent>.failure() = filterIsInstance<WorkspaceSearchEvent.Failed>().single()

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `finds matches with UTF-16 columns`(backend: SearchBackend) {
        write("src/Main.kt", "fun main() {\n    println(\"héllo world\")\n}\n")
        write("README.md", "Hello World\n")

        val events = run(backend, request("world"))

        assertEquals(backend, (events.first() as WorkspaceSearchEvent.Started).backend)
        assertEquals(mapOf("src/Main.kt" to listOf(2 to 19), "README.md" to listOf(1 to 6)), events.hits())
        assertEquals(2, events.completed().matchCount)
        assertEquals(false, events.completed().isTruncated)
        assertEquals(mapOf("README.md" to listOf(1 to 6)), run(backend, request("World", caseSensitive = true)).hits())
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `applies nested ignore files and searches hidden files but not git`(backend: SearchBackend) {
        write(".gitignore", "*.log\nignored/\nnotes.md\n")
        write(".ignore", "!notes.md\n")
        write("sub/.gitignore", "!keep.log\n")
        listOf("a.log", "sub/keep.log", "sub/other.log", "ignored/x.txt", "notes.md", ".env.example", ".git/config", "deep/a/b/c.txt")
            .forEach { write(it, "needle\n") }

        val hits = run(backend, request("needle")).hits()

        assertEquals(setOf("sub/keep.log", "notes.md", ".env.example", "deep/a/b/c.txt"), hits.keys)
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `globs follow ripgrep rules`(backend: SearchBackend) {
        write(".gitignore", "*.log\n")
        listOf("src/A.kt", "src/B.java", "test/ATest.kt", "docs/a.md", "a.log").forEach { write(it, "needle\n") }

        fun files(include: List<String> = emptyList(), exclude: List<String> = emptyList()) = run(backend, request("needle", include = include, exclude = exclude)).hits().keys

        assertEquals(setOf("src/A.kt", "test/ATest.kt"), files(include = listOf("*.kt")))
        assertEquals(setOf("src/A.kt", "test/ATest.kt", "docs/a.md"), files(include = listOf("*.{kt,md}")))
        assertEquals(setOf("src/B.java", "docs/a.md"), files(include = listOf("*.java", "*.md"), exclude = listOf("test/**")))
        assertEquals(setOf("src/A.kt"), files(include = listOf("*.kt"), exclude = listOf("test")))
        assertEquals(setOf("src/A.kt", "src/B.java"), files(include = listOf("src/**")))
        assertEquals(emptySet(), files(include = listOf("src")), "a folder name alone does not include its files")
        assertEquals(setOf("a.log"), files(include = listOf("*.log")), "an include glob overrides ignore files")
        assertEquals(setOf("src/A.kt", "src/B.java", "test/ATest.kt"), files(exclude = listOf("!docs")))
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `a folder scope keeps ignore files and globs relative to the workspace root`(backend: SearchBackend) {
        write(".gitignore", "*.log\n")
        listOf("sub/a.txt", "sub/b.log", "sub/inner/c.txt", "top.txt").forEach { write(it, "needle\n") }

        assertEquals(setOf("sub/a.txt", "sub/inner/c.txt"), run(backend, request("needle", scope = "sub")).hits().keys)
        assertEquals(setOf("sub/a.txt"), run(backend, request("needle", scope = "sub", include = listOf("sub/*.txt"))).hits().keys)
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `an invalid regex fails`(backend: SearchBackend) {
        write("a.txt", "needle\n")

        assertEquals(WorkspaceSearchFailure.INVALID_PATTERN, run(backend, request("(", SearchMode.REGEX)).failure().reason)
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `queries starting with a dash are searched as text`(backend: SearchBackend) {
        write("a.txt", "use --force here\n")

        assertEquals(mapOf("a.txt" to listOf(1 to 4)), run(backend, request("--force")).hits())
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `files up to the editor size limit are searched`(backend: SearchBackend) {
        write("exact.txt", "needle".padEnd(1024, 'x'))
        write("over.txt", "needle".padEnd(1025, 'x'))

        val events = run(backend, request("needle"), settings = WorkspaceSearchSettings(maxFileSizeKb = 1))

        assertEquals(setOf("exact.txt"), events.hits().keys)
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `binary files are skipped wherever the NUL byte is`(backend: SearchBackend) {
        root.resolve("early.bin").writeBytes("needle\n\u0000".toByteArray())
        root.resolve("late.bin").writeBytes(("needle\n" + "x".repeat(200_000) + "\u0000").toByteArray())
        write("text.txt", "needle\n")

        assertEquals(setOf("text.txt"), run(backend, request("needle")).hits().keys)
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `line ends and a BOM match ripgrep's view of lines`(backend: SearchBackend) {
        write("crlf.txt", "foo\r\nbar foo\r\n")
        write("cr.txt", "x\rfoo\n")
        root.resolve("bom.txt").writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "foo\nfoo\n".toByteArray())

        val hits = run(backend, request("foo\$", SearchMode.REGEX)).hits()

        assertEquals(
            mapOf("crlf.txt" to listOf(1 to 0, 2 to 4), "cr.txt" to listOf(1 to 2), "bom.txt" to listOf(1 to 0, 2 to 0)),
            hits,
        )
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `case folding and whole words are Unicode-aware`(backend: SearchBackend) {
        write("a.txt", "une école\ncafé\nfoo foobar\n")

        assertEquals(mapOf("a.txt" to listOf(1 to 4)), run(backend, request("ÉCOLE")).hits())
        assertEquals(emptyMap(), run(backend, request("caf", wholeWord = true)).hits())
        assertEquals(mapOf("a.txt" to listOf(3 to 0)), run(backend, request("foo", wholeWord = true)).hits())
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `caps count individual matches`(backend: SearchBackend) {
        write("one.txt", "x x x x x x\n")
        val perFile = run(backend, request("x"), settings = WorkspaceSearchSettings(maxMatchesPerFile = 3))
        assertEquals(3, perFile.hits().getValue("one.txt").size)
        assertTrue(perFile.completed().isTruncated)

        (1..6).forEach { write("many/f$it.txt", "x x\n") }
        val total = run(backend, request("x", scope = "many"), settings = WorkspaceSearchSettings(maxResults = 5))
        assertEquals(5, total.hits().values.sumOf { it.size })
        assertEquals(5, total.completed().matchCount)
        assertTrue(total.completed().isTruncated)
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `open buffers replace disk results and follow the same filters`(backend: SearchBackend) {
        write(".gitignore", "gen/\n")
        val open = write("src/A.kt", "disk needle\n")
        write("src/B.kt", "needle on disk\n")
        val generated = write("gen/C.kt", "x\n")
        val outside = Files.createTempFile("outside", ".kt")
        val buffers = listOf(
            OpenBufferSnapshot(open, "first\nbuffer needle needle\n"),
            OpenBufferSnapshot(root.resolve("src/New.kt"), "needle\n"),
            OpenBufferSnapshot(generated, "needle\n"),
            OpenBufferSnapshot(outside, "needle\n"),
        )

        try {
            val events = run(backend, request("needle"), buffers)
            val files = events.filterIsInstance<WorkspaceSearchEvent.FileMatches>()

            assertEquals(
                mapOf("src/A.kt" to listOf(2 to 7, 2 to 14), "src/New.kt" to listOf(1 to 0), "src/B.kt" to listOf(1 to 0)),
                events.hits(),
            )
            assertEquals(listOf(true, true, false), files.map { it.isFromOpenBuffer }, "open buffers come first")
            assertEquals(4, events.completed().matchCount)
        } finally {
            Files.delete(outside)
        }
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `a regex only ripgrep accepts skips the open buffers`(backend: SearchBackend) {
        val open = write("a.txt", "disk needle\n")
        val events = run(backend, request("(?P<w>needle)", SearchMode.REGEX), listOf(OpenBufferSnapshot(open, "buffer needle\n")))

        if (backend == SearchBackend.RIPGREP) {
            assertEquals(mapOf("a.txt" to listOf(1 to 5)), events.hits())
            assertTrue(events.completed().areOpenBuffersSkipped)
        } else {
            val failure = events.failure()
            assertEquals(WorkspaceSearchFailure.INVALID_PATTERN, failure.reason)
            assertTrue(failure.message.startsWith("Basic search"))
        }
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `built-in ignored folders apply only to the fallback`(backend: SearchBackend) {
        // Re-include them in case the machine's global gitignore lists them; it ranks below this file.
        write(".gitignore", "!node_modules/\n!build/\n")
        write("node_modules/pkg/index.js", "needle\n")
        write("build/out.txt", "needle\n")
        write("src/a.txt", "needle\n")

        val expected = if (backend == SearchBackend.RIPGREP) setOf("node_modules/pkg/index.js", "build/out.txt", "src/a.txt") else setOf("src/a.txt")
        assertEquals(expected, run(backend, request("needle")).hits().keys)
    }

    @ParameterizedTest
    @EnumSource(SearchBackend::class)
    fun `cancelling stops the search`(backend: SearchBackend) {
        (1..300).forEach { write("d${it % 10}/f$it.txt", "needle\n".repeat(20)) }
        // Ignore processes the JVM already had, such as the conhost.exe Windows attaches to it.
        val preexisting = ProcessHandle.current().descendants().map { it.pid() }.toList().toSet()

        val events = runBlocking { withTimeout(30_000) { searcher(backend).search(request("needle")).take(2).toList() } }

        assertEquals(2, events.size)
        val deadline = System.currentTimeMillis() + 5_000
        fun leftovers() = ProcessHandle.current().descendants().filter { it.isAlive && it.pid() !in preexisting }.count() +
            Thread.getAllStackTraces().keys.count { it.isAlive && it.name.startsWith("askimo-search-") && it.name != "askimo-search-rg-stderr" }
        while (leftovers() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(0, leftovers(), "no ripgrep process or search thread is left running")
    }

    @Test
    fun `the fallback skips files that exceed the regex time budget`() {
        write("slow.txt", "a".repeat(60) + "\n")
        write("ok.txt", "a".repeat(12) + "b\n")

        val events = run(SearchBackend.JVM_FALLBACK, request("(?:.*a){12}b", SearchMode.REGEX), settings = WorkspaceSearchSettings(regexTimeoutMillisPerFile = 100))

        assertEquals(setOf("ok.txt"), events.hits().keys)
        assertEquals(1, events.completed().regexTimeouts)
        assertTrue(events.completed().isTruncated)
    }

    @Test
    fun `multiline queries and folders outside the workspace fail`() {
        assertEquals(
            WorkspaceSearchFailure.MULTILINE_NOT_SUPPORTED,
            run(SearchBackend.JVM_FALLBACK, request("a\\nb", SearchMode.REGEX)).failure().reason,
        )
        assertEquals(
            WorkspaceSearchFailure.INVALID_SCOPE,
            run(SearchBackend.JVM_FALLBACK, request("a", scope = "../elsewhere")).failure().reason,
        )
        assertEquals(listOf<WorkspaceSearchEvent>(WorkspaceSearchEvent.Completed(0, 0, false)), run(SearchBackend.JVM_FALLBACK, request("")))
    }

    @Test
    fun `a ripgrep that cannot run switches to the fallback for the rest of the session`() {
        assumeTrue(!System.getProperty("os.name").startsWith("Windows"), "uses a shell script")
        val fakeRipgrep = Files.createTempFile("fake-rg", ".sh")
        try {
            fakeRipgrep.writeText("#!/bin/sh\nexit 3\n")
            Files.setPosixFilePermissions(fakeRipgrep, PosixFilePermissions.fromString("rwx------"))
            write("a.txt", "needle\n")
            var locateCalls = 0
            val searcher = DefaultWorkspaceSearcher({ WorkspaceSearchSettings() }) {
                locateCalls++
                RipgrepLocation.Found(fakeRipgrep)
            }

            repeat(2) {
                val events = runBlocking { searcher.search(request("needle")).toList() }
                val started = events.first() as WorkspaceSearchEvent.Started
                assertEquals(SearchBackend.JVM_FALLBACK, started.backend)
                assertTrue(started.fallbackReason!!.contains("exit code 3"), started.fallbackReason)
                assertEquals(setOf("a.txt"), events.hits().keys)
            }
            assertEquals(1, locateCalls)
        } finally {
            Files.delete(fakeRipgrep)
        }
    }

    @Test
    fun `ripgrep and the fallback agree`() {
        val tree = mapOf(
            ".gitignore" to "*.tmp\nlogs/\n!logs/keep.txt\n",
            "src/.ignore" to "generated.kt\n",
            "src/Main.kt" to "val needle = \"Needle\"\nfun needles() = needle_count\n",
            "src/generated.kt" to "needle\n",
            "src/util/Text.kt" to "// needle in a haystack\r\nNEEDLE\r\n",
            "docs/guide.md" to "Find the needle.\nnéedle\n",
            "logs/keep.txt" to "needle\n",
            "cache.tmp" to "needle\n",
            ".config/settings.json" to "{\"needle\": true}\n",
        )
        tree.forEach { (path, text) -> write(path, text) }
        val requests = listOf(
            request("needle"),
            request("Needle", caseSensitive = true),
            request("needle", wholeWord = true),
            request("ne+dle\\b", SearchMode.REGEX),
            request("^\\w+", SearchMode.REGEX),
            request("needle", include = listOf("*.kt")),
            request("needle", exclude = listOf("src/util/**")),
            request("needle", scope = "src"),
        )

        requests.forEach { request ->
            assertEquals(run(SearchBackend.RIPGREP, request).hits(), run(SearchBackend.JVM_FALLBACK, request).hits(), "for $request")
        }
    }
}
