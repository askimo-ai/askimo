/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui.util

import io.askimo.core.i18n.LocalizationManager
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Desktop
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.nio.file.Path

@AskimoTestHome
class CustomUriHandlerTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `missing file and directory report distinct errors without invoking viewer`() {
        val errors = mutableListOf<Pair<String, String>>()
        val viewed = mutableListOf<String>()
        val handler = CustomUriHandler(
            onShowFileViewer = { _, path, _ -> viewed += path },
            onShowError = { title, message -> errors += title to message },
        )
        val missing = dir.resolve("missing.txt").toFile()
        handler.openUri(missing.toURI().toString().replace("file:/", "file:///"))
        handler.openUri(dir.toFile().toURI().toString().replace("file:/", "file:///"))
        assertEquals(listOf("File Not Found", "Invalid File"), errors.map { it.first })
        assertTrue(errors[0].second.contains(missing.absolutePath))
        assertTrue(errors[1].second.contains(dir.toFile().absolutePath))
        assertTrue(viewed.isEmpty())
    }

    @Test
    fun `malformed supported uri reports error while unsupported scheme is ignored`() {
        val errors = mutableListOf<Pair<String, String>>()
        val handler = CustomUriHandler(onShowError = { title, message -> errors += title to message })
        handler.openUri("file://invalid path")
        handler.openUri("mailto:user@example.test")
        assertEquals(listOf("Error Opening Link"), errors.map { it.first })
        assertTrue(errors.single().second.contains("file://invalid path"))
    }

    @Test
    fun `desktop open succeeds without internal viewer and failure falls back`() {
        val file = dir.resolve("with spaces.txt").toFile().apply { writeText("hello") }
        val desktop = FakeDesktop()
        val viewed = mutableListOf<Triple<String, String, String>>()
        val errors = mutableListOf<String>()
        val handler = CustomUriHandler(
            { title, path, content -> viewed += Triple(title, path, content) },
            { title, _ -> errors += title },
            { desktop },
        )
        handler.openUri(fileUri(file))
        assertEquals(listOf(file), desktop.opened)
        assertTrue(viewed.isEmpty())
        desktop.failOpen = true
        handler.openUri(fileUri(file))
        assertEquals(
            listOf(Triple(LocalizationManager.getString("file.viewer.title.with.name", file.name), file.absolutePath, "hello")),
            viewed,
        )
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `unavailable or unsupported desktop uses internal viewer with ten megabyte limit`() {
        val file = dir.resolve("boundary.txt").toFile()
        RandomAccessFile(file, "rw").use { it.setLength(10L * 1024 * 1024) }
        val sizes = mutableListOf<Int>()
        val errors = mutableListOf<String>()
        val noDesktop = CustomUriHandler({ _, _, content -> sizes += content.length }, { title, _ -> errors += title }, { null })
        noDesktop.openUri(fileUri(file))
        assertEquals(listOf(10 * 1024 * 1024), sizes)
        RandomAccessFile(file, "rw").use { it.setLength(10L * 1024 * 1024 + 1) }
        val unsupported = FakeDesktop(supportOpen = false)
        val handler = CustomUriHandler({ _, _, _ -> error("oversized file must not be viewed") }, { title, _ -> errors += title }, { unsupported })
        handler.openUri(fileUri(file))
        assertEquals(listOf("File Too Large"), errors)
        assertTrue(unsupported.opened.isEmpty())
    }

    @Test
    fun `web browsing respects support and reports exceptions`() {
        val desktop = FakeDesktop(supportBrowse = false)
        val errors = mutableListOf<String>()
        val handler = CustomUriHandler(null, { title, _ -> errors += title }, { desktop })
        handler.openUri("https://example.test/one")
        assertTrue(desktop.browsed.isEmpty())
        desktop.supportBrowse = true
        handler.openUri("https://example.test/two")
        assertEquals(listOf(URI("https://example.test/two")), desktop.browsed)
        desktop.failBrowse = true
        handler.openUri("https://example.test/three")
        assertEquals(listOf("Error Opening Link"), errors)
    }

    @Test
    fun `viewer callback failure is reported as a read error`() {
        val file = dir.resolve("note.txt").toFile().apply { writeText("text") }
        val errors = mutableListOf<Pair<String, String>>()
        val handler = CustomUriHandler(
            { _, _, _ -> error("viewer failed") },
            { title, message -> errors += title to message },
            { null },
        )
        handler.openUri(fileUri(file))
        assertEquals(listOf("Cannot Read File"), errors.map { it.first })
        assertTrue(errors.single().second.contains("viewer failed"))
    }

    @Test
    fun `desktop lookup failure reaches outer error handler`() {
        val file = dir.resolve("note.txt").toFile().apply { writeText("text") }
        val errors = mutableListOf<Pair<String, String>>()
        val handler = CustomUriHandler(null, { title, message -> errors += title to message }, { error("desktop unavailable") })
        handler.openUri(fileUri(file))
        assertEquals(listOf("Error Opening Link"), errors.map { it.first })
        assertTrue(errors.single().second.contains("desktop unavailable"))
    }

    private fun fileUri(file: File) = "file://${file.toURI().rawPath}"

    private class FakeDesktop(
        var supportOpen: Boolean = true,
        var supportBrowse: Boolean = true,
    ) : UriDesktop {
        val opened = mutableListOf<File>()
        val browsed = mutableListOf<URI>()
        var failOpen = false
        var failBrowse = false

        override fun isSupported(action: Desktop.Action): Boolean = when (action) {
            Desktop.Action.OPEN -> supportOpen
            Desktop.Action.BROWSE -> supportBrowse
            else -> false
        }

        override fun open(file: File) {
            if (failOpen) error("open failed")
            opened += file
        }

        override fun browse(uri: URI) {
            if (failBrowse) error("browse failed")
            browsed += uri
        }
    }
}
