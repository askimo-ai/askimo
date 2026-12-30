/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.search.workspace

import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fixture lines were recorded from `rg --json` (15.1.0) with the flags Askimo passes. */
class RipgrepJsonParserTest {
    private val root: Path = Paths.get("/ws").toAbsolutePath()

    private fun parser(skip: Set<Path> = emptySet(), perFile: Int = 1_000, total: Int = 20_000) = RipgrepJsonParser(root, skip, perFile, total)

    private fun RipgrepJsonParser.feed(vararg lines: String): List<WorkspaceSearchEvent.FileMatches> = lines.mapNotNull(::accept)

    private fun begin(path: String) = """{"type":"begin","data":{"path":{"text":"$path"}}}"""

    private fun end(path: String, binaryOffset: Long? = null) = """{"type":"end","data":{"path":{"text":"$path"},"binary_offset":${binaryOffset ?: "null"},"stats":{"searches":1}}}"""

    private fun match(path: String, line: Int, text: String, vararg submatches: Pair<Int, Int>): String {
        val subs = submatches.joinToString(",") { (s, e) -> """{"match":{"text":"x"},"start":$s,"end":$e}""" }
        return """{"type":"match","data":{"path":{"text":"$path"},"lines":{"text":"$text"},"line_number":$line,"absolute_offset":0,"submatches":[$subs]}}"""
    }

    @Test
    fun `byte offsets become UTF-16 columns`() {
        val events = parser().feed(
            """{"type":"begin","data":{"path":{"text":"utf.txt"}}}""",
            """{"type":"match","data":{"path":{"text":"utf.txt"},"lines":{"text":"hello café\n"},"line_number":1,"absolute_offset":0,"submatches":[{"match":{"text":"caf"},"start":6,"end":9}]}}""",
            """{"type":"match","data":{"path":{"text":"utf.txt"},"lines":{"text":"café café\n"},"line_number":3,"absolute_offset":25,"submatches":[{"match":{"text":"caf"},"start":0,"end":3},{"match":{"text":"caf"},"start":6,"end":9}]}}""",
            """{"type":"end","data":{"path":{"text":"utf.txt"},"binary_offset":null,"stats":{"searches":1,"matches":3}}}""",
        )

        val file = events.single()
        assertEquals(root.resolve("utf.txt"), file.file)
        assertEquals(listOf(Triple(1, 6, 9), Triple(3, 0, 3), Triple(3, 5, 8)), file.matches.map { Triple(it.line, it.startColumn, it.endColumn) })
        assertEquals("caf", file.matches[2].matchedText)
    }

    @Test
    fun `surrogate pairs, CRLF and BOM lines`() {
        val events = parser().feed(
            """{"type":"begin","data":{"path":{"text":"./crlf.txt"}}}""",
            """{"type":"match","data":{"path":{"text":"./crlf.txt"},"lines":{"text":"emoji 😀 hello\r\n"},"line_number":1,"absolute_offset":0,"submatches":[{"match":{"text":"hello"},"start":11,"end":16}]}}""",
            """{"type":"end","data":{"path":{"text":"./crlf.txt"},"binary_offset":null,"stats":{"searches":1}}}""",
            """{"type":"begin","data":{"path":{"text":"./bom.txt"}}}""",
            """{"type":"match","data":{"path":{"text":"./bom.txt"},"lines":{"text":"hello world\n"},"line_number":1,"absolute_offset":0,"submatches":[{"match":{"text":"hello"},"start":0,"end":5}]}}""",
            """{"type":"end","data":{"path":{"text":"./bom.txt"},"binary_offset":null,"stats":{"searches":1}}}""",
            """{"data":{"elapsed_total":{"human":"0.005341s","nanos":5340750,"secs":0},"stats":{"matched_lines":2,"matches":2,"searches":3,"searches_with_match":2}},"type":"summary"}""",
        )

        val crlf = events[0].matches.single()
        assertEquals(9 to 14, crlf.startColumn to crlf.endColumn)
        assertEquals("emoji 😀 hello", crlf.preview.text)
        assertEquals(0, events[1].matches.single().startColumn)
    }

    @Test
    fun `summary gives the number of files searched`() {
        val parser = parser()
        parser.feed("""{"data":{"stats":{"searches":42,"searches_with_match":0}},"type":"summary"}""")

        assertTrue(parser.hasSeenSummary)
        assertEquals(42, parser.filesScanned)
    }

    @Test
    fun `files ripgrep later finds to be binary are dropped`() {
        val events = parser().feed(begin("bin.dat"), match("bin.dat", 1, "hello\\n", 0 to 5), end("bin.dat", binaryOffset = 100_016))

        assertTrue(events.isEmpty())
    }

    @Test
    fun `non-UTF-8 paths and lines, paths outside the root, and open files are dropped`() {
        val parser = parser(skip = setOf(root.resolve("open.kt")))
        val events = parser.feed(
            """{"type":"begin","data":{"path":{"bytes":"aGVsbG8="}}}""",
            """{"type":"match","data":{"path":{"bytes":"aGVsbG8="},"lines":{"text":"hello\n"},"line_number":1,"submatches":[{"match":{"text":"hello"},"start":0,"end":5}]}}""",
            """{"type":"end","data":{"path":{"bytes":"aGVsbG8="},"binary_offset":null}}""",
            begin("latin1.txt"),
            match("latin1.txt", 1, "hello\\n", 0 to 5),
            """{"type":"match","data":{"path":{"text":"latin1.txt"},"lines":{"bytes":"aOk="},"line_number":2,"submatches":[{"match":{"text":"h"},"start":0,"end":1}]}}""",
            end("latin1.txt"),
            begin("../outside.txt"),
            match("../outside.txt", 1, "hello\\n", 0 to 5),
            end("../outside.txt"),
            begin("open.kt"),
            match("open.kt", 1, "hello\\n", 0 to 5),
            end("open.kt"),
        )

        assertTrue(events.isEmpty())
        assertEquals(0, parser.matchCount)
    }

    @Test
    fun `the per-file cap counts submatches on one line`() {
        val parser = parser(perFile = 2)
        val events = parser.feed(begin("min.js"), match("min.js", 1, "a a a a a", 0 to 1, 2 to 3, 4 to 5, 6 to 7, 8 to 9), end("min.js"))

        assertEquals(2, events.single().matches.size)
        assertTrue(parser.isTruncated)
        assertFalse(parser.isCapReached)
    }

    @Test
    fun `the total cap stops the search`() {
        val parser = parser(total = 3)
        val first = parser.feed(begin("a.txt"), match("a.txt", 1, "x x", 0 to 1, 2 to 3), end("a.txt"))
        assertFalse(parser.isCapReached)
        val second = parser.feed(begin("b.txt"), match("b.txt", 1, "x x", 0 to 1, 2 to 3), end("b.txt"))

        assertEquals(2, first.single().matches.size)
        assertEquals(1, second.single().matches.size)
        assertTrue(parser.isCapReached)
        assertTrue(parser.isTruncated)
        assertEquals(3, parser.matchCount)
    }

    @Test
    fun `zero-length submatches are skipped and long lines give bounded previews`() {
        val longLine = "x".repeat(10_000) + "needle" + "y".repeat(10_000)
        val event = parser().feed(begin("big.txt"), match("big.txt", 7, longLine, 0 to 0, 10_000 to 10_006), end("big.txt"))

        val single = event.single().matches.single()
        assertEquals(10_000, single.startColumn)
        assertTrue(single.preview.text.length <= PREVIEW_CHARS)
        assertEquals("needle", single.preview.text.substring(single.preview.matchStart, single.preview.matchEnd))
    }

    @Test
    fun `blank lines are not output`() {
        val parser = parser()
        assertNull(parser.accept(""))
        assertFalse(parser.hasSeenOutput)
    }
}
