/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.action

import io.askimo.core.search.workspace.DefaultWorkspaceSearcher
import io.askimo.core.search.workspace.OpenBufferSnapshot
import io.askimo.core.search.workspace.WorkspaceSearchEvent
import io.askimo.core.search.workspace.WorkspaceSearchPatterns
import io.askimo.core.search.workspace.WorkspaceSearchRequest
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.search.model.WorkspaceReplaceProblem
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

@AskimoTestHome
class WorkspaceReplacerTest {

    @TempDir
    lateinit var root: Path

    private val replacer = WorkspaceReplacer(NoDocuments)

    @Test
    fun `replace keeps the BOM, mixed line endings and permissions, and undo restores the exact bytes`() = runBlocking {
        val file = root.resolve("Mixed.kt")
        val original = "\uFEFFval needle = 1\r\nneedle()\nlast needle\r"
        Files.writeString(file, original)
        val posix = Files.getFileStore(file).supportsFileAttributeView("posix")
        if (posix) Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-x---"))
        val (results, spec) = search("needle", "pin")

        val previews = replacer.prepare(results, spec)
        assertEquals(listOf("pin", "pin", "pin"), previews.getValue(file.path()).replacements)

        val outcome = replacer.apply(results.map { it to previews.getValue(it.path) }, spec)

        assertEquals(listOf(file.path()), outcome.replacedPaths)
        assertEquals(3, outcome.replacedMatches)
        assertArrayEquals("\uFEFFval pin = 1\r\npin()\nlast pin\r".toByteArray(), Files.readAllBytes(file))
        if (posix) assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))

        val undone = replacer.undo(outcome.transaction!!)

        assertEquals(listOf(file.path()), undone.restoredPaths)
        assertArrayEquals(original.toByteArray(), Files.readAllBytes(file))
    }

    @Test
    fun `files changed after the search or the preview are left alone and reported`() = runBlocking {
        val moved = root.resolve("Moved.kt")
        val edited = root.resolve("Edited.kt")
        Files.writeString(moved, "val needle = 1\n")
        Files.writeString(edited, "val needle = 1\n")
        val (results, spec) = search("needle", "pin")

        Files.writeString(moved, "  val needle = 1\n")
        val previews = replacer.prepare(results, spec)
        assertEquals(WorkspaceReplaceProblem.OUT_OF_DATE, previews.getValue(moved.path()).issue?.problem)
        assertNull(previews.getValue(edited.path()).issue)

        Files.writeString(edited, "val needle = 1\n// edited\n")
        val outcome = replacer.apply(results.map { it to previews.getValue(it.path) }, spec)

        assertTrue(outcome.replacedPaths.isEmpty())
        assertNull(outcome.transaction)
        assertEquals(WorkspaceReplaceProblem.OUT_OF_DATE, outcome.issues[moved.path()]?.problem)
        assertEquals(WorkspaceReplaceProblem.CHANGED, outcome.issues[edited.path()]?.problem)
        assertEquals("  val needle = 1\n", Files.readString(moved))
        assertEquals("val needle = 1\n// edited\n", Files.readString(edited))
    }

    @Test
    fun `undo replace skips a file edited after replace`() = runBlocking {
        val file = root.resolve("A.kt")
        Files.writeString(file, "val needle = 1\nval other = needle\n")
        val (results, spec) = search("needle", "pin")
        val previews = replacer.prepare(results, spec)
        val outcome = replacer.apply(results.map { it to previews.getValue(it.path) }, spec)
        assertEquals("val pin = 1\nval other = pin\n", Files.readString(file))

        Files.writeString(file, "val pin = 2\nval other = pin\n")
        val undone = replacer.undo(outcome.transaction!!)

        assertTrue(undone.restoredPaths.isEmpty())
        assertEquals(WorkspaceReplaceProblem.CHANGED_SINCE_REPLACE, undone.issues[file.path()]?.problem)
        assertEquals("val pin = 2\nval other = pin\n", Files.readString(file))
    }

    @Test
    fun `a failed write leaves the file as it was and no temporary files`() = runBlocking {
        val folder = Files.createDirectories(root.resolve("locked"))
        val file = folder.resolve("A.kt")
        Files.writeString(file, "val needle = 1\n")
        assumeTrue(Files.getFileStore(file).supportsFileAttributeView("posix"))
        val (results, spec) = search("needle", "pin")
        val previews = replacer.prepare(results, spec)
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"))
        try {
            assumeTrue(!Files.isWritable(folder), "the folder must not be writable, e.g. when running as root")

            val outcome = replacer.apply(results.map { it to previews.getValue(it.path) }, spec)

            assertEquals(WorkspaceReplaceProblem.WRITE_FAILED, outcome.issues[file.path()]?.problem)
            assertEquals("val needle = 1\n", Files.readString(file))
            assertEquals(listOf("A.kt"), Files.list(folder).use { list -> list.map { it.fileName.toString() }.toList() })
        } finally {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    private suspend fun search(
        query: String,
        replacement: String,
        openBuffers: List<OpenBufferSnapshot> = emptyList(),
    ): Pair<List<WorkspaceSearchFileResult>, WorkspaceReplaceSpec> {
        val request = WorkspaceSearchRequest(root, query)
        val results = DefaultWorkspaceSearcher().search(request, openBuffers)
            .filterIsInstance<WorkspaceSearchEvent.FileMatches>()
            .toList()
            .map { event ->
                val path = event.file.toAbsolutePath().normalize()
                WorkspaceSearchFileResult(path.toString(), root.relativize(path).toString(), event.matches, event.isFromOpenBuffer)
            }
        return results to WorkspaceReplaceSpec(WorkspaceSearchPatterns.compile(request), replacement, request.mode)
    }

    private fun Path.path(): String = toAbsolutePath().normalize().toString()
}

/** No open documents, so every file is replaced on disk. */
private object NoDocuments : WorkspaceReplaceDocuments {
    override fun find(path: String): WorkspaceReplaceDocument? = null

    override fun get(path: String): WorkspaceReplaceDocument = error("No document is open: $path")

    override fun remove(path: String) = Unit
}
