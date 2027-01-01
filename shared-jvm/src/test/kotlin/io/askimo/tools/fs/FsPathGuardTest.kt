/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@AskimoTestHome
class FsPathGuardTest {
    @TempDir
    lateinit var root: Path

    @BeforeEach
    fun setUp() {
        FsPathGuard.setRoot(root)
    }

    private fun under(relative: String): String = root.resolve(relative).toString()

    private fun messageOf(block: () -> Unit): String = assertThrows<IllegalArgumentException> { block() }.message.orEmpty()

    @Test
    fun `paths under the root are normalized`() {
        val expected = root.toAbsolutePath().normalize().resolve("a/b.txt")
        assertEquals(expected, FsPathGuard.resolveAndGuard(under("a/b.txt"), requireExists = false))
        assertEquals(expected, FsPathGuard.resolveAndGuard(under("a/../a/./b.txt"), requireExists = false))
    }

    @Test
    fun `paths escaping the root are rejected`() {
        assertTrue(messageOf { FsPathGuard.resolveAndGuard(under("../outside.txt"), requireExists = false) }.startsWith("Path escapes allowed root"))
        assertTrue(messageOf { FsPathGuard.resolveAndGuard("~/anything", requireExists = false) }.startsWith("Path escapes allowed root"))
    }

    @Test
    fun `missing paths and non-directories are reported`() {
        Files.writeString(root.resolve("file.txt"), "x")

        assertTrue(messageOf { FsPathGuard.resolveAndGuard(under("missing.txt")) }.startsWith("Path not found"))
        assertEquals("Not a directory: ${under("file.txt")}", messageOf { FsPathGuard.safeDir(under("file.txt")) })
    }

    @Test
    fun `command working directory defaults to cwd and must be an existing directory`() {
        Files.createDirectory(root.resolve("sub"))
        Files.writeString(root.resolve("file.txt"), "x")
        val normalizedRoot = root.toAbsolutePath().normalize()

        assertEquals(FsPathGuard.resolveWorkingDirectory(null), normalizedRoot)
        assertEquals(normalizedRoot.resolve("sub"), FsPathGuard.resolveWorkingDirectory(under("sub")))
        assertTrue(messageOf { FsPathGuard.resolveWorkingDirectory(under("file.txt")) }.startsWith("Directory not found"))
        assertTrue(messageOf { FsPathGuard.resolveWorkingDirectory(under("..")) }.startsWith("Path escapes allowed root"))
    }
}
