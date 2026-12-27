/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.terminal.service

import io.askimo.core.terminal.service.TerminalLinkMatch
import io.askimo.core.terminal.service.TerminalLinkTarget
import io.askimo.core.terminal.service.findTerminalLinks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class TerminalLinksTest {
    @Test
    fun `detects URL and excludes trailing punctuation`() {
        val url = "https://api.askimo.chat/releases?per_page=1"
        val line = "Debug: (UpdateChecker) Checking for updates from: $url."
        val start = line.indexOf(url)

        assertEquals(
            listOf(TerminalLinkMatch(start, start + url.length, TerminalLinkTarget.Url(url))),
            findTerminalLinks(line, emptyList()),
        )
    }

    @Test
    fun `detects existing relative file paths and ignores missing paths`() {
        val root = Files.createTempDirectory("terminal-links").toFile()
        try {
            val relativePath = "desktop-shared/src/TerminalPanel.kt"
            val file = File(root, relativePath).apply {
                parentFile.mkdirs()
                writeText("")
            }
            val line = "\tmodified:   $relativePath and missing/File.kt"
            val start = line.indexOf(relativePath)

            assertEquals(
                listOf(
                    TerminalLinkMatch(
                        start,
                        start + relativePath.length,
                        TerminalLinkTarget.FilePath(file.canonicalFile),
                    ),
                ),
                findTerminalLinks(line, listOf(root)),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `detects dot-relative paths with line numbers`() {
        val root = Files.createTempDirectory("terminal-links").toFile()
        try {
            val relativePath = "./src/Main.kt"
            val file = File(root, "src/Main.kt").apply {
                parentFile.mkdirs()
                writeText("")
            }
            val displayedPath = "$relativePath:42"
            val line = "at $displayedPath"
            val start = line.indexOf(displayedPath)

            assertEquals(
                listOf(
                    TerminalLinkMatch(
                        start,
                        start + displayedPath.length,
                        TerminalLinkTarget.FilePath(file.canonicalFile),
                    ),
                ),
                findTerminalLinks(line, listOf(root)),
            )
        } finally {
            root.deleteRecursively()
        }
    }
}
