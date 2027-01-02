/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

class IgnorePatternsTest {
    private val base = Path.of("/workspace")

    @Test
    fun `rules retain flags and matching options`() {
        val rootOnly = IgnorePatterns.parse("!build/", base)
        assertEquals("!build/", rootOnly.pattern)
        assertEquals(base, rootOnly.baseDir)
        assertTrue(rootOnly.isNegation)
        assertTrue(rootOnly.isDirectoryOnly)
        assertTrue(rootOnly.regex.containsMatchIn("build/file"))
        assertFalse(rootOnly.regex.containsMatchIn("sub/build/file"))

        val anyDepth = IgnorePatterns.parse("build", base, literalNamesAtAnyDepth = true, matchDescendants = false)
        assertTrue(anyDepth.regex.containsMatchIn("sub/build"))
        assertFalse(anyDepth.regex.containsMatchIn("sub/build/file"))
    }

    @Test
    fun `glob scanning preserves double stars escapes classes and anchors`() {
        fun matches(glob: String, path: String) = IgnorePatterns.parse(glob, base).regex.containsMatchIn(path)
        assertTrue(matches("**/file", "file"))
        assertTrue(matches("**/file", "a/b/file"))
        assertTrue(matches("a/**/file", "a/file"))
        assertTrue(matches("a/**/file", "a/b/c/file"))
        assertTrue(matches("\\[x\\]", "[x]"))
        assertTrue(matches("[!a].txt", "b.txt"))
        assertFalse(matches("[^a].txt", "a.txt"))
        assertTrue(matches("[abc", "[abc"))
        assertTrue(matches("abc\\", "abc\\"))
        assertTrue(matches("/root", "root"))
        assertFalse(matches("/root", "dir/root"))
    }
}
