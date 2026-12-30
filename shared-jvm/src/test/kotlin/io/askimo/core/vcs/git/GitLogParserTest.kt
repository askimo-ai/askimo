/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.git

import io.askimo.core.vcs.VcsOutputLine
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GitLogParserTest {
    private val rs = "\u001e"
    private val fs = "\u001f"

    private fun record(
        id: String = "a".repeat(40),
        parents: String = "b".repeat(40),
        subject: String = "Subject",
        body: String = "",
        nameStatus: String = "\u0000\nM\u0000src/A.kt\u0000",
    ) = "$rs$id$fs$parents${fs}Jane Doe${fs}jane@example.com${fs}1700000000$fs$subject$fs$body$fs$nameStatus"

    @Test
    fun `parses plain, rename and copy records`() {
        val output = record(id = "1".repeat(40)) +
            record(id = "2".repeat(40), nameStatus = "\u0000\nR100\u0000old/A.kt\u0000src/A.kt\u0000") +
            record(id = "3".repeat(40), nameStatus = "\u0000\nC077\u0000base.kt\u0000src/A.kt\u0000")

        val entries = GitLogParser.parse(output)

        assertEquals(3, entries.size)
        val plain = entries[0]
        assertEquals("1".repeat(40), plain.id)
        assertEquals(listOf("b".repeat(40)), plain.parentIds)
        assertEquals("Jane Doe", plain.author)
        assertEquals("jane@example.com", plain.authorEmail)
        assertEquals(1_700_000_000L, plain.authorTime)
        assertEquals("Subject", plain.subject)
        assertEquals(listOf(GitNameStatus("M", "src/A.kt")), plain.changes)
        assertEquals(listOf(GitNameStatus("R100", "src/A.kt", "old/A.kt")), entries[1].changes)
        assertEquals(listOf(GitNameStatus("C077", "src/A.kt", "base.kt")), entries[2].changes)
    }

    @Test
    fun `parses merges, empty and multi-line Unicode bodies, and a last record without separator`() {
        val merge = record(parents = "b".repeat(40) + " " + "c".repeat(40), nameStatus = "")
        val unicode = record(id = "d".repeat(40), subject = "Sửa lỗi ünïcode 🚀", body = "Dòng một\n\n日本語の行\n")
        val noTail = "$rs${"e".repeat(40)}$fs$fs" + "A${fs}a@b${fs}1${fs}root${fs}body without end"

        val entries = GitLogParser.parse(merge + unicode + noTail)

        assertEquals(listOf("b".repeat(40), "c".repeat(40)), entries[0].parentIds)
        assertEquals("", entries[0].body)
        assertTrue(entries[0].changes.isEmpty())
        assertEquals("Sửa lỗi ünïcode 🚀", entries[1].subject)
        assertEquals("Dòng một\n\n日本語の行", entries[1].body)
        assertEquals(emptyList(), entries[2].parentIds)
        assertEquals("body without end", entries[2].body)
        assertTrue(entries[2].changes.isEmpty())
    }

    @Test
    fun `a record over the size cap keeps its header and changes and cuts the body`() {
        val big = record(body = "x".repeat(200_000), nameStatus = "\u0000\nA\u0000src/A.kt\u0000")
        val bytes = (big + record(id = "f".repeat(40))).toByteArray()
        val records = mutableListOf<Pair<ByteArray, Boolean>>()
        val splitter = RecordSplitter(GitLogParser.RECORD_SEPARATOR, GitLogParser.FIELD_SEPARATOR, 64 * 1024) { record, truncated ->
            records += record to truncated
            true
        }

        bytes.toList().chunked(7_000).forEach { chunk -> splitter.accept(chunk.toByteArray(), chunk.size) }
        splitter.finish()

        assertEquals(listOf(true, false), records.map { it.second })
        val entry = assertNotNull(GitLogParser.parseRecord(String(records[0].first), truncated = true))
        assertEquals("a".repeat(40), entry.id)
        assertTrue(entry.body.length < 64 * 1024)
        assertTrue(entry.body.endsWith("x…"))
        assertEquals(listOf(GitNameStatus("A", "src/A.kt")), entry.changes)
        assertEquals("f".repeat(40), GitLogParser.parseRecord(String(records[1].first))?.id)
    }

    @Test
    fun `truncating reader cuts after the last full line within both budgets`() {
        val text = (1..10).joinToString("") { "line $it\n" }.toByteArray()

        val byLines = TruncatingReader(maxBytes = 1_000, maxLines = 3)
        val stoppedByLines = !byLines.accept(text, text.size)
        val byBytes = TruncatingReader(maxBytes = 20, maxLines = 100)
        val stoppedByBytes = !byBytes.accept(text, text.size)
        val fits = TruncatingReader(maxBytes = text.size, maxLines = 10)

        assertTrue(stoppedByLines && byLines.isTruncated)
        assertEquals("line 1\nline 2\nline 3\n", String(byLines.bytes()))
        assertTrue(stoppedByBytes && byBytes.isTruncated)
        assertEquals("line 1\nline 2\n", String(byBytes.bytes()))
        assertTrue(fits.accept(text, text.size))
        assertEquals(String(text), String(fits.bytes()))
    }

    @Test
    fun `bounded buffer keeps the start, or the end from a line start`() {
        val text = (1..10).joinToString("") { "line $it\n" }.toByteArray()
        val head = BoundedBuffer(limit = 10)
        val tail = BoundedBuffer(limit = 10, shouldKeepTail = true)
        val fits = BoundedBuffer(limit = 100, shouldKeepTail = true)

        for (start in text.indices step 7) {
            val chunk = text.copyOfRange(start, minOf(start + 7, text.size))
            listOf(head, tail, fits).forEach { it.append(chunk, chunk.size) }
        }

        assertEquals("line 1\nlin", head.text())
        assertEquals("line 10\n", tail.text())
        assertEquals(String(text), fits.text())
    }

    @Test
    fun `output splitter ends a line at a line feed and a redrawn line at a lone carriage return, across reads`() {
        val text = "Receiving:  50%\rReceiving: 100%, done.\r\nFrom ../remote\nüñí\r\rlast".toByteArray()
        val lines = mutableListOf<VcsOutputLine>()
        val splitter = GitOutputLineSplitter(lines::add)

        // Three bytes a read split the CR LF and the two-byte characters.
        for (start in text.indices step 3) {
            val chunk = text.copyOfRange(start, minOf(start + 3, text.size))
            splitter.accept(chunk, chunk.size)
        }
        splitter.finish()

        assertEquals(
            listOf(
                VcsOutputLine("Receiving:  50%", isRedrawn = true),
                VcsOutputLine("Receiving: 100%, done."),
                VcsOutputLine("From ../remote"),
                VcsOutputLine("üñí", isRedrawn = true),
                VcsOutputLine("", isRedrawn = true),
                VcsOutputLine("last"),
            ),
            lines,
        )
    }

    @Test
    fun `output splitter cuts a long line`() {
        val lines = mutableListOf<VcsOutputLine>()
        val splitter = GitOutputLineSplitter(lines::add)
        val long = "a".repeat(GitOutputLineSplitter.MAX_LINE_BYTES + 10).toByteArray() + "\nnext\n".toByteArray()

        splitter.accept(long, long.size)

        assertEquals(listOf("a".repeat(GitOutputLineSplitter.MAX_LINE_BYTES) + "…", "next"), lines.map { it.text })
    }
}
