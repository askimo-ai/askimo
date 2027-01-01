/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FsFormattingTest {
    @Test
    fun `human readable sizes switch units at 1024`() {
        assertEquals("0 B", FsFormatting.humanReadable(0))
        assertEquals("1023 B", FsFormatting.humanReadable(1023))
        assertEquals("1.00 KB", FsFormatting.humanReadable(1024))
        assertEquals("1.50 KB", FsFormatting.humanReadable(1536))
        assertEquals("1.00 MB", FsFormatting.humanReadable(1024L * 1024))
    }

    @Test
    fun `extensions accept lists, quotes, dots and mixed case`() {
        assertEquals(setOf("pdf"), FsFormatting.normalizeExtensions("['PDF', ' pdf ' ]"))
        assertEquals(setOf("kt", "java"), FsFormatting.normalizeExtensions(".KT, java"))
        assertEquals(setOf("png", "jpg"), FsFormatting.normalizeExtensions("\"png jpg\""))
        assertEquals(emptySet<String>(), FsFormatting.normalizeExtensions(null))
        assertEquals(emptySet<String>(), FsFormatting.normalizeExtensions("  "))
    }

    @Test
    fun `cursor falls back to the first page for missing, negative or invalid input`() {
        assertEquals(0, FsFormatting.parseCursor(null))
        assertEquals(0, FsFormatting.parseCursor("-5"))
        assertEquals(0, FsFormatting.parseCursor("abc"))
        assertEquals(12, FsFormatting.parseCursor("12"))
    }

    @Test
    fun `binary detection flags null bytes and heavy control characters`() {
        assertFalse(FsFormatting.looksBinary("plain text\nwith lines\ttabs".toByteArray()))
        assertFalse(FsFormatting.looksBinary(ByteArray(0)))
        assertTrue(FsFormatting.looksBinary(byteArrayOf(0x41, 0x00, 0x42)))
        assertTrue(FsFormatting.looksBinary(ByteArray(20) { 0x01 }))
    }
}
