/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service

import kotlinx.coroutines.runBlocking
import org.apache.poi.xwpf.usermodel.XWPFDocument
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WordExporterTest {
    private fun exportAndRead(markdown: String, block: (XWPFDocument) -> Unit) = runBlocking {
        val targetFile = File.createTempFile("word-exporter-test", ".docx")
        try {
            WordExporter.export(markdown, "Footer copyright", targetFile)
            XWPFDocument(targetFile.inputStream()).use(block)
        } finally {
            targetFile.delete()
        }
    }

    @Test
    fun `headings use real heading styles`() {
        exportAndRead("# Title\n\n## Section\n\n###### Deep") { doc ->
            val headings = doc.paragraphs.filter { it.style?.startsWith("Heading") == true }
            assertEquals(listOf("Heading1", "Heading2", "Heading6"), headings.map { it.style })
            assertEquals(listOf("Title", "Section", "Deep"), headings.map { it.text })
            assertNotNull(doc.styles.getStyle("Heading1"))
        }
    }

    @Test
    fun `renders inline formatting and latex symbols`() {
        exportAndRead("Plain **bold** and *italic* and `code` then $\\rightarrow$ and $\\alpha$") { doc ->
            val paragraph = doc.paragraphs.first { it.text.contains("Plain") }
            assertEquals("Plain bold and italic and code then → and α", paragraph.text)

            val runs = paragraph.runs
            assertTrue(runs.first { it.text() == "bold" }.isBold)
            assertTrue(runs.first { it.text() == "italic" }.isItalic)
            assertEquals("Courier New", runs.first { it.text() == "code" }.fontFamily)
            assertFalse(paragraph.text.contains("rightarrow"))
        }
    }

    @Test
    fun `renders bullet and numbered lists with nesting`() {
        exportAndRead("- first\n  - nested\n1. one\n2. two") { doc ->
            val texts = doc.paragraphs.map { it.text }
            assertContains(texts, "\u2022\tfirst")
            assertContains(texts, "\u2022\tnested")
            assertContains(texts, "1.\tone")
            assertContains(texts, "2.\ttwo")

            val first = doc.paragraphs.first { it.text.endsWith("first") }
            val nested = doc.paragraphs.first { it.text.endsWith("nested") }
            assertTrue(nested.indentationLeft > first.indentationLeft)
        }
    }

    @Test
    fun `renders tables with header and rows`() {
        exportAndRead("| Name | Value |\n|------|-------|\n| a | 1 |\n| b | 2 |") { doc ->
            assertEquals(1, doc.tables.size)
            val table = doc.tables.first()
            assertEquals(3, table.rows.size)
            assertEquals(listOf("Name", "Value"), table.getRow(0).tableCells.map { it.text })
            assertEquals(listOf("b", "2"), table.getRow(2).tableCells.map { it.text })
            assertTrue(table.getRow(0).getCell(0).paragraphs.first().runs.first().isBold)
        }
    }

    @Test
    fun `renders code blocks in monospace and preserves indentation`() {
        exportAndRead("```kotlin\nfun main() {\n    println(1)\n}\n```") { doc ->
            val codeParagraphs = doc.paragraphs.filter { p -> p.runs.any { it.fontFamily == "Courier New" } }
            assertEquals(listOf("fun main() {", "    println(1)", "}"), codeParagraphs.map { it.text })
        }
    }

    @Test
    fun `adds footer with copyright and page number field`() {
        exportAndRead("Hello") { doc ->
            val footer = doc.footerList.single()
            assertContains(footer.text, "Footer copyright")
            assertTrue(footer.paragraphs.any { it.ctp.xmlText().contains("PAGE") })
        }
    }

    @Test
    fun `uses A4 page size`() {
        exportAndRead("Hello") { doc ->
            val pageSize = doc.document.body.sectPr.pgSz
            assertEquals(11906L, pageSize.w.toString().toLong())
            assertEquals(16838L, pageSize.h.toString().toLong())
        }
    }
}
